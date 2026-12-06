package me.noramibu.itemeditor.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

final class SavedStorageTransaction {
    private static final Pattern CHUNK_JOURNAL_TARGET = Pattern.compile("data/[A-Za-z0-9_-]+\\.nbt");

    private final Path directory;
    private final Path journal;
    private final BiConsumer<Path, CompoundTag> writer;
    private Map<Path, CompoundTag> pending;
    private long revision;
    private final Map<Path, ChunkFootprint> observedChunks = new LinkedHashMap<>();
    private volatile long observationEpoch;
    private boolean recoveryRead;
    private PendingCommit unsettled;

    SavedStorageTransaction(Path directory) {
        this(directory, AtomicFileUtil::writeNbt);
    }

    SavedStorageTransaction(Path directory, BiConsumer<Path, CompoundTag> writer) {
        this.directory = directory.toAbsolutePath().normalize();
        this.journal = this.directory.resolve("transaction.nbt");
        this.writer = writer;
    }

    synchronized <T> T execute(Supplier<T> action) {
        return this.execute(action, null);
    }

    synchronized <T> T executeRecovery(Supplier<T> action, Supplier<Path> preserveEvidence) {
        if (this.pending != null) throw new IllegalStateException("Recovery must start outside a normal storage transaction");
        return this.execute(action, preserveEvidence);
    }

    private <T> T execute(Supplier<T> action, Supplier<Path> preserveEvidence) {
        if (this.pending != null) return action.get();
        T result = null;
        boolean completed = false;
        try {
            Files.createDirectories(this.directory);
            try (var channel = FileChannel.open(this.directory.resolve("storage.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    var lock = channel.tryLock()) {
                if (lock == null) throw new IllegalStateException("Saved storage is in use by another process");
                Path recoveryBackup = preserveEvidence == null ? null : Objects.requireNonNull(preserveEvidence.get(), "Missing saved-storage recovery backup");
                if (this.unsettled != null) this.settlePending(this.unsettled);
                result = this.commit(action, recoveryBackup);
                completed = true;
            }
        } catch (OverlappingFileLockException exception) {
            throw new IllegalStateException("Saved storage is in use by another operation", exception);
        } catch (IOException exception) {
            if (!completed) throw new UncheckedIOException("Cannot access saved storage", exception);
        } catch (RuntimeException exception) {
            if (!completed) throw exception;
        }
        return result;
    }

    private <T> T commit(Supplier<T> action, Path recoveryBackup) {
        Path preservedJournal = this.recover(recoveryBackup);
        boolean explicitRecovery = recoveryBackup != null;
        long previousRevision = this.revision;
        try {
            this.revision = this.readRevision();
        } catch (RuntimeException failure) {
            if (!explicitRecovery) throw failure;
            this.revision = Math.max(Math.max(0L, previousRevision), System.currentTimeMillis());
        }
        if (previousRevision != this.revision || explicitRecovery) this.resetChunkObservations();
        this.pending = new LinkedHashMap<>();
        this.recoveryRead = explicitRecovery;
        boolean completed = false;
        try {
            T result = action.get();
            if (!this.pending.isEmpty()) {
                for (var entry : this.pending.entrySet()) {
                    if (entry.getValue() != null) AtomicFileUtil.validateNbt(entry.getKey(), entry.getValue());
                }
                CompoundTag root = new CompoundTag();
                root.putInt("version", 1);
                if (this.revision == Long.MAX_VALUE) throw new IllegalStateException("Saved storage revision limit reached");
                root.putLong("revision", this.revision + 1L);
                root.putString("transactionId", UUID.randomUUID().toString());
                ListTag files = new ListTag();
                this.pending.forEach((path, data) -> {
                    CompoundTag entry = new CompoundTag();
                    entry.putString("path", this.directory.relativize(path).toString().replace('\\', '/'));
                    if (data == null) entry.putBoolean("delete", true);
                    else entry.put("data", data);
                    files.add(entry);
                });
                root.put("files", files);
                if (preservedJournal != null) this.requireUnchangedJournal(preservedJournal);
                PendingCommit attempt = new PendingCommit(root, new LinkedHashMap<>(this.pending));
                try {
                    this.writer.accept(this.journal, root);
                    attempt.journalConfirmed = true;
                    this.apply(this.pending, attempt.revision, attempt.id, false);
                } catch (IOException | RuntimeException failure) {
                    if (!attempt.journalConfirmed && (Files.notExists(this.journal) || this.matchesPreservedJournal(preservedJournal))) throw failure;
                    this.unsettled = attempt;
                    attempt.failure = new StorageRecoveryPendingException(() -> this.retrySettlement(attempt), failure);
                    this.settlePending(attempt);
                }
                try {
                    for (Path path : this.pending.keySet()) {
                        if (this.isChunk(path)) this.observedChunks.put(path, this.footprint(path));
                    }
                } catch (RuntimeException cacheFailure) {
                    this.resetChunkObservations();
                }
            }
            completed = true;
            return result;
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot commit saved storage", exception);
        } finally {
            this.pending = null;
            this.recoveryRead = false;
            if (!completed) this.resetChunkObservations();
        }
    }

    private synchronized void retrySettlement(PendingCommit attempt) {
        if (attempt.settled) return;
        try (var channel = FileChannel.open(this.directory.resolve("storage.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
            if (lock == null) throw new IllegalStateException("Saved storage is in use by another process");
            this.settlePending(attempt);
        } catch (IOException | RuntimeException failure) {
            if (attempt.settled) return;
            if (failure == attempt.failure) throw attempt.failure;
            if (attempt.failure.getSuppressed().length < 8) attempt.failure.addSuppressed(failure);
            throw attempt.failure;
        }
    }

    private void settlePending(PendingCommit attempt) {
        if (attempt.settled) return;
        try {
            if (Files.exists(this.journal)) {
                CompoundTag journalTag = AtomicFileUtil.readNbtStrict(this.journal);
                if (journalTag.equals(attempt.journal)) {
                    attempt.journalConfirmed = true;
                    this.replay(attempt.files, attempt.revision, attempt.id);
                    this.finishSettlement(attempt);
                    return;
                }
            }
            CompoundTag committed = this.readRevisionMarker();
            long committedRevision = committed.getLongOr("revision", 0L);
            boolean ownRevision = attempt.id.equals(committed.getStringOr("transactionId", ""));
            if (committedRevision == attempt.revision && (ownRevision || this.matchesCommittedFiles(attempt.files))
                    || committedRevision > attempt.revision && attempt.journalConfirmed) {
                AtomicFileUtil.syncDirectory(this.directory);
                this.revision = committedRevision;
                this.finishSettlement(attempt);
                return;
            }
            throw new IOException("Cannot yet prove the outcome of saved transaction " + attempt.id);
        } catch (IOException | RuntimeException failure) {
            if (failure == attempt.failure) throw attempt.failure;
            if (attempt.failure.getSuppressed().length < 8) attempt.failure.addSuppressed(failure);
            this.resetChunkObservations();
            throw attempt.failure;
        }
    }

    private void finishSettlement(PendingCommit attempt) {
        attempt.settled = true;
        if (this.unsettled == attempt) this.unsettled = null;
        this.resetChunkObservations();
    }

    private boolean matchesCommittedFiles(Map<Path, CompoundTag> files) throws IOException {
        for (var entry : files.entrySet()) {
            if (!this.fileMatches(entry.getKey(), entry.getValue())) return false;
        }
        return true;
    }

    private boolean fileMatches(Path path, CompoundTag data) throws IOException {
        if (Files.isSymbolicLink(path) || Files.isSymbolicLink(path.getParent())) throw new IOException("Saved path became a symbolic link: " + path);
        if (data == null) return Files.notExists(path) && Files.notExists(path.resolveSibling(path.getFileName() + ".bak"));
        if (!Files.isRegularFile(path)) return false;
        try {
            return data.equals(AtomicFileUtil.readNbtStrict(path));
        } catch (IOException ignored) {
            return false;
        }
    }

    private static final class PendingCommit {
        private final CompoundTag journal;
        private final Map<Path, CompoundTag> files;
        private final String id;
        private final long revision;
        private boolean journalConfirmed;
        private boolean settled;
        private StorageRecoveryPendingException failure;

        private PendingCommit(CompoundTag journal, Map<Path, CompoundTag> files) {
            this.journal = journal;
            this.files = files;
            this.id = journal.getStringOr("transactionId", "");
            this.revision = journal.getLongOr("revision", 0L);
        }
    }

    synchronized void write(Path path, CompoundTag data) {
        Path target = this.target(this.directory.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/'));
        this.execute(() -> {
            this.pending.put(target, data.copy());
            return null;
        });
    }

    synchronized void delete(Path path) {
        Path target = this.target(this.directory.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/'));
        this.execute(() -> {
            this.pending.put(target, null);
            return null;
        });
    }

    synchronized void writeChecked(Path path, CompoundTag data) {
        this.execute(() -> {
            this.checkChunkUnchanged(path);
            this.write(path, data);
            return null;
        });
    }

    synchronized void deleteChecked(Path path) {
        this.execute(() -> {
            this.checkChunkUnchanged(path);
            this.delete(path);
            return null;
        });
    }

    private void checkChunkUnchanged(Path path) {
        Path target = path.toAbsolutePath().normalize();
        if (this.pending.containsKey(target)) return;
        ChunkFootprint current = this.footprint(target);
        ChunkFootprint expected = this.observedChunks.get(target);
        if (expected == null && (current.primary().exists() || current.backup().exists()) || expected != null && !expected.equals(current)) {
            throw new IllegalStateException("Saved chunk changed outside this storage transaction; original files are preserved: " + target.getFileName());
        }
        this.observedChunks.putIfAbsent(target, current);
    }

    private boolean isChunk(Path path) {
        return path.toAbsolutePath().normalize().getParent().equals(this.directory.resolve("data"));
    }

    private ChunkFootprint footprint(Path path) {
        return new ChunkFootprint(fileFootprint(path), fileFootprint(path.resolveSibling(path.getFileName() + ".bak")));
    }

    private static FileFootprint fileFootprint(Path path) {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) throw new IllegalStateException("Saved chunk path is not a regular file: " + path);
            return new FileFootprint(true, attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
        } catch (NoSuchFileException ignored) {
            return new FileFootprint(false, 0L, FileTime.fromMillis(0L), null);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot inspect saved chunk " + path, exception);
        }
    }

    private record FileFootprint(boolean exists, long size, FileTime modified, Object key) {}

    private record ChunkFootprint(FileFootprint primary, FileFootprint backup) {}

    synchronized long revision() {
        return this.execute(() -> this.revision);
    }

    synchronized long currentRevision() {
        return this.revision;
    }

    synchronized long resultRevision() {
        return this.execute(() -> this.revision + (this.pending.isEmpty() ? 0L : 1L));
    }

    synchronized boolean isStaged(Path path) {
        return this.pending != null && this.pending.containsKey(path.toAbsolutePath().normalize());
    }

    synchronized void resetChunkObservations() {
        this.observedChunks.clear();
        this.observationEpoch++;
    }

    long observationEpoch() {
        return this.observationEpoch;
    }

    private long readRevision() {
        try {
            return this.readRevisionMarker().getLongOr("revision", 0L);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read saved storage revision", exception);
        }
    }

    private CompoundTag readRevisionMarker() throws IOException {
        Path path = this.directory.resolve("revision.nbt");
        if (Files.notExists(path)) return new CompoundTag();
        CompoundTag marker = AtomicFileUtil.readNbtStrict(path);
        if (marker.getLongOr("revision", 0L) <= 0L) throw new IOException("Invalid saved storage revision");
        return marker;
    }

    synchronized CompoundTag read(Path path) {
        if (this.pending == null) return this.execute(() -> this.read(path));
        Path target = path.toAbsolutePath().normalize();
        if (this.pending.containsKey(target)) {
            CompoundTag staged = this.pending.get(target);
            return staged == null ? new CompoundTag() : staged.copy();
        }
        ChunkFootprint before = this.isChunk(target) ? this.footprint(target) : null;
        CompoundTag result;
        try {
            Path backup = target.resolveSibling(target.getFileName() + ".bak");
            if (Files.notExists(target)) {
                if (Files.exists(backup)) {
                    if (!this.recoveryRead) throw new IOException("Saved primary is missing; use explicit recovery before restoring its backup: " + target);
                    result = AtomicFileUtil.readNbtStrict(backup);
                } else {
                    result = new CompoundTag();
                }
            } else {
                try {
                    result = AtomicFileUtil.readNbtStrict(target);
                } catch (IOException | RuntimeException failure) {
                    if (!this.recoveryRead || !this.isChunk(target) || !Files.exists(backup)) throw failure;
                    result = AtomicFileUtil.readNbtStrict(backup);
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read saved storage; original primary and backup are preserved: " + target, exception);
        }
        if (this.isChunk(target)) {
            ChunkFootprint current = this.footprint(target);
            if (!before.equals(current)) throw new IllegalStateException("Saved chunk changed while being read: " + target.getFileName());
            ChunkFootprint previous = this.observedChunks.putIfAbsent(target, current);
            if (previous != null && !previous.equals(current)) {
                throw new IllegalStateException("Saved chunk changed outside this storage transaction; reload before editing: " + target.getFileName());
            }
        }
        return result;
    }

    private Path recover(Path recoveryBackup) {
        if (Files.notExists(this.journal)) return null;
        Path source = recoveryBackup == null ? this.journal : recoveryBackup.resolve(this.journal.getFileName());
        try {
            if (recoveryBackup != null) this.requireUnchangedJournal(source);
            CompoundTag root = readJournalTag(source);
            int version = root.getIntOr("version", 0);
            if (version > 1) throw new IOException("Unsupported storage transaction journal version: " + version);
            if (version != 1 || !(root.get("files") instanceof ListTag files) || files.isEmpty()) {
                throw new MalformedJournalException("Invalid storage transaction journal");
            }
            Map<Path, CompoundTag> restored = new LinkedHashMap<>();
            for (var value : files) {
                if (!(value instanceof CompoundTag entry)) throw new MalformedJournalException("Invalid storage transaction entry");
                String name = entry.getStringOr("path", "");
                if (recoveryBackup != null && !isJournalTargetName(name)) {
                    throw new MalformedJournalException("Invalid storage transaction path: " + name);
                }
                Path target = this.target(name);
                boolean delete = entry.getBooleanOr("delete", false);
                if (restored.containsKey(target) || delete && entry.contains("data") || !delete && !(entry.get("data") instanceof CompoundTag)) {
                    throw new MalformedJournalException("Invalid storage transaction entry");
                }
                restored.put(target, delete ? null : (CompoundTag) entry.get("data"));
            }
            long journalRevision = root.getLongOr("revision", root.contains("revision") ? 0L : 1L);
            if (journalRevision <= 0L) throw new MalformedJournalException("Invalid storage transaction revision");
            this.replay(restored, journalRevision, root.getStringOr("transactionId", ""));
            this.resetChunkObservations();
            return null;
        } catch (MalformedJournalException exception) {
            if (recoveryBackup != null) return source;
            throw new UncheckedIOException("Cannot recover saved storage", exception);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot recover saved storage", exception);
        }
    }

    private static CompoundTag readJournalTag(Path path) throws IOException {
        try {
            return AtomicFileUtil.readNbtStrict(path);
        } catch (FileSystemException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new MalformedJournalException(exception);
        }
    }

    private void requireUnchangedJournal(Path preservedJournal) throws IOException {
        if (Files.mismatch(this.journal, preservedJournal) != -1L) {
            throw new IOException("Saved transaction journal changed during recovery");
        }
    }

    private boolean matchesPreservedJournal(Path preservedJournal) {
        if (preservedJournal == null) return false;
        try {
            return Files.mismatch(this.journal, preservedJournal) == -1L;
        } catch (IOException exception) {
            return false;
        }
    }

    private static final class MalformedJournalException extends IOException {
        private MalformedJournalException(String message) {
            super(message);
        }

        private MalformedJournalException(IOException cause) {
            super("Cannot decode saved storage journal", cause);
        }
    }

    private void replay(Map<Path, CompoundTag> files, long journalRevision, String transactionId) throws IOException {
        CompoundTag committed = this.readRevisionMarker();
        long current = committed.getLongOr("revision", 0L);
        if (journalRevision < current) {
            throw new IOException("Saved transaction revision " + journalRevision + " is older than committed revision " + current);
        }
        if (journalRevision == current) {
            if (!transactionId.equals(committed.getStringOr("transactionId", "")) || !this.matchesCommittedFiles(files)) {
                throw new IOException("Saved transaction conflicts with committed revision " + current);
            }
            this.removeCompletedJournal();
            this.revision = current;
        } else {
            this.apply(files, journalRevision, transactionId, true);
        }
    }

    private static boolean isJournalTargetName(String name) {
        return name.equals("index.nbt") || CHUNK_JOURNAL_TARGET.matcher(name).matches();
    }

    private Path target(String name) {
        if (!isJournalTargetName(name)) {
            throw new IllegalStateException("Invalid storage transaction path: " + name);
        }
        Path target = this.directory.resolve(name);
        if (Files.isSymbolicLink(target) || Files.isSymbolicLink(target.getParent())) {
            throw new IllegalStateException("Storage transaction path is a symbolic link: " + name);
        }
        return target;
    }

    private void apply(Map<Path, CompoundTag> files, long revision, String transactionId, boolean settle) throws IOException {
        Path index = this.directory.resolve("index.nbt");
        for (var entry : files.entrySet()) {
            if (!entry.getKey().equals(index)) this.applyFile(entry.getKey(), entry.getValue(), settle);
        }
        if (files.containsKey(index)) this.applyFile(index, files.get(index), settle);
        CompoundTag revisionTag = new CompoundTag();
        revisionTag.putLong("revision", revision);
        if (!transactionId.isBlank()) revisionTag.putString("transactionId", transactionId);
        AtomicFileUtil.writeNbt(this.directory.resolve("revision.nbt"), revisionTag);
        this.revision = revision;
        this.removeCompletedJournal();
    }

    private void removeCompletedJournal() throws IOException {
        Files.delete(this.journal);
        AtomicFileUtil.syncDirectory(this.directory);
    }

    private void applyFile(Path path, CompoundTag data, boolean settle) throws IOException {
        if (settle && this.fileMatches(path, data)) {
            if (data != null) {
                try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
            }
            AtomicFileUtil.syncDirectory(path.getParent());
            return;
        }
        if (data == null) {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.resolveSibling(path.getFileName() + ".bak"));
            AtomicFileUtil.syncDirectory(path.getParent());
        } else {
            this.writer.accept(path, data);
        }
    }
}
