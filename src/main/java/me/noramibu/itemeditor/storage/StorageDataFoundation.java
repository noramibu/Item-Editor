package me.noramibu.itemeditor.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import me.noramibu.itemeditor.storage.io.GsonJsonCodec;
import me.noramibu.itemeditor.storage.model.ColorsFileModel;
import me.noramibu.itemeditor.storage.model.PreferencesFileModel;
import me.noramibu.itemeditor.storage.model.RawEditorFileModel;
import me.noramibu.itemeditor.storage.model.RawEditorOptions;
import me.noramibu.itemeditor.storage.model.SavedIndexFileModel;
import me.noramibu.itemeditor.storage.model.SavedIndexItemEntry;
import me.noramibu.itemeditor.storage.model.SavedPageEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StorageDataFoundation {

    private static final Logger LOGGER = LoggerFactory.getLogger(StorageDataFoundation.class);
    private static final String DEFAULT_PAGE_NAME = "";
    private static final Pattern CHUNK_ID = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final StoragePaths paths;
    private final SavedStorageTransaction transactions;
    private final GsonJsonCodec<ColorsFileModel> colorsCodec;
    private final GsonJsonCodec<PreferencesFileModel> preferencesCodec;
    private final GsonJsonCodec<RawEditorFileModel> rawEditorCodec;
    private final Map<String, CompoundTag> manifests = new LinkedHashMap<>();
    private CompoundTag pageIndex;
    private long loadedRevision = -1L;
    private long loadedObservationEpoch = -1L;
    private volatile Path lastRebuildBackup;

    private StorageDataFoundation(StoragePaths paths) {
        this.paths = paths;
        this.transactions = new SavedStorageTransaction(paths.savedDirectory());
        this.colorsCodec = new GsonJsonCodec<>(GSON, ColorsFileModel.class);
        this.preferencesCodec = new GsonJsonCodec<>(GSON, PreferencesFileModel.class);
        this.rawEditorCodec = new GsonJsonCodec<>(GSON, RawEditorFileModel.class);
    }

    public static StorageDataFoundation create(Minecraft minecraft) {
        return new StorageDataFoundation(new StoragePaths(Objects.requireNonNull(minecraft, "minecraft")));
    }

    public void initialize() {
        try {
            AtomicFileUtil.ensureDirectories(this.paths.root(), this.paths.dataDirectory(), this.paths.savedDirectory(), this.paths.savedDataDirectory(),
                    this.paths.storageBackupsDirectory());
        } catch (IOException exception) {
            LOGGER.error("[Item Editor] Failed to create item editor storage directories", exception);
            return;
        }

        this.loadColors();
        this.loadPreferences();
        this.loadRawEditor();
    }

    public StoragePaths paths() {
        return this.paths;
    }

    public ColorsFileModel loadColors() {
        return sanitizeColors(AtomicFileUtil.readJson(this.paths.colorsFile(), this.colorsCodec, ColorsFileModel::new));
    }

    public void saveColors(ColorsFileModel model) {
        AtomicFileUtil.writeJson(this.paths.colorsFile(), this.colorsCodec, sanitizeColors(model));
    }

    public PreferencesFileModel loadPreferences() {
        return sanitizePreferences(AtomicFileUtil.readJson(this.paths.preferencesFile(), this.preferencesCodec, PreferencesFileModel::new));
    }

    public void savePreferences(PreferencesFileModel model) {
        AtomicFileUtil.writeJson(this.paths.preferencesFile(), this.preferencesCodec, sanitizePreferences(model));
    }

    public RawEditorFileModel loadRawEditor() {
        return sanitizeRawEditor(AtomicFileUtil.readJson(this.paths.rawEditorOptionsFile(), this.rawEditorCodec, RawEditorFileModel::new));
    }

    public void saveRawEditor(RawEditorFileModel model) {
        AtomicFileUtil.writeJson(this.paths.rawEditorOptionsFile(), this.rawEditorCodec, sanitizeRawEditor(model));
    }

    public SavedIndexFileModel loadSavedIndex() {
        return this.transaction(() -> {
            long revision = this.transactions.revision();
            if (this.pageIndex != null && this.loadedRevision == revision) {
                this.validateCachedPageIndex();
                return this.cachedIndex();
            }
            CompoundTag root = this.transactions.read(this.paths.savedIndexFile());
            if (root.isEmpty() && !Files.notExists(this.paths.savedDataDirectory())) {
                try (var files = Files.list(this.paths.savedDataDirectory())) {
                    if (files.anyMatch(path -> path.getFileName().toString().endsWith(".nbt") || path.getFileName().toString().endsWith(".nbt.bak"))) {
                        throw new IllegalStateException("Saved index is missing or empty; existing item data is preserved");
                    }
                } catch (IOException exception) {
                    throw new UncheckedIOException("Cannot inspect saved item data", exception);
                }
            }
            SavedIndexFileModel model = savedIndexFromTag(root);
            boolean legacy = !root.isEmpty() && model.schemaVersion < StorageConstants.SAVED_INDEX_SCHEMA_VERSION;
            if (!root.isEmpty() && !legacy) {
                this.manifests.clear();
                for (SavedPageEntry page : model.pages) {
                    CompoundTag chunk = this.readSavedChunk(page.chunkId);
                    CompoundTag manifest = manifestFromChunk(chunk, page.chunkId);
                    if (!savedPageEntryToTag(page).equals(manifest.get("page"))) {
                        throw new IllegalStateException("Saved chunk page does not match its index: " + page.chunkId);
                    }
                    this.manifests.put(page.chunkId, manifest);
                    appendManifestItems(model, manifest);
                }
            }
            sanitizeSavedIndex(model);
            if (legacy) {
                this.manifests.clear();
                this.pageIndex = null;
                int skipped = this.saveSavedIndex(model, root);
                Path backup = this.backupSavedStorage("before-schema-5", true);
                if (skipped > 0) {
                    LOGGER.warn("Skipping {} legacy storage entries with missing item data. Original storage backup: {}", skipped, backup);
                }
            } else {
                this.pageIndex = savedIndexToTag(model);
                this.loadedRevision = revision;
                if (root.isEmpty()) {
                    this.pageIndex = null;
                    this.saveSavedIndex(model);
                }
            }
            return model;
        });
    }

    public void saveSavedIndex(SavedIndexFileModel model) {
        this.saveSavedIndex(model, null);
    }

    private int saveSavedIndex(SavedIndexFileModel model, CompoundTag legacyIndex) {
        return this.transaction(() -> {
            this.validateCachedPageIndex();
            sanitizeSavedIndex(model);
            Set<String> missingLegacyItems = legacyIndex == null ? Set.of() : new HashSet<>();
            Set<String> unversionedLegacyItems = legacyIndex == null ? Set.of() : new HashSet<>();
            if (legacyIndex != null) {
                for (var value : legacyIndex.getListOrEmpty("items")) {
                    CompoundTag entry = (CompoundTag) value;
                    if (entry.getIntOr("dataVersion", 0) <= 0) unversionedLegacyItems.add(entry.getStringOr("id", ""));
                }
            }
            Map<String, List<SavedIndexItemEntry>> items = new LinkedHashMap<>();
            for (SavedIndexItemEntry item : model.items)
                items.computeIfAbsent(item.chunkId, ignored -> new ArrayList<>()).add(item);
            Map<String, CompoundTag> next = new LinkedHashMap<>();
            for (SavedPageEntry page : model.pages) {
                CompoundTag manifest = new CompoundTag();
                manifest.put("page", savedPageEntryToTag(page));
                ListTag entries = new ListTag();
                List<SavedIndexItemEntry> pageItems = items.getOrDefault(page.chunkId, List.of());
                Map<Integer, Integer> previousVersions = new LinkedHashMap<>();
                CompoundTag previousManifest = this.manifests.get(page.chunkId);
                if (previousManifest != null) {
                    for (var value : previousManifest.getListOrEmpty("items")) {
                        CompoundTag previous = (CompoundTag) value;
                        previousVersions.put(previous.getIntOr("slotInChunk", -1), previous.getIntOr("dataVersion", 0));
                    }
                }
                CompoundTag chunk = null;
                for (SavedIndexItemEntry entry : pageItems) {
                    if (this.transactions.isStaged(this.paths.chunkFile(page.chunkId))
                            || previousVersions.getOrDefault(entry.slotInChunk, -1) != entry.dataVersion || entry.contentHash == null
                            || entry.contentHash.isBlank() || entry.contentHashWithoutCount == null || entry.contentHashWithoutCount.isBlank()) {
                        if (chunk == null) chunk = this.readSavedChunk(page.chunkId);
                        String slotKey = "slot_" + entry.slotInChunk;
                        CompoundTag raw = chunk.getCompoundOrEmpty(slotKey).getCompoundOrEmpty("item");
                        if (raw.isEmpty()) {
                            if (legacyIndex == null || !isMissingLegacyItem(chunk, slotKey, entry.id)) {
                                throw new IllegalStateException("Saved chunk item is missing: " + entry.id);
                            }
                            chunk.remove(slotKey);
                            missingLegacyItems.add(entry.id);
                            continue;
                        }
                        if (unversionedLegacyItems.contains(entry.id)) {
                            throw new IllegalStateException(
                                    "Old index has an item with an unknown source data version. Restore an index or backup with its original dataVersion; original files are preserved.");
                        }
                        entry.contentHash = SavedItemContentHash.hash(raw, entry.dataVersion, true);
                        entry.contentHashWithoutCount = SavedItemContentHash.hash(raw, entry.dataVersion, false);
                    }
                    entries.add(savedIndexEntryToTag(entry));
                }
                manifest.put("items", entries);
                next.put(page.chunkId, manifest);
                if (!manifest.equals(this.manifests.get(page.chunkId))) {
                    if (chunk == null) chunk = this.readSavedChunk(page.chunkId);
                    SavedChunkCodec.fromTag(chunk, page.chunkId);
                    attachManifest(chunk, manifest);
                    manifestFromChunk(chunk, page.chunkId);
                    this.transactions.writeChecked(this.paths.chunkFile(page.chunkId), chunk);
                }
            }
            if (!missingLegacyItems.isEmpty()) model.items.removeIf(entry -> missingLegacyItems.contains(entry.id));
            CompoundTag index = savedIndexToTag(model);
            if (!index.equals(this.pageIndex)) this.transactions.write(this.paths.savedIndexFile(), index);
            this.manifests.clear();
            this.manifests.putAll(next);
            this.pageIndex = index;
            return missingLegacyItems.size();
        });
    }

    private static boolean isMissingLegacyItem(CompoundTag chunk, String slotKey, String id) {
        var value = chunk.get(slotKey);
        if (value == null) return true;
        if (!(value instanceof CompoundTag slot) || !id.equals(slot.getStringOr("id", ""))) return false;
        var item = slot.get("item");
        return item == null || item instanceof CompoundTag payload && payload.isEmpty();
    }

    <T> T transaction(Supplier<T> action) {
        synchronized (this.transactions) {
            try {
                T result = this.transactions.execute(() -> {
                    long revision = this.transactions.revision();
                    long epoch = this.transactions.observationEpoch();
                    if (this.loadedRevision != revision || this.loadedObservationEpoch != epoch) {
                        this.pageIndex = null;
                        this.manifests.clear();
                    }
                    this.loadedRevision = revision;
                    this.loadedObservationEpoch = epoch;
                    return action.get();
                });
                this.loadedRevision = this.transactions.currentRevision();
                this.loadedObservationEpoch = this.transactions.observationEpoch();
                return result;
            } catch (RuntimeException | Error failure) {
                this.loadedRevision = -1L;
                this.pageIndex = null;
                this.manifests.clear();
                this.transactions.resetChunkObservations();
                throw failure;
            }
        }
    }

    public long savedObservationEpoch() {
        return this.transactions.observationEpoch();
    }

    public long refreshSavedRevision() {
        return this.transaction(this.transactions::currentRevision);
    }

    public long savedRevision() {
        return this.transactions.resultRevision();
    }

    public Path backupSavedStorage(String reason) {
        return this.transaction(() -> this.backupSavedStorage(reason, false));
    }

    private Path backupSavedStorage(String reason, boolean reuseUnchanged) {
        String name = reason == null ? "snapshot" : reason.replaceAll("[^A-Za-z0-9_-]", "-");
        Path destination = this.paths.storageBackupsDirectory().resolve(name + "-" + System.currentTimeMillis() + "-" + UUID.randomUUID());
        try {
            for (Path parent = destination.getParent(); parent != null; parent = parent.getParent()) {
                if (Files.isSymbolicLink(parent)) throw new IOException("Cannot snapshot through a symbolic backup directory: " + parent);
            }
            String fingerprint = storageFingerprint(this.paths.savedDirectory());
            if (reuseUnchanged && Files.isDirectory(destination.getParent())) {
                try (var backups = Files.list(destination.getParent())) {
                    for (Path backup : backups.filter(path -> path.getFileName().toString().startsWith(name + "-")).toList()) {
                        try {
                            CompoundTag marker = AtomicFileUtil.readNbtStrict(backup.resolve("snapshot-complete.nbt"));
                            if (fingerprint.equals(marker.getStringOr("sourceFingerprint", "")) && fingerprint.equals(storageFingerprint(backup)))
                                return backup;
                        } catch (IOException | RuntimeException ignored) {
                        }
                    }
                }
            }
            Files.createDirectories(destination);
            try (var paths = Files.walk(this.paths.savedDirectory())) {
                for (Path source : paths.toList()) {
                    if (Files.isSymbolicLink(source)) throw new IOException("Cannot snapshot symbolic storage paths: " + source);
                    Path relative = this.paths.savedDirectory().relativize(source);
                    if (relative.toString().equals("storage.lock")) continue;
                    Path target = destination.resolve(relative);
                    if (Files.isDirectory(source)) {
                        Files.createDirectories(target);
                    } else {
                        Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
                        try (var channel = FileChannel.open(target, StandardOpenOption.WRITE)) {
                            channel.force(true);
                        }
                    }
                }
            }
            if (!fingerprint.equals(storageFingerprint(destination)) || !fingerprint.equals(storageFingerprint(this.paths.savedDirectory()))) {
                throw new IOException("Saved storage changed while its snapshot was being verified");
            }
            CompoundTag complete = new CompoundTag();
            complete.putString("reason", name);
            complete.putLong("createdAt", System.currentTimeMillis());
            complete.putString("sourceFingerprint", fingerprint);
            AtomicFileUtil.writeNbt(destination.resolve("snapshot-complete.nbt"), complete);
            try (var directories = Files.walk(destination)) {
                for (Path directory : directories.filter(Files::isDirectory).sorted(Comparator.reverseOrder()).toList()) {
                    AtomicFileUtil.syncDirectory(directory);
                }
            }
            AtomicFileUtil.syncDirectory(destination.getParent());
            return destination;
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot back up saved storage; original files were not changed", exception);
        }
    }

    private static String storageFingerprint(Path directory) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (!Files.exists(directory)) return HexFormat.of().formatHex(digest.digest());
            try (var files = Files.walk(directory)) {
                for (Path file : files.sorted().toList()) {
                    if (Files.isSymbolicLink(file)) throw new IOException("Cannot verify symbolic storage paths: " + file);
                    if (Files.isDirectory(file)) continue;
                    String relative = directory.relativize(file).toString().replace('\\', '/');
                    if (relative.equals("storage.lock") || relative.equals("snapshot-complete.nbt")) continue;
                    if (!Files.isRegularFile(file)) throw new IOException("Cannot verify non-regular storage file: " + file);
                    byte[] name = relative.getBytes(StandardCharsets.UTF_8);
                    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(name.length).array());
                    digest.update(name);
                    digest.update(ByteBuffer.allocate(Long.BYTES).putLong(Files.size(file)).array());
                    try (var input = Files.newInputStream(file)) {
                        byte[] buffer = new byte[8192];
                        for (int count; (count = input.read(buffer)) >= 0;)
                            digest.update(buffer, 0, count);
                    }
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public SavedIndexFileModel rebuildSavedIndex() {
        synchronized (this.transactions) {
            try {
                SavedIndexFileModel result = this.transactions.executeRecovery(() -> this.transaction(() -> {
                    this.transactions.resetChunkObservations();
                    SavedIndexFileModel recovered = new SavedIndexFileModel();
                    Map<String, CompoundTag> chunks = new LinkedHashMap<>();
                    try {
                        if (Files.exists(this.paths.savedIndexFile())) {
                            CompoundTag existing = null;
                            try {
                                existing = AtomicFileUtil.readNbtStrict(this.paths.savedIndexFile());
                            } catch (IOException ignored) {
                            }
                            if (existing != null && existing.getIntOr("schemaVersion", 0) > StorageConstants.SAVED_INDEX_SCHEMA_VERSION) {
                                throw new IllegalStateException("The index was written by a newer storage version; use that version to recover it");
                            }
                        }
                        if (Files.exists(this.paths.savedDataDirectory())) {
                            Set<String> ids = new java.util.TreeSet<>();
                            try (var files = Files.list(this.paths.savedDataDirectory())) {
                                for (Path file : files.toList()) {
                                    String name = file.getFileName().toString();
                                    if (name.matches("[A-Za-z0-9_-]+\\.nbt(?:\\.bak)?")) ids.add(name.replaceFirst("\\.nbt(?:\\.bak)?$", ""));
                                }
                            }
                            for (String id : ids) {
                                CompoundTag chunk = this.readSavedChunk(id);
                                if (chunk.getIntOr("schemaVersion", 1) == 1 && SavedChunkCodec.fromTag(chunk, id).entries().isEmpty()) continue;
                                CompoundTag manifest = manifestFromChunk(chunk, id);
                                recovered.pages.add(savedPageEntryFromTag(manifest.getCompoundOrEmpty("page")));
                                appendManifestItems(recovered, manifest);
                                chunks.put(id, chunk);
                            }
                        }
                    } catch (IOException exception) {
                        throw new UncheckedIOException("Cannot inspect saved chunks for index recovery", exception);
                    }
                    sanitizeSavedIndex(recovered);
                    this.pageIndex = null;
                    this.manifests.clear();
                    chunks.forEach((id, chunk) -> this.transactions.writeChecked(this.paths.chunkFile(id), chunk));
                    this.saveSavedIndex(recovered);
                    return recovered;
                }), () -> this.lastRebuildBackup = this.backupSavedStorage("before-index-rebuild", false));
                this.loadedRevision = this.transactions.currentRevision();
                this.loadedObservationEpoch = this.transactions.observationEpoch();
                return result;
            } catch (RuntimeException | Error failure) {
                this.loadedRevision = -1L;
                this.pageIndex = null;
                this.manifests.clear();
                this.transactions.resetChunkObservations();
                throw failure;
            }
        }
    }

    public Path lastRebuildBackup() {
        return this.lastRebuildBackup;
    }

    CompoundTag readSavedChunk(String chunkId) {
        return this.transactions.read(this.paths.chunkFile(chunkId));
    }

    void writeSavedChunk(String chunkId, CompoundTag data) {
        this.transaction(() -> {
            CompoundTag manifest = this.manifests.get(chunkId);
            CompoundTag updated = null;
            if (manifest != null) {
                updated = manifest.copy();
                for (var value : updated.getListOrEmpty("items")) {
                    CompoundTag entry = (CompoundTag) value;
                    CompoundTag slot = data.getCompoundOrEmpty("slot_" + entry.getIntOr("slotInChunk", -1));
                    if (!slot.getStringOr("id", "").equals(entry.getStringOr("id", "")) || !(slot.get("item") instanceof CompoundTag raw)) continue;
                    int version = entry.getIntOr("dataVersion", 0);
                    entry.putString("contentHash", SavedItemContentHash.hash(raw, version, true));
                    entry.putString("contentHashWithoutCount", SavedItemContentHash.hash(raw, version, false));
                }
                attachManifest(data, updated);
            }
            this.transactions.writeChecked(this.paths.chunkFile(chunkId), data);
            if (updated != null) this.manifests.put(chunkId, updated);
            return null;
        });
    }

    void deleteSavedChunk(String chunkId) {
        if (!CHUNK_ID.matcher(chunkId).matches()) throw new IllegalArgumentException("Invalid saved chunk identifier");
        this.transactions.deleteChecked(this.paths.chunkFile(chunkId));
    }

    private SavedIndexFileModel cachedIndex() {
        SavedIndexFileModel model = savedIndexFromTag(this.pageIndex);
        for (CompoundTag manifest : this.manifests.values())
            appendManifestItems(model, manifest);
        return sanitizeSavedIndex(model);
    }

    private void validateCachedPageIndex() {
        if (this.pageIndex == null) return;
        CompoundTag current = this.transactions.read(this.paths.savedIndexFile());
        if (!current.equals(this.pageIndex)) {
            throw new IllegalStateException(
                    "Saved page index changed or is damaged; original files are preserved. Reload storage or rebuild the index from chunks.");
        }
    }

    private static void appendManifestItems(SavedIndexFileModel model, CompoundTag manifest) {
        for (var value : manifest.getListOrEmpty("items")) {
            if (!(value instanceof CompoundTag entry)) throw new IllegalStateException("Invalid saved chunk manifest entry");
            model.items.add(savedIndexEntryFromTag(entry));
        }
    }

    private static void attachManifest(CompoundTag chunk, CompoundTag manifest) {
        chunk.putInt("schemaVersion", StorageConstants.SAVED_CHUNK_SCHEMA_VERSION);
        chunk.putString("chunkId", manifest.getCompoundOrEmpty("page").getStringOr("chunkId", ""));
        chunk.put("page", manifest.getCompoundOrEmpty("page").copy());
        chunk.put("manifest", manifest.getListOrEmpty("items").copy());
        for (var value : manifest.getListOrEmpty("items")) {
            CompoundTag entry = (CompoundTag) value;
            CompoundTag slot = chunk.getCompoundOrEmpty("slot_" + entry.getIntOr("slotInChunk", -1));
            slot.putInt("dataVersion", entry.getIntOr("dataVersion", 0));
        }
    }

    private static CompoundTag manifestFromChunk(CompoundTag chunk, String chunkId) {
        SavedChunkCodec.SavedChunkData decoded = SavedChunkCodec.fromTag(chunk, chunkId);
        if (chunk.getIntOr("schemaVersion", 1) != StorageConstants.SAVED_CHUNK_SCHEMA_VERSION || !(chunk.get("page") instanceof CompoundTag page)
                || !(chunk.get("manifest") instanceof ListTag entries)) {
            throw new IllegalStateException(
                    "Chunk " + chunkId + " has no recovery metadata. Restore the old index or a backup; its source data version is unknown.");
        }
        if (!chunkId.equals(page.getStringOr("chunkId", ""))) throw new IllegalStateException("Invalid recovery page in " + chunkId);
        Set<Integer> slots = new HashSet<>();
        for (var value : entries) {
            if (!(value instanceof CompoundTag item) || item.getIntOr("dataVersion", 0) <= 0)
                throw new IllegalStateException("Missing source data version in " + chunkId);
            int slot = item.getIntOr("slotInChunk", -1);
            var raw = decoded.entries().get(slot);
            if (!slots.add(slot) || raw == null || !raw.id().equals(item.getStringOr("id", "")) || !chunkId.equals(item.getStringOr("chunkId", ""))
                    || chunk.getCompoundOrEmpty("slot_" + slot).getIntOr("dataVersion", 0) != item.getIntOr("dataVersion", 0)) {
                throw new IllegalStateException("Invalid recovery item or source data version in " + chunkId);
            }
        }
        if (slots.size() != decoded.entries().size()) throw new IllegalStateException("Incomplete recovery metadata in " + chunkId);
        CompoundTag manifest = new CompoundTag();
        manifest.put("page", page.copy());
        manifest.put("items", entries.copy());
        return manifest;
    }

    private static SavedIndexFileModel savedIndexFromTag(CompoundTag root) {
        if (root.getIntOr("schemaVersion", 0) == StorageConstants.SAVED_INDEX_SCHEMA_VERSION && !(root.get("pages") instanceof ListTag)) {
            throw new IllegalStateException("Missing saved page list");
        }
        if (root.getIntOr("schemaVersion", 0) == StorageConstants.SAVED_INDEX_SCHEMA_VERSION && root.contains("items")) {
            throw new IllegalStateException("Invalid item list in the page-only saved index");
        }
        if (root.contains("pages") && !(root.get("pages") instanceof ListTag)
                || !root.isEmpty() && root.getIntOr("schemaVersion", 0) < 5 && !(root.get("items") instanceof ListTag)) {
            throw new IllegalStateException("Invalid saved index lists");
        }
        SavedIndexFileModel model = new SavedIndexFileModel();
        model.schemaVersion = root.getIntOr("schemaVersion", root.contains("schemaVersion") ? 0 : StorageConstants.SAVED_INDEX_SCHEMA_VERSION);
        model.pageSize = root.getIntOr("pageSize", StorageConstants.PAGE_SIZE);
        model.chunkSize = root.getIntOr("chunkSize", StorageConstants.CHUNK_SIZE);

        for (var tag : root.getListOrEmpty("pages")) {
            if (!(tag instanceof CompoundTag page)) {
                throw new IllegalStateException("Invalid saved index page");
            }
            model.pages.add(savedPageEntryFromTag(page));
        }

        for (var tag : root.getListOrEmpty("items")) {
            if (!(tag instanceof CompoundTag item)) {
                throw new IllegalStateException("Invalid saved index item");
            }
            model.items.add(savedIndexEntryFromTag(item));
        }
        return model;
    }

    private static CompoundTag savedIndexToTag(SavedIndexFileModel model) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", model.schemaVersion);
        root.putInt("pageSize", model.pageSize);
        root.putInt("chunkSize", model.chunkSize);

        ListTag pages = new ListTag();
        for (SavedPageEntry page : model.pages) {
            if (page == null || page.id == null || page.id.isBlank()) {
                continue;
            }
            pages.add(savedPageEntryToTag(page));
        }
        root.put("pages", pages);

        return root;
    }

    private static SavedPageEntry savedPageEntryFromTag(CompoundTag pageTag) {
        SavedPageEntry page = new SavedPageEntry();
        page.id = pageTag.getStringOr("id", "");
        page.chunkId = pageTag.getStringOr("chunkId", "");
        page.order = pageTag.getIntOr("order", pageTag.contains("order") ? -1 : 0);
        page.name = pageTag.getStringOr("name", "");
        page.namePlain = pageTag.getStringOr("namePlain", "");
        page.createdAt = pageTag.getLongOr("createdAt", 0L);
        page.updatedAt = pageTag.getLongOr("updatedAt", 0L);
        return page;
    }

    private static CompoundTag savedPageEntryToTag(SavedPageEntry page) {
        CompoundTag pageTag = new CompoundTag();
        pageTag.putString("id", page.id == null ? "" : page.id);
        pageTag.putString("chunkId", page.chunkId == null ? "" : page.chunkId);
        pageTag.putInt("order", Math.max(0, page.order));
        pageTag.putString("name", page.name == null ? "" : page.name);
        pageTag.putString("namePlain", page.namePlain == null ? "" : page.namePlain);
        pageTag.putLong("createdAt", Math.max(0L, page.createdAt));
        pageTag.putLong("updatedAt", Math.max(0L, page.updatedAt));
        return pageTag;
    }

    private static SavedIndexItemEntry savedIndexEntryFromTag(CompoundTag entryTag) {
        SavedIndexItemEntry entry = new SavedIndexItemEntry();
        entry.id = entryTag.getStringOr("id", "");
        entry.pageId = entryTag.getStringOr("pageId", "");
        entry.chunkId = entryTag.getStringOr("chunkId", "");
        entry.slotInChunk = entryTag.getIntOr("slotInChunk", -1);
        entry.page = entryTag.getIntOr("page", 1);
        entry.slotInPage = entryTag.getIntOr("slotInPage", entryTag.contains("slotInPage") ? -1 : entry.slotInChunk);
        entry.savedAt = entryTag.getLongOr("savedAt", 0L);
        entry.updatedAt = entryTag.getLongOr("updatedAt", 0L);
        entry.minecraftVersion = entryTag.getStringOr("minecraftVersion", StorageMetadataUtil.currentMinecraftVersion());
        entry.dataVersion = entryTag.getIntOr("dataVersion", StorageMetadataUtil.currentDataVersion());
        entry.contentHash = entryTag.getStringOr("contentHash", "");
        entry.contentHashWithoutCount = entryTag.getStringOr("contentHashWithoutCount", "");
        entry.itemRegistryKey = entryTag.getStringOr("itemRegistryKey", "");
        entry.stackCount = entryTag.getIntOr("stackCount", 1);
        entry.nbtBytes = Math.max(0, entryTag.getIntOr("nbtBytes", 0));
        entry.customNamePlain = entryTag.getStringOr("customNamePlain", "");
        ListTag lore = entryTag.getListOrEmpty("lorePlain");
        for (int index = 0; index < lore.size(); index++) {
            entry.lorePlain.add(lore.getStringOr(index, ""));
        }
        return entry;
    }

    private static CompoundTag savedIndexEntryToTag(SavedIndexItemEntry entry) {
        CompoundTag entryTag = new CompoundTag();
        entryTag.putString("id", entry.id);
        entryTag.putString("pageId", entry.pageId == null ? "" : entry.pageId);
        entryTag.putString("chunkId", entry.chunkId == null ? "" : entry.chunkId);
        entryTag.putInt("slotInChunk", entry.slotInChunk);
        entryTag.putInt("page", entry.page);
        entryTag.putInt("slotInPage", entry.slotInPage);
        entryTag.putLong("savedAt", entry.savedAt);
        entryTag.putLong("updatedAt", entry.updatedAt);
        entryTag.putString("minecraftVersion",
                entry.minecraftVersion == null || entry.minecraftVersion.isBlank() ? StorageMetadataUtil.currentMinecraftVersion() : entry.minecraftVersion);
        entryTag.putInt("dataVersion", normalizedDataVersion(entry.dataVersion));
        if (entry.contentHash != null && !entry.contentHash.isBlank()) entryTag.putString("contentHash", entry.contentHash);
        if (entry.contentHashWithoutCount != null && !entry.contentHashWithoutCount.isBlank())
            entryTag.putString("contentHashWithoutCount", entry.contentHashWithoutCount);
        entryTag.putString("itemRegistryKey", entry.itemRegistryKey == null ? "" : entry.itemRegistryKey);
        entryTag.putInt("stackCount", Math.max(1, entry.stackCount));
        entryTag.putInt("nbtBytes", Math.max(0, entry.nbtBytes));
        entryTag.putString("customNamePlain", entry.customNamePlain == null ? "" : entry.customNamePlain);
        ListTag lore = new ListTag();
        if (entry.lorePlain != null) {
            for (String line : entry.lorePlain) {
                lore.add(StringTag.valueOf(line == null ? "" : line));
            }
        }
        entryTag.put("lorePlain", lore);
        return entryTag;
    }

    private static ColorsFileModel sanitizeColors(ColorsFileModel source) {
        ColorsFileModel model = source == null ? new ColorsFileModel() : source;
        model.schemaVersion = StorageConstants.COLOR_SCHEMA_VERSION;
        model.color = Objects.requireNonNullElseGet(model.color, ArrayList::new);
        model.gradient = Objects.requireNonNullElseGet(model.gradient, ArrayList::new);
        model.shadow = Objects.requireNonNullElseGet(model.shadow, ArrayList::new);
        model.style = Objects.requireNonNullElseGet(model.style, ArrayList::new);
        return model;
    }

    private static RawEditorFileModel sanitizeRawEditor(RawEditorFileModel source) {
        RawEditorFileModel model = source == null ? new RawEditorFileModel() : source;
        model.schemaVersion = StorageConstants.RAW_EDITOR_SCHEMA_VERSION;
        model.options = Objects.requireNonNullElseGet(model.options, RawEditorOptions::new);
        return model;
    }

    private static PreferencesFileModel sanitizePreferences(PreferencesFileModel source) {
        PreferencesFileModel model = source == null ? new PreferencesFileModel() : source;
        model.storageMode = "MANAGE".equals(model.storageMode) ? "MANAGE" : "COPY_IMPORT";
        return model;
    }

    private static SavedIndexFileModel sanitizeSavedIndex(SavedIndexFileModel source) {
        SavedIndexFileModel model = source == null ? new SavedIndexFileModel() : source;
        if (model.schemaVersion < 1 || model.schemaVersion > StorageConstants.SAVED_INDEX_SCHEMA_VERSION) {
            throw new IllegalStateException("Unsupported saved index schema: " + model.schemaVersion);
        }
        model.schemaVersion = StorageConstants.SAVED_INDEX_SCHEMA_VERSION;
        model.pageSize = StorageConstants.PAGE_SIZE;
        model.chunkSize = StorageConstants.CHUNK_SIZE;
        model.pages = Objects.requireNonNullElseGet(model.pages, ArrayList::new);
        model.items = Objects.requireNonNullElseGet(model.items, ArrayList::new);
        normalizeSavedPages(model);
        normalizeSavedItems(model);
        return model;
    }

    private static void normalizeSavedPages(SavedIndexFileModel model) {
        Set<String> ids = new HashSet<>();
        Set<String> chunkIds = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        List<SavedPageEntry> normalized = new ArrayList<>();
        for (SavedPageEntry page : model.pages) {
            if (page == null) {
                continue;
            }
            int order = page.order;
            if (page.chunkId == null || !CHUNK_ID.matcher(page.chunkId).matches() || order < 0) {
                throw new IllegalStateException("Invalid saved index page location");
            }
            if (page.id == null || page.id.isBlank()) {
                page.id = page.chunkId;
            }
            if (!ids.add(page.id) || !chunkIds.add(page.chunkId) || !orders.add(order)) {
                throw new IllegalStateException("Duplicate saved index page location");
            }
            if (StorageMetadataUtil.isGeneratedDefaultName(page.name, order)) {
                page.name = DEFAULT_PAGE_NAME;
            }
            if (page.namePlain == null || StorageMetadataUtil.isGeneratedDefaultName(page.namePlain, order)) {
                page.namePlain = page.name;
            }
            normalized.add(page);
        }

        Map<Integer, SavedPageEntry> pagesByOrder = new LinkedHashMap<>();
        for (SavedPageEntry page : normalized) {
            pagesByOrder.put(page.order, page);
        }
        for (SavedIndexItemEntry entry : model.items) {
            if (entry == null || ids.contains(entry.pageId) || chunkIds.contains(entry.chunkId)) {
                continue;
            }
            int pageIndex = Math.max(0, entry.page - 1);
            if (!pagesByOrder.containsKey(pageIndex)) {
                SavedPageEntry page = defaultPage(pageIndex);
                page.chunkId = entry.chunkId == null || entry.chunkId.isBlank() ? nextChunkId(chunkIds) : entry.chunkId;
                page.id = page.chunkId;
                while (chunkIds.contains(page.chunkId) || ids.contains(page.id)) {
                    page.chunkId = nextChunkId(chunkIds);
                    page.id = page.chunkId;
                }
                pagesByOrder.put(pageIndex, page);
                normalized.add(page);
                chunkIds.add(page.chunkId);
                ids.add(page.id);
            }
        }
        normalized.sort(Comparator.comparingInt(page -> page.order));
        model.pages = normalized;
    }

    private static void normalizeSavedItems(SavedIndexFileModel model) {
        Map<String, SavedPageEntry> byId = new LinkedHashMap<>();
        Map<String, SavedPageEntry> byChunkId = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        Map<String, Set<Integer>> physicalSlots = new LinkedHashMap<>();
        Map<String, Set<Integer>> pageSlots = new LinkedHashMap<>();
        for (SavedPageEntry page : model.pages) {
            byId.put(page.id, page);
            byChunkId.put(page.chunkId, page);
        }
        for (SavedIndexItemEntry entry : model.items) {
            if (entry == null) {
                continue;
            }
            if (entry.id == null || entry.id.isBlank() || !ids.add(entry.id) || entry.chunkId == null || !CHUNK_ID.matcher(entry.chunkId).matches()
                    || entry.slotInChunk < 0 || entry.slotInChunk >= StorageConstants.CHUNK_SIZE || entry.slotInPage < 0
                    || entry.slotInPage >= StorageConstants.PAGE_SIZE) {
                throw new IllegalStateException("Invalid saved index item identity or location");
            }
            SavedPageEntry page = byId.get(entry.pageId);
            if (page != null && !page.chunkId.equals(entry.chunkId)) {
                throw new IllegalStateException("Saved item chunk does not match its page");
            }
            if (page == null) {
                page = byChunkId.get(entry.chunkId);
            }
            if (page == null) {
                throw new IllegalStateException("Saved item has no matching page for its chunk");
            }
            entry.pageId = page.id;
            entry.chunkId = page.chunkId;
            entry.page = page.order + 1;
            if (!physicalSlots.computeIfAbsent(entry.chunkId, ignored -> new HashSet<>()).add(entry.slotInChunk)
                    || !pageSlots.computeIfAbsent(page.id, ignored -> new HashSet<>()).add(entry.slotInPage)) {
                throw new IllegalStateException("Duplicate saved index item location");
            }
            if (entry.minecraftVersion == null || entry.minecraftVersion.isBlank()) {
                entry.minecraftVersion = StorageMetadataUtil.currentMinecraftVersion();
            }
            entry.dataVersion = normalizedDataVersion(entry.dataVersion);
            entry.lorePlain = Objects.requireNonNullElseGet(entry.lorePlain, ArrayList::new);
        }
    }

    private static SavedPageEntry defaultPage(int index) {
        SavedPageEntry page = new SavedPageEntry();
        page.id = chunkId(index);
        page.chunkId = chunkId(index);
        page.order = Math.max(0, index);
        page.name = DEFAULT_PAGE_NAME;
        page.namePlain = page.name;
        return page;
    }

    private static String nextChunkId(Set<String> usedChunkIds) {
        int index = 0;
        while (usedChunkIds.contains(chunkId(index))) {
            index++;
        }
        return chunkId(index);
    }

    private static String chunkId(int index) {
        return "chunk-" + Math.max(0, index);
    }

    private static int normalizedDataVersion(int dataVersion) {
        return dataVersion > 0 ? dataVersion : StorageMetadataUtil.currentDataVersion();
    }
}
