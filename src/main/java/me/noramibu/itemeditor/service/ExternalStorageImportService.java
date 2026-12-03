package me.noramibu.itemeditor.service;

import com.google.common.io.ByteStreams;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalItemImport;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalPageImport;
import me.noramibu.itemeditor.storage.StorageConstants;
import me.noramibu.itemeditor.storage.StorageItemBackupService;
import me.noramibu.itemeditor.storage.StorageMetadataUtil;
import me.noramibu.itemeditor.storage.StorageNbtSizeUtil.ImportBudget;
import me.noramibu.itemeditor.storage.StorageNbtSizeUtil.ImportLimitException;
import me.noramibu.itemeditor.util.AsyncDispatchUtil;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.inventory.Hotbar;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ExternalStorageImportService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalStorageImportService.class);
    private static final Pattern NBT_EDITOR_PAGE = Pattern.compile("page(\\d+)\\.nbt");
    private static final Pattern LIBRARIAN_PAGE = Pattern.compile("hotbar\\.(-?\\d+)\\.nbt");
    private static final ExecutorService IMPORT_EXECUTOR = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-external-storage-import");

    public CompletableFuture<ScanResult> scan(Minecraft minecraft) {
        Path gameDirectory = minecraft.gameDirectory.toPath();
        return CompletableFuture.supplyAsync(() -> new ScanResult(matchingFiles(nbtEditorClientChestPath(gameDirectory), NBT_EDITOR_PAGE).size(),
                matchingFiles(gameDirectory.resolve("hotbars"), LIBRARIAN_PAGE).size()), IMPORT_EXECUTOR);
    }

    public CompletableFuture<ImportReadResult> readImports(Minecraft minecraft, RegistryAccess registryAccess, boolean nbtEditor, boolean librarian,
            Consumer<ProgressUpdate> progress) {
        Path gameDirectory = minecraft.gameDirectory.toPath();
        DataFixer fixer = minecraft.getFixerUpper();
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return CompletableFuture.supplyAsync(() -> {
            ImportBudget budget = new ImportBudget();
            List<ExternalPageImport> pages = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            StorageItemBackupService backupService = new StorageItemBackupService(gameDirectory.resolve("itemeditor").resolve("backups").resolve("storage"));
            LOGGER.info("[Item Editor] External storage import started [nbtEditor={}] [librarian={}] [gameDir={}]", nbtEditor, librarian, gameDirectory);
            if (nbtEditor) {
                pages.addAll(this.readNbtEditorPages(nbtEditorClientChestPath(gameDirectory), access, fixer, backupService, warnings, progress, budget));
            }
            if (librarian) {
                pages.addAll(this.readLibrarianPages(gameDirectory.resolve("hotbars"), access, fixer, backupService, warnings, progress, budget));
            }
            emitProgress(progress, "read_done", "", pages.size(), pages.size(), 0);
            logImportResult(pages, warnings);
            return new ImportReadResult(pages, warnings);
        }, IMPORT_EXECUTOR);
    }

    private List<ExternalPageImport> readNbtEditorPages(Path directory, RegistryAccess registryAccess, DataFixer fixer, StorageItemBackupService backupService,
            List<String> warnings, Consumer<ProgressUpdate> progress) {
        return this.readNbtEditorPages(directory, registryAccess, fixer, backupService, warnings, progress, new ImportBudget());
    }

    private List<ExternalPageImport> readNbtEditorPages(Path directory, RegistryAccess registryAccess, DataFixer fixer, StorageItemBackupService backupService,
            List<String> warnings, Consumer<ProgressUpdate> progress, ImportBudget budget) {
        List<NumberedPath> files = matchingFiles(directory, NBT_EDITOR_PAGE);
        if (files.isEmpty()) {
            return List.of();
        }
        Map<Integer, String> namesByPage = readNbtEditorPageNames(directory.resolve("page_names.json"), budget);
        List<ExternalPageImport> pages = new ArrayList<>();
        for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            NumberedPath file = files.get(fileIndex);
            emitProgress(progress, "read_page", "NBT Editor", fileIndex + 1, files.size(), 0);
            try {
                budget.addFile();
                CompoundTag root = readNbt(file.path());
                budget.addNbt(root);
                int dataVersion = root.getIntOr("DataVersion", 0);
                if (dataVersion <= 0) {
                    warnings.add(ImportWarningContext.nbtEditor(file, -1).withStage("source_version")
                            .withError("page skipped: a known source Minecraft DataVersion is required; the original source file is unchanged"));
                    continue;
                }
                ListTag items = root.getList("items").orElseGet(ListTag::new);
                List<ExternalItemImport> importedItems = new ArrayList<>();
                int itemsToRead = Math.min(items.size(), StorageConstants.PAGE_SIZE);
                for (int index = 0; index < itemsToRead; index++) {
                    if (index % 9 == 0) {
                        emitProgress(progress, "read_items", "NBT Editor", fileIndex + 1, files.size(), index);
                    }
                    Tag rawItem = items.get(index);
                    if (!(rawItem instanceof CompoundTag itemTag)) {
                        continue;
                    }
                    budget.addItem();
                    ImportedItem imported = this.decodeItem(itemTag.copy(), dataVersion, registryAccess, fixer, backupService, warnings,
                            ImportWarningContext.nbtEditor(file, index + 1));
                    if (imported != null) {
                        budget.addNbt(imported.itemTag());
                        importedItems.add(new ExternalItemImport(index, imported.stack(), imported.itemTag(), imported.dataVersion()));
                    }
                }
                if (!importedItems.isEmpty()) {
                    budget.addPage();
                    pages.add(new ExternalPageImport(importedName(namesByPage.get(file.number()), "NBT Editor"), importedItems));
                }
            } catch (ImportLimitException limit) {
                LOGGER.warn("[Item Editor] External import stopped before saving: {}", limit.getMessage());
                throw limit;
            } catch (IOException | RuntimeException exception) {
                warnings.add(ImportWarningContext.nbtEditor(file, -1).withStage("read_page").withError(errorMessage(exception)));
            }
        }
        return pages;
    }

    private List<ExternalPageImport> readLibrarianPages(Path directory, RegistryAccess registryAccess, DataFixer fixer, StorageItemBackupService backupService,
            List<String> warnings, Consumer<ProgressUpdate> progress) {
        return this.readLibrarianPages(directory, registryAccess, fixer, backupService, warnings, progress, new ImportBudget());
    }

    private List<ExternalPageImport> readLibrarianPages(Path directory, RegistryAccess registryAccess, DataFixer fixer, StorageItemBackupService backupService,
            List<String> warnings, Consumer<ProgressUpdate> progress, ImportBudget budget) {
        List<NumberedPath> files = matchingFiles(directory, LIBRARIAN_PAGE);
        if (files.isEmpty()) {
            return List.of();
        }
        List<ExternalPageImport> pages = new ArrayList<>();
        for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            NumberedPath file = files.get(fileIndex);
            emitProgress(progress, "read_page", "Librarian", fileIndex + 1, files.size(), 0);
            try {
                budget.addFile();
                CompoundTag root = readNbt(file.path());
                budget.addNbt(root);
                int sourceDataVersion = ItemImportService.hotbarDataVersion(root);
                Map<Integer, List<ExternalItemImport>> itemsByPart = new TreeMap<>();
                int baseSlot = 0;
                for (int row : numericRowKeys(root)) {
                    for (int slot = 0; slot < 9; slot++)
                        budget.addItem();
                    emitProgress(progress, "read_items", "Librarian", fileIndex + 1, files.size(), baseSlot);
                    Tag rowTag = root.get(Integer.toString(row));
                    if (rowTag == null) {
                        continue;
                    }
                    if (!(rowTag instanceof ListTag items) || items.stream().anyMatch(item -> !(item instanceof CompoundTag))
                            || Hotbar.CODEC.parse(NbtOps.INSTANCE, rowTag).result().isEmpty()) {
                        CompoundTag rowBackup = new CompoundTag();
                        rowBackup.put("row", rowTag.copy());
                        String backup = backupExternalItem(backupService, "external_import_failed", rowBackup, ImportWarningContext.librarian(file, row),
                                sourceDataVersion, "failed to decode Librarian hotbar row");
                        warnings.add(ImportWarningContext.librarian(file, row).withStage("decode_row").withError("failed to decode row" + backup));
                        baseSlot += 9;
                        continue;
                    }
                    for (Tag rawItem : items) {
                        budget.addItem();
                        ImportedItem imported = this.decodeItem(((CompoundTag) rawItem).copy(), sourceDataVersion, registryAccess, fixer, backupService,
                                warnings, ImportWarningContext.librarian(file, row));
                        if (imported != null) {
                            budget.addNbt(imported.itemTag());
                            int part = baseSlot / StorageConstants.PAGE_SIZE;
                            itemsByPart.computeIfAbsent(part, ignored -> new ArrayList<>()).add(new ExternalItemImport(baseSlot % StorageConstants.PAGE_SIZE,
                                    imported.stack(), imported.itemTag(), imported.dataVersion()));
                        }
                        baseSlot++;
                    }
                }
                if (!itemsByPart.isEmpty()) {
                    String name = readLibrarianName(root);
                    boolean split = itemsByPart.size() > 1;
                    for (var part : itemsByPart.entrySet()) {
                        budget.addPage();
                        pages.add(new ExternalPageImport(split ? importedLibrarianPartName(name, part.getKey() + 1) : importedName(name, "Librarian"),
                                part.getValue()));
                    }
                }
            } catch (ImportLimitException limit) {
                LOGGER.warn("[Item Editor] External import stopped before saving: {}", limit.getMessage());
                throw limit;
            } catch (IOException | RuntimeException exception) {
                warnings.add(ImportWarningContext.librarian(file, -1).withStage("read_hotbar").withError(errorMessage(exception)));
            }
        }
        return pages;
    }

    private static String importedLibrarianPartName(String rawName, int part) {
        String base = rawName == null ? "" : rawName.trim();
        String suffix = "(part " + Math.max(1, part) + ") - imported from Librarian.";
        return base.isBlank() ? suffix : base + " " + suffix;
    }

    private ImportedItem decodeItem(CompoundTag originalTag, int rawDataVersion, RegistryAccess registryAccess, DataFixer fixer,
            StorageItemBackupService backupService, List<String> warnings, ImportWarningContext context) {
        String originalId = originalTag.getStringOr("id", "");
        int count = originalTag.getInt("count").orElseGet(() -> originalTag.getIntOr("Count", 1));
        if (originalTag.isEmpty() || originalId.equals("minecraft:air") || originalId.equals("air") || count <= 0) return null;
        CompoundTag decodeTag = originalTag.copy();
        if (decodeTag.getByte("dynamic").map(value -> value != 0).orElse(false)) decodeTag.remove("dynamic");
        int sourceDataVersion = rawDataVersion > 0 ? rawDataVersion : StorageMetadataUtil.currentDataVersion();
        int storedDataVersion = sourceDataVersion;
        String backup = "";
        String dfuStatus = "dfu=not_applicable";
        if (fixer == null) {
            dfuStatus = "dfu=unavailable";
        } else if (sourceDataVersion > 0 && sourceDataVersion < StorageMetadataUtil.currentDataVersion()) {
            dfuStatus = "dfu=attempted";
            try {
                Tag fixed = fixer.update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, decodeTag.copy()), sourceDataVersion,
                        StorageMetadataUtil.currentDataVersion()).getValue();
                if (fixed instanceof CompoundTag fixedCompound) {
                    decodeTag = fixedCompound;
                    storedDataVersion = StorageMetadataUtil.currentDataVersion();
                    dfuStatus = "dfu=applied";
                }
            } catch (RuntimeException exception) {
                dfuStatus = "dfu=failed";
                backup = backupExternalItem(backupService, "external_import_warning", originalTag, context, sourceDataVersion, errorMessage(exception));
                warnings.add(itemWarningContext(context, originalTag, sourceDataVersion, "dfu_item") + " error=\"" + errorMessage(exception) + backup + "\"");
            }
        }
        ItemStack stack = storedDataVersion != StorageMetadataUtil.currentDataVersion()
                ? ItemStack.EMPTY
                : ItemImportService.parseItemStack(decodeTag, registryAccess);
        if (stack.isEmpty()) {
            if (backup.isBlank()) {
                backup = backupExternalItem(backupService, "external_import_failed", originalTag, context, sourceDataVersion,
                        "kept as unavailable because the item could not be decoded; " + dfuStatus);
            }
            warnings.add(itemWarningContext(context, originalTag, sourceDataVersion, "decode_item")
                    + " error=\"kept as unavailable because the item could not be decoded" + "; " + dfuStatus + backup + "\"");
            return new ExternalItemImport(0, ItemStack.EMPTY, originalTag, sourceDataVersion).isPresent()
                    ? new ImportedItem(ItemStack.EMPTY, originalTag.copy(), sourceDataVersion)
                    : null;
        }
        return new ImportedItem(stack.copy(), decodeTag.copy(), storedDataVersion);
    }

    private static String itemWarningContext(ImportWarningContext context, CompoundTag itemTag, int dataVersion, String stage) {
        return context.withStage(stage) + " item=" + itemId(itemTag) + " dv=" + dataVersion;
    }

    private static String backupExternalItem(StorageItemBackupService backupService, String reason, CompoundTag itemTag, ImportWarningContext context,
            int sourceDataVersion, String message) {
        if (backupService == null || itemTag == null) {
            return "";
        }
        Path backup = backupService.backup(new StorageItemBackupService.BackupEvent("import", reason, context == null ? "" : context.source(),
                context == null ? -1 : context.page(), context == null ? -1 : context.slot(), "", -1, "", sourceDataVersion,
                StorageMetadataUtil.currentDataVersion(), Integer.toHexString(itemTag.hashCode()) + "|dv=" + sourceDataVersion,
                context == null ? "" : context.file(), context == null ? -1 : context.row(), context == null ? -1 : context.slot(), message), itemTag);
        return backup == null || backup.getFileName() == null ? "" : "; backup=" + backup.getFileName();
    }

    private static String itemId(CompoundTag itemTag) {
        if (itemTag == null) {
            return "<unknown>";
        }
        return itemTag.getString("id").filter(id -> !id.isBlank()).orElse("<unknown>");
    }

    private static void logImportResult(List<ExternalPageImport> pages, List<String> warnings) {
        LOGGER.info("[Item Editor] External storage import decoded [pages={}] [items={}] [warnings={}]", pages.size(),
                pages.stream().mapToInt(page -> page.items().size()).sum(), warnings.size());
        if (warnings.isEmpty()) {
            return;
        }
        LOGGER.warn("[Item Editor] External storage import warning details follow [count={}]", warnings.size());
        for (int index = 0; index < warnings.size(); index++) {
            LOGGER.warn("[Item Editor] External storage import warning [{}/{}] {}", index + 1, warnings.size(), warnings.get(index));
        }
    }

    private static List<Integer> numericRowKeys(CompoundTag tag) {
        List<Integer> rows = new ArrayList<>();
        for (String key : tag.keySet()) {
            try {
                rows.add(Integer.parseInt(key));
            } catch (NumberFormatException ignored) {
            }
        }
        rows.sort(Comparator.naturalOrder());
        return rows;
    }

    private static Map<Integer, String> readNbtEditorPageNames(Path path, ImportBudget budget) {
        if (!Files.isRegularFile(path)) {
            return Map.of();
        }
        Map<Integer, String> names = new HashMap<>();
        try {
            budget.addMetadataBytes(Files.size(path));
        } catch (IOException exception) {
            return Map.of();
        }
        try (Reader reader = new InputStreamReader(ByteStreams.limit(Files.newInputStream(path), 1024L * 1024 + 1), StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(reader);
            if (!root.isJsonObject()) {
                return Map.of();
            }
            JsonObject object = root.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                    names.put(entry.getValue().getAsInt(), entry.getKey());
                }
            }
        } catch (IOException | RuntimeException ignored) {
            return Map.of();
        }
        return names;
    }

    private static String readLibrarianName(CompoundTag root) {
        return root.getCompound("librarian").flatMap(meta -> meta.getString("name")).map(ExternalStorageImportService::componentJsonToMarkup).orElse("");
    }

    private static String componentJsonToMarkup(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return "";
        }
        try {
            DataResult<Component> parsed = ComponentSerialization.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(rawJson));
            return parsed.result().map(TextComponentUtil::toMarkup).orElse(rawJson);
        } catch (RuntimeException ignored) {
            return rawJson;
        }
    }

    private static String importedName(String rawName, String source) {
        String base = rawName == null ? "" : rawName.trim();
        String suffix = " (imported from " + source + ")";
        return base.isBlank() ? suffix.trim() : base + suffix;
    }

    private static CompoundTag readNbt(Path path) throws IOException {
        return StoragePageImportService.readTag(path);
    }

    private static Path nbtEditorClientChestPath(Path gameDirectory) {
        return gameDirectory.resolve("nbteditor").resolve("client_chest");
    }

    private static List<NumberedPath> matchingFiles(Path directory, Pattern pattern) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (var stream = Files.list(directory)) {
            List<NumberedPath> matches = stream.filter(Files::isRegularFile).map(path -> numberedPath(path, pattern)).filter(Objects::nonNull)
                    .limit(ImportBudget.MAX_FILES + 1L).sorted(Comparator.comparingInt(NumberedPath::number)).toList();
            if (matches.size() > ImportBudget.MAX_FILES) {
                throw new ImportLimitException("Import too large; split into smaller batches (more than " + ImportBudget.MAX_FILES
                        + " source files). No pages from this import were saved. Source files are unchanged.");
            }
            return matches;
        } catch (IOException ignored) {
            return List.of();
        }
    }

    private static NumberedPath numberedPath(Path path, Pattern pattern) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(Locale.ROOT);
        Matcher matcher = pattern.matcher(name);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return new NumberedPath(Integer.parseInt(matcher.group(1)), path);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String errorMessage(Throwable throwable) {
        if (throwable == null) {
            return "unknown error";
        }
        return throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    private static String safeText(String value) {
        return value == null || value.isBlank() ? "<unknown>" : value;
    }

    private static void emitProgress(Consumer<ProgressUpdate> progress, String phase, String source, int current, int total, int items) {
        if (progress != null) {
            progress.accept(new ProgressUpdate(phase, source, current, total, items));
        }
    }

    public record ScanResult(int nbtEditorPages, int librarianPages) {}

    public record ImportReadResult(List<ExternalPageImport> pages, List<String> warnings) {}

    public record ProgressUpdate(String phase, String source, int current, int total, int items) {}

    private record ImportedItem(ItemStack stack, CompoundTag itemTag, int dataVersion) {}

    private record ImportWarningContext(String source, int page, int slot, int row, String file, String stage) {
        private static ImportWarningContext nbtEditor(NumberedPath file, int slot) {
            return new ImportWarningContext("NBT Editor", file == null ? -1 : file.number(), slot, -1, fileName(file), "");
        }

        private static ImportWarningContext librarian(NumberedPath file, int row) {
            return new ImportWarningContext("Librarian", file == null ? -1 : file.number(), -1, row, fileName(file), "");
        }

        private ImportWarningContext withStage(String stage) {
            return new ImportWarningContext(this.source, this.page, this.slot, this.row, this.file, stage);
        }

        private String withError(String error) {
            return this + " error=\"" + error + "\"";
        }

        @Override
        public @NotNull String toString() {
            StringBuilder builder = new StringBuilder().append("source=\"").append(safeText(this.source)).append("\"");
            appendNumber(builder, "page", this.page);
            appendNumber(builder, "slot", this.slot);
            appendNumber(builder, "row", this.row);
            builder.append(" file=\"").append(safeText(this.file)).append("\"");
            if (this.stage != null && !this.stage.isBlank()) {
                builder.append(" stage=\"").append(this.stage).append("\"");
            }
            return builder.toString();
        }

        private static String fileName(NumberedPath file) {
            if (file == null || file.path() == null || file.path().getFileName() == null) {
                return "";
            }
            return file.path().getFileName().toString();
        }

        private static void appendNumber(StringBuilder builder, String name, int value) {
            if (value >= 0) {
                builder.append(" ").append(name).append("=").append(value);
            }
        }
    }

    private record NumberedPath(int number, Path path) {}
}
