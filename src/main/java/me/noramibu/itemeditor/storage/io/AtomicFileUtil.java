package me.noramibu.itemeditor.storage.io;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.io.InputStream;
import java.nio.channels.OverlappingFileLockException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AtomicFileUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(AtomicFileUtil.class);

    private static final long NBT_FILE_LIMIT = 64L * 1024 * 1024;
    private static final long NBT_HEAP_LIMIT = 256L * 1024 * 1024;
    private static final long JOURNAL_FILE_LIMIT = 256L * 1024 * 1024;
    private static final long JOURNAL_HEAP_LIMIT = 512L * 1024 * 1024;
    private static final Map<Path, Object> JSON_LOCKS = new ConcurrentHashMap<>();
    private static final Map<Object, JsonSnapshot> JSON_SNAPSHOTS = Collections.synchronizedMap(new WeakHashMap<>());

    private AtomicFileUtil() {}

    public static void ensureDirectories(Path... directories) throws IOException {
        for (Path directory : directories) {
            if (directory != null) {
                Files.createDirectories(directory);
            }
        }
    }

    public static <T> T readJson(Path file, JsonCodec<T> codec, Supplier<T> fallbackSupplier) {
        try {
            return withJsonLock(file, () -> {
                T result = readJsonLocked(file, codec, fallbackSupplier);
                JSON_SNAPSHOTS.put(result, new JsonSnapshot(file.toAbsolutePath().normalize(), fingerprint(file)));
                return result;
            });
        } catch (IOException exception) {
            LOGGER.warn("[Item Editor] Cannot read JSON '{}', using unsaved defaults", file, exception);
            T fallback = fallbackSupplier.get();
            JSON_SNAPSHOTS.put(fallback, new JsonSnapshot(file.toAbsolutePath().normalize(), "unavailable"));
            return fallback;
        }
    }

    private static <T> T readJsonLocked(Path file, JsonCodec<T> codec, Supplier<T> fallbackSupplier) throws IOException {
        if (Files.notExists(file) && Files.notExists(backupPath(file))) {
            T fallback = fallbackSupplier.get();
            try {
                writeAtomically(file, codec, writer -> codec.write(writer, fallback), false);
            } catch (IOException exception) {
                LOGGER.warn("[Item Editor] Cannot create JSON defaults '{}'", file, exception);
            }
            return fallback;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return Objects.requireNonNull(codec.read(reader), "JSON root is missing");
        } catch (Exception primaryFailure) {
            Path backup = backupPath(file);
            if (Files.exists(backup)) {
                try (Reader reader = Files.newBufferedReader(backup, StandardCharsets.UTF_8)) {
                    T recovered = Objects.requireNonNull(codec.read(reader), "Backup JSON root is missing");
                    writeAtomically(file, codec, writer -> codec.write(writer, recovered), false);
                    LOGGER.warn("[Item Editor] Recovered '{}' from backup '{}'", file, backup);
                    return recovered;
                } catch (Exception backupFailure) {
                    LOGGER.warn("[Item Editor] Failed to recover '{}' from backup '{}'", file, backup, backupFailure);
                }
            }
            LOGGER.warn("[Item Editor] Failed to read '{}', using defaults without changing saved files", file, primaryFailure);
            return fallbackSupplier.get();
        }
    }

    public static <T> void writeJson(Path file, JsonCodec<T> codec, T value) {
        try {
            withJsonLock(file, () -> {
                Path normalized = file.toAbsolutePath().normalize();
                JsonSnapshot snapshot = JSON_SNAPSHOTS.get(value);
                if (snapshot != null && snapshot.file().equals(normalized) && !snapshot.fingerprint().equals(fingerprint(file))) {
                    throw new JsonSaveException("Saved settings changed in another instance. Reload and try again: " + file.getFileName(), null);
                }
                writeAtomically(file, codec, writer -> codec.write(writer, value), true);
                JSON_SNAPSHOTS.put(value, new JsonSnapshot(normalized, fingerprint(file)));
                return null;
            });
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof JsonSaveException saveFailure) throw saveFailure;
            throw new JsonSaveException("Cannot save " + file.getFileName() + ". Your changes were not saved.", exception);
        }
    }

    private static <T> T withJsonLock(Path file, IoSupplier<T> action) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        synchronized (JSON_LOCKS.computeIfAbsent(normalized, ignored -> new Object())) {
            Files.createDirectories(normalized.getParent());
            Path lockFile = normalized.resolveSibling(normalized.getFileName() + ".lock");
            try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                try (var lock = channel.tryLock()) {
                    if (lock == null) throw new IOException("Settings are being saved by another instance: " + file.getFileName());
                    return action.get();
                }
            } catch (OverlappingFileLockException exception) {
                throw new IOException("Settings are being saved by another operation: " + file.getFileName(), exception);
            }
        }
    }

    private static String fingerprint(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (Files.notExists(file)) return "missing";
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1)
                    digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record JsonSnapshot(Path file, String fingerprint) {}

    public static final class JsonSaveException extends IllegalStateException {
        public JsonSaveException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @FunctionalInterface
    private interface IoSupplier<T> {
        T get() throws IOException;
    }

    public static CompoundTag readNbt(Path file, Supplier<CompoundTag> fallbackSupplier) {
        if (Files.notExists(file) && Files.notExists(backupPath(file))) {
            return fallbackSupplier.get();
        }
        try {
            return readNbtStrict(file);
        } catch (Exception primaryFailure) {
            Path backup = backupPath(file);
            if (Files.exists(backup)) {
                try {
                    CompoundTag recovered = readNbtStrict(backup);
                    preserveUnreadable(file);
                    LOGGER.warn("[Item Editor] Recovered NBT '{}' from backup '{}'", file, backup);
                    return recovered;
                } catch (Exception backupFailure) {
                    LOGGER.warn("[Item Editor] Failed backup NBT recovery for '{}'", file, backupFailure);
                }
            }
            LOGGER.warn("[Item Editor] Failed to read NBT '{}'", file, primaryFailure);
            throw new IllegalStateException("Cannot read saved NBT '" + file + "'", primaryFailure);
        }
    }

    public static CompoundTag readNbtStrict(Path file) throws IOException {
        return readNbtStrict(file, file);
    }

    private static CompoundTag readNbtStrict(Path file, Path budgetSource) throws IOException {
        boolean journal = budgetSource.getFileName().toString().equals("transaction.nbt");
        long encodedLimit = journal ? JOURNAL_FILE_LIMIT : NBT_FILE_LIMIT;
        if (Files.size(file) > encodedLimit) throw new IOException("Saved NBT exceeds its file-size limit: " + budgetSource.getFileName());
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            CompoundTag tag = NbtIo.read(input, NbtAccounter.create(journal ? JOURNAL_HEAP_LIMIT : NBT_HEAP_LIMIT));
            if (tag == null) throw new IOException("NBT root is missing");
            return tag;
        } catch (RuntimeException exception) {
            throw new IOException("Saved NBT is invalid or exceeds its memory limit: " + budgetSource.getFileName(), exception);
        }
    }

    public static void validateNbt(Path target, CompoundTag value) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), target.getFileName() + ".", ".validate");
        try {
            serializeNbt(temp, value, target);
            readNbtStrict(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void preserveUnreadable(Path file) throws IOException {
        if (Files.notExists(file)) return;
        String sourceHash = fingerprint(file);
        Path preserved = file.resolveSibling(file.getFileName() + "." + sourceHash + ".corrupt");
        if (Files.exists(preserved) && sourceHash.equals(fingerprint(preserved))) return;
        Path temp = tempPath(preserved);
        try {
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING);
            if (!sourceHash.equals(fingerprint(temp))) throw new IOException("Unreadable file changed while preserving it: " + file.getFileName());
            fsync(temp);
            moveReplace(temp, preserved);
            syncDirectory(preserved.toAbsolutePath().getParent());
            LOGGER.warn("[Item Editor] Preserved unreadable file '{}' as '{}'", file, preserved);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static void writeNbt(Path file, CompoundTag value) {
        writeNbt(file, value, true);
    }

    public static void writeNbt(Path file, CompoundTag value, boolean fsync) {
        try {
            writeAtomicallyNbt(file, value == null ? new CompoundTag() : value, fsync);
        } catch (IOException exception) {
            LOGGER.error("[Item Editor] Failed to write NBT '{}'", file, exception);
            throw new UncheckedIOException(exception);
        }
    }

    private static void writeAtomically(Path target, JsonCodec<?> codec, WriterAction action, boolean backup) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path temp = tempPath(target);
        try {
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                action.write(writer);
            }
            fsync(temp);
            boolean validPrimary = preserveInvalidJson(target, codec);
            preserveInvalidJson(backupPath(target), codec);
            if (backup && validPrimary) backupExisting(target, backupPath(target));
            moveReplace(temp, target);
            syncDirectory(target.toAbsolutePath().getParent());
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static boolean preserveInvalidJson(Path file, JsonCodec<?> codec) throws IOException {
        if (Files.notExists(file)) return false;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Objects.requireNonNull(codec.read(reader), "JSON root is missing");
            return true;
        } catch (Exception exception) {
            preserveUnreadable(file);
            return false;
        }
    }

    private static void writeAtomicallyNbt(Path target, CompoundTag value, boolean fsync) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path temp = tempPath(target);
        try {
            serializeNbt(temp, value, target);
            readNbtStrict(temp, target);
            if (fsync) fsync(temp);
            moveReplace(temp, target);
            if (fsync) {
                fsync(target);
                syncDirectory(target.toAbsolutePath().getParent());
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void serializeNbt(Path target, CompoundTag value, Path budgetSource) throws IOException {
        long limit = budgetSource.getFileName().toString().equals("transaction.nbt") ? JOURNAL_FILE_LIMIT : NBT_FILE_LIMIT;
        try (var stream = new BufferedOutputStream(
                new java.io.FilterOutputStream(Files.newOutputStream(target, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                    private long written;

                    @Override
                    public void write(int value) throws IOException {
                        this.reserve(1);
                        this.out.write(value);
                    }

                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        this.reserve(length);
                        this.out.write(bytes, offset, length);
                    }

                    private void reserve(int count) throws IOException {
                        if (count > limit - this.written) throw new IOException("Saved NBT exceeds its file-size limit: " + budgetSource.getFileName());
                        this.written += count;
                    }
                })) {
            NbtIo.write(value, new DataOutputStream(stream));
        }
    }

    public static void syncDirectory(Path directory) throws IOException {
        if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) {
                channel.force(true);
            }
        }
    }

    private static void fsync(Path file) throws IOException {
        try (FileOutputStream stream = new FileOutputStream(file.toFile(), true)) {
            stream.getFD().sync();
        }
    }

    private static void backupExisting(Path target, Path backup) throws IOException {
        if (!Files.exists(target)) {
            return;
        }
        Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
        fsync(backup);
        syncDirectory(backup.toAbsolutePath().getParent());
    }

    private static void moveReplace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Path tempPath(Path target) throws IOException {
        return Files.createTempFile(target.toAbsolutePath().getParent(), target.getFileName() + ".", ".tmp");
    }

    private static Path backupPath(Path target) {
        return target.resolveSibling(target.getFileName() + ".bak");
    }

    public interface JsonCodec<T> {
        T read(Reader reader);

        void write(Writer writer, T value);
    }

    @FunctionalInterface
    private interface WriterAction {
        void write(Writer writer);
    }
}
