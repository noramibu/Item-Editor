package me.noramibu.itemeditor.service;

import com.google.common.io.ByteStreams;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.DataResult;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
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
import me.noramibu.itemeditor.util.ItemStackMigration;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.inventory.Hotbar;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ExternalStorageImportService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalStorageImportService.class);
    private static final ExecutorService IMPORT_EXECUTOR = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-external-storage-import");

    public CompletableFuture<ScanResult> scan(Minecraft minecraft) {
        Path gameDirectory = minecraft.gameDirectory.toPath();
        return CompletableFuture.supplyAsync(() -> new ScanResult(matchingFiles(nbtEditorClientChestPath(gameDirectory), PageSource.NBT_EDITOR.pattern).size(),
                matchingFiles(gameDirectory.resolve("hotbars"), PageSource.LIBRARIAN.pattern).size()), IMPORT_EXECUTOR);
    }

    public CompletableFuture<ImportReadResult> readImports(Minecraft minecraft, RegistryAccess registryAccess, boolean nbtEditor, boolean librarian,
            Consumer<ProgressUpdate> progress) {
        Path gameDirectory = minecraft.gameDirectory.toPath();
        DataFixer fixer = minecraft.getFixerUpper();
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        var result = new CompletableFuture<ImportReadResult>();
        return result.completeAsync(() -> {
            List<ExternalPageImport> pages = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            var backupService = new StorageItemBackupService(gameDirectory.resolve("itemeditor").resolve("backups").resolve("storage"));
            var request = new ImportRequest(access, fixer, backupService, warnings, progress, new ImportBudget(), result::isCancelled);
            LOGGER.info("[Item Editor] External storage import started [nbtEditor={}] [librarian={}] [gameDir={}]", nbtEditor, librarian, gameDirectory);
            if (nbtEditor) {
                pages.addAll(this.readPages(nbtEditorClientChestPath(gameDirectory), PageSource.NBT_EDITOR, request));
            }
            if (librarian) {
                pages.addAll(this.readPages(gameDirectory.resolve("hotbars"), PageSource.LIBRARIAN, request));
            }
            request.checkCancelled();
            emitProgress(progress, "read_done", "", pages.size(), pages.size(), 0);
            logImportResult(pages, warnings);
            return new ImportReadResult(pages, warnings);
        }, IMPORT_EXECUTOR);
    }

    List<ExternalPageImport> readPages(Path directory, PageSource source, ImportRequest request) {
        request.checkCancelled();
        List<NumberedPath> files = matchingFiles(directory, source.pattern);
        if (files.isEmpty()) return List.of();

        Map<Integer, String> names = source == PageSource.NBT_EDITOR
                ? readNbtEditorPageNames(directory.resolve("page_names.json"), request.budget())
                : Map.of();
        List<ExternalPageImport> pages = new ArrayList<>();
        for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            request.checkCancelled();
            NumberedPath file = files.get(fileIndex);
            int current = fileIndex + 1;
            emitProgress(request.progress(), "read_page", source.label, current, files.size(), 0);
            try {
                request.checkCancelled();
                request.budget().addFile();
                CompoundTag root = StoragePageImportService.readTag(file.path());
                request.checkCancelled();
                request.budget().addNbt(root);
                IntConsumer reportItems = count -> {
                    emitProgress(request.progress(), "read_items", source.label, current, files.size(), count);
                    request.checkCancelled();
                };
                switch (source) {
                    case NBT_EDITOR -> this.readNbtEditorPage(file, root, names.get(file.number()), request, reportItems, pages);
                    case LIBRARIAN -> this.readLibrarianPage(file, root, request, reportItems, pages);
                }
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (ImportLimitException limit) {
                LOGGER.warn("[Item Editor] External import stopped before saving: {}", limit.getMessage());
                throw limit;
            } catch (IOException | RuntimeException exception) {
                request.warnings().add(
                        new ImportWarningContext(source.label, file.number(), -1, -1, file.fileName(), source.failureStage).withError(errorMessage(exception)));
            }
        }
        request.checkCancelled();
        return pages;
    }

    private void readNbtEditorPage(NumberedPath file, CompoundTag root, String name, ImportRequest request, IntConsumer reportItems,
            List<ExternalPageImport> pages) {
        int dataVersion = root.getIntOr("DataVersion", 0);
        if (dataVersion <= 0) {
            request.warnings().add(ImportWarningContext.nbtEditor(file, -1).withStage("source_version")
                    .withError("page skipped: a known source Minecraft DataVersion is required; the original source file is unchanged"));
            return;
        }
        ListTag items = root.getList("items").orElseGet(ListTag::new);
        List<ExternalItemImport> importedItems = new ArrayList<>();
        int itemsToRead = Math.min(items.size(), StorageConstants.PAGE_SIZE);
        for (int index = 0; index < itemsToRead; index++) {
            request.checkCancelled();
            if (index % 9 == 0) reportItems.accept(index);
            if (!(items.get(index) instanceof CompoundTag itemTag)) continue;
            request.budget().addItem();
            int itemVersion = NbtUtils.getDataVersion(itemTag, dataVersion);
            ImportedItem imported = this.decodeItem(itemTag, itemVersion > 0 ? itemVersion : dataVersion, request,
                    ImportWarningContext.nbtEditor(file, index + 1));
            if (imported != null) {
                request.budget().addNbt(imported.itemTag());
                importedItems.add(new ExternalItemImport(index, imported.stack(), imported.itemTag(), imported.dataVersion()));
            }
        }
        if (!importedItems.isEmpty()) {
            request.budget().addPage();
            pages.add(new ExternalPageImport(importedName(name, PageSource.NBT_EDITOR.label), importedItems));
        }
    }

    private void readLibrarianPage(NumberedPath file, CompoundTag root, ImportRequest request, IntConsumer reportItems, List<ExternalPageImport> pages) {
        int fileVersion = NbtUtils.getDataVersion(root, 0);
        int currentVersion = StorageMetadataUtil.currentDataVersion();
        Map<Integer, List<ExternalItemImport>> itemsByPart = new TreeMap<>();
        int baseSlot = 0;
        for (NumberedRow row : numericRows(root)) {
            request.checkCancelled();
            for (int slot = 0; slot < 9; slot++)
                request.budget().addItem();
            reportItems.accept(baseSlot);
            Tag rowTag = root.get(row.key());
            var context = ImportWarningContext.librarian(file, row.number());
            if (!(rowTag instanceof ListTag items) || items.stream().anyMatch(item -> !(item instanceof CompoundTag))
                    || Hotbar.CODEC.parse(NbtOps.INSTANCE, rowTag).result().isEmpty()) {
                CompoundTag rowBackup = new CompoundTag();
                rowBackup.put("row", rowTag.copy());
                String backup = backupExternalItem(request.backupService(), "external_import_failed", rowBackup, context,
                        fileVersion > 0 ? fileVersion : currentVersion, "failed to decode Librarian hotbar row");
                request.warnings().add(context.withStage("decode_row").withError("failed to decode row" + backup));
                baseSlot += 9;
                continue;
            }
            for (Tag rawItem : items) {
                request.checkCancelled();
                var item = (CompoundTag) rawItem;
                int itemVersion = ItemImportService.hotbarItemDataVersion(item, fileVersion, currentVersion);
                ImportedItem imported = this.decodeItem(item, itemVersion, request, context);
                if (imported != null) {
                    request.budget().addNbt(imported.itemTag());
                    int part = baseSlot / StorageConstants.PAGE_SIZE;
                    itemsByPart.computeIfAbsent(part, ignored -> new ArrayList<>())
                            .add(new ExternalItemImport(baseSlot % StorageConstants.PAGE_SIZE, imported.stack(), imported.itemTag(), imported.dataVersion()));
                }
                baseSlot++;
            }
        }
        if (!itemsByPart.isEmpty()) {
            String name = readLibrarianName(root);
            boolean split = itemsByPart.size() > 1;
            for (var part : itemsByPart.entrySet()) {
                request.budget().addPage();
                pages.add(new ExternalPageImport(split ? importedLibrarianPartName(name, part.getKey() + 1) : importedName(name, PageSource.LIBRARIAN.label),
                        part.getValue()));
            }
        }
    }

    enum PageSource {
        NBT_EDITOR("NBT Editor", Pattern.compile("page(\\d+)\\.nbt"), "read_page"), LIBRARIAN("Librarian", Pattern.compile("hotbar\\.(-?\\d+)\\.nbt"),
                "read_hotbar");

        private final String label;
        private final Pattern pattern;
        private final String failureStage;

        PageSource(String label, Pattern pattern, String failureStage) {
            this.label = label;
            this.pattern = pattern;
            this.failureStage = failureStage;
        }
    }

    record ImportRequest(RegistryAccess registryAccess, DataFixer fixer, StorageItemBackupService backupService, List<String> warnings,
            Consumer<ProgressUpdate> progress, ImportBudget budget, BooleanSupplier cancelled) {
        private void checkCancelled() {
            if (this.cancelled.getAsBoolean()) throw new CancellationException();
        }
    }

    private static String importedLibrarianPartName(String rawName, int part) {
        String base = rawName.trim();
        String suffix = "(part " + part + ") - imported from Librarian.";
        return base.isBlank() ? suffix : base + " " + suffix;
    }

    private ImportedItem decodeItem(CompoundTag originalTag, int sourceDataVersion, ImportRequest request, ImportWarningContext context) {
        String originalId = originalTag.getStringOr("id", "");
        int count = originalTag.getInt("count").orElseGet(() -> originalTag.getIntOr("Count", 1));
        if (originalTag.isEmpty() || originalId.equals("minecraft:air") || originalId.equals("air") || count <= 0) return null;
        CompoundTag decodeTag = originalTag.copy();
        if (decodeTag.getByte("dynamic").map(value -> value != 0).orElse(false)) decodeTag.remove("dynamic");
        int current = StorageMetadataUtil.currentDataVersion();
        var migration = ItemStackMigration.migrate(request.fixer(), decodeTag, sourceDataVersion, current);
        if (migration.upgraded() != null) decodeTag = migration.upgraded();
        String backup = "";
        String dfuStatus = switch (migration.status()) {
            case UPGRADED -> "dfu=applied";
            case FAILED -> "dfu=failed";
            case INVALID -> "dfu=attempted";
            default -> request.fixer() == null ? "dfu=unavailable" : "dfu=not_applicable";
        };
        if (migration.failure() != null) {
            String error = errorMessage(migration.failure());
            backup = backupExternalItem(request.backupService(), "external_import_warning", originalTag, context, sourceDataVersion, error);
            request.warnings().add(itemWarningContext(context, originalTag, sourceDataVersion, "dfu_item") + " error=\"" + error + backup + "\"");
        }
        ItemStack stack = migration.effectiveVersion() != current ? ItemStack.EMPTY : ItemImportService.parseItemStack(decodeTag, request.registryAccess());
        if (stack.isEmpty()) {
            if (backup.isBlank()) {
                backup = backupExternalItem(request.backupService(), "external_import_failed", originalTag, context, sourceDataVersion,
                        "kept as unavailable because the item could not be decoded; " + dfuStatus);
            }
            request.warnings().add(itemWarningContext(context, originalTag, sourceDataVersion, "decode_item")
                    + " error=\"kept as unavailable because the item could not be decoded" + "; " + dfuStatus + backup + "\"");
            return new ExternalItemImport(0, ItemStack.EMPTY, originalTag, sourceDataVersion).isPresent()
                    ? new ImportedItem(ItemStack.EMPTY, originalTag.copy(), sourceDataVersion)
                    : null;
        }
        return new ImportedItem(stack.copy(), decodeTag.copy(), migration.effectiveVersion());
    }

    private static String itemWarningContext(ImportWarningContext context, CompoundTag itemTag, int dataVersion, String stage) {
        return context.withStage(stage) + " item=" + itemId(itemTag) + " dv=" + dataVersion;
    }

    private static String backupExternalItem(StorageItemBackupService backupService, String reason, CompoundTag itemTag, ImportWarningContext context,
            int sourceDataVersion, String message) {
        if (backupService == null) {
            return "";
        }
        Path backup = backupService.backup(new StorageItemBackupService.BackupEvent("import", reason, context.source(), context.page(), context.slot(), "", -1,
                "", sourceDataVersion, StorageMetadataUtil.currentDataVersion(), Integer.toHexString(itemTag.hashCode()) + "|dv=" + sourceDataVersion,
                context.file(), context.row(), context.slot(), message), itemTag);
        return backup == null ? "" : "; backup=" + backup.getFileName();
    }

    private static String itemId(CompoundTag itemTag) {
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

    private static List<NumberedRow> numericRows(CompoundTag tag) {
        List<NumberedRow> rows = new ArrayList<>();
        for (String key : tag.keySet()) {
            try {
                rows.add(new NumberedRow(Integer.parseInt(key), key));
            } catch (NumberFormatException ignored) {
            }
        }
        rows.sort(Comparator.comparingInt(NumberedRow::number).thenComparing(NumberedRow::key));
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
        if (rawJson.isBlank()) {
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
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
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
            return new ImportWarningContext("NBT Editor", file.number(), slot, -1, file.fileName(), "");
        }

        private static ImportWarningContext librarian(NumberedPath file, int row) {
            return new ImportWarningContext("Librarian", file.number(), -1, row, file.fileName(), "");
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
            if (!this.stage.isBlank()) {
                builder.append(" stage=\"").append(this.stage).append("\"");
            }
            return builder.toString();
        }

        private static void appendNumber(StringBuilder builder, String name, int value) {
            if (value >= 0) {
                builder.append(" ").append(name).append("=").append(value);
            }
        }
    }

    private record NumberedRow(int number, String key) {}

    private record NumberedPath(int number, Path path) {
        String fileName() {
            return this.path.getFileName().toString();
        }
    }
}
