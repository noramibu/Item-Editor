package me.noramibu.itemeditor.ui.screen;

import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.CheckboxComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.StackLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import me.noramibu.itemeditor.service.ExternalStorageImportService;
import me.noramibu.itemeditor.storage.SavedItemStorageService;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.storage.StorageSortMode;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.ui.util.MenuBackgroundSurface;
import me.noramibu.itemeditor.ui.util.UiColors;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

public final class OtherModsImportScreen extends BaseOwoScreen<StackLayout> {

    private static final int CARD_WIDTH = 330;

    private final Minecraft minecraft;
    private final int returnPage;
    private final String returnQuery;
    private final StorageSortMode returnSortMode;
    private final StorageScreenMode returnMode;
    private final Screen returnScreen;
    private final SavedItemStorageService storage = StorageServices.savedItems();
    private final ExternalStorageImportService importService = new ExternalStorageImportService();
    private boolean importNbtEditor = true;
    private boolean importLibrarian = true;
    private boolean importRunning;
    private volatile CompletableFuture<ExternalStorageImportService.ImportReadResult> activeRead;
    private LabelComponent nbtEditorLabel;
    private LabelComponent librarianLabel;
    private LabelComponent statusLabel;

    public OtherModsImportScreen(Minecraft minecraft, Screen returnScreen) {
        this(minecraft, StorageScreen.lastRuntimePage(), StorageScreen.lastRuntimeQuery(), StorageScreen.lastRuntimeSortMode(), StorageScreen.rememberedMode(),
                returnScreen);
    }

    public OtherModsImportScreen(Minecraft minecraft, int returnPage, String returnQuery, StorageSortMode returnSortMode, StorageScreenMode returnMode,
            Screen returnScreen) {
        super(ItemEditorText.tr("storage.import_other_mods"));
        this.minecraft = minecraft;
        this.returnPage = Math.max(1, returnPage);
        this.returnQuery = returnQuery == null ? "" : returnQuery;
        this.returnSortMode = returnSortMode == null ? StorageSortMode.REGULAR : returnSortMode;
        this.returnMode = returnMode == null ? StorageScreenMode.COPY_IMPORT : returnMode;
        this.returnScreen = returnScreen;
    }

    @Override
    protected @NotNull OwoUIAdapter<StackLayout> createAdapter() {
        return OwoUIAdapter.create(this, UIContainers::stack);
    }

    @Override
    protected void build(StackLayout root) {
        root.clearChildren();
        root.surface(MenuBackgroundSurface.standard());

        FlowLayout card = UiFactory.centeredCard(CARD_WIDTH);
        card.child(UiFactory.title(ItemEditorText.tr("storage.import_other_mods")));
        card.child(UiFactory.muted(ItemEditorText.tr("storage.import_other_mods.help"), UiFactory.scaledPixels(280)));

        CheckboxComponent nbtEditor = UiFactory.checkbox(ItemEditorText.tr("storage.import_other_mods.nbt_editor"), this.importNbtEditor,
                checked -> this.importNbtEditor = checked);
        card.child(nbtEditor);
        this.nbtEditorLabel = UiFactory.muted(Component.literal(" "), UiFactory.scaledPixels(280));
        card.child(this.nbtEditorLabel);

        CheckboxComponent librarian = UiFactory.checkbox(ItemEditorText.tr("storage.import_other_mods.librarian"), this.importLibrarian,
                checked -> this.importLibrarian = checked);
        card.child(librarian);
        this.librarianLabel = UiFactory.muted(Component.literal(" "), UiFactory.scaledPixels(280));
        card.child(this.librarianLabel);

        card.child(UiFactory.actionButtonRow(
                UiFactory.positiveButton(ItemEditorText.tr("storage.import_other_mods.import_selected"), UiFactory.ButtonTextPreset.STANDARD,
                        button -> this.importSelected()),
                UiFactory.button(ItemEditorText.tr("common.cancel"), UiFactory.ButtonTextPreset.STANDARD, button -> this.openPages())));

        this.statusLabel = UiFactory.statusMessage(UiFactory.scaledPixels(280));
        card.child(this.statusLabel);

        UiFactory.centerInRoot(root, card, 8);
        this.refreshScan();
    }

    private void refreshScan() {
        this.setStatus(ItemEditorText.tr("storage.import_other_mods.scanning"), UiColors.MUTED);
        this.importService.scan(this.minecraft).whenComplete((result, throwable) -> this.minecraft.execute(() -> {
            if (throwable != null || result == null) {
                this.setStatus(ItemEditorText.tr("storage.import_other_mods.scan_failed"), UiColors.DANGER);
                return;
            }
            this.nbtEditorLabel.text(ItemEditorText.tr("storage.import_other_mods.source_count", result.nbtEditorPages()));
            this.librarianLabel.text(ItemEditorText.tr("storage.import_other_mods.source_count", result.librarianPages()));
            this.setStatus(Component.literal(" "), UiColors.MUTED);
        }));
    }

    private void importSelected() {
        if (this.importRunning) return;
        if (!this.importNbtEditor && !this.importLibrarian) {
            this.setStatus(ItemEditorText.tr("storage.import_other_mods.none_selected"), UiColors.DANGER);
            return;
        }
        this.importRunning = true;
        this.setStatus(ItemEditorText.tr("storage.import_other_mods.importing"), UiColors.MUTED);
        var access = this.registryAccess();
        var read = this.importService.readImports(this.minecraft, access, this.importNbtEditor, this.importLibrarian, this::showReadProgress);
        this.activeRead = read;
        read.thenCompose(result -> {
            if (this.activeRead != read) return CompletableFuture.failedFuture(new CancellationException());
            return this.storage.enqueueImportPages(result.pages(), access, this::showSaveProgress).thenApply(saved -> new ImportUiResult(result, saved));
        }).whenComplete((result, throwable) -> this.minecraft.execute(() -> {
            if (this.activeRead != read) return;
            this.activeRead = null;
            this.handleImportResult(result, throwable);
        }));
    }

    private void handleImportResult(ImportUiResult result, Throwable throwable) {
        this.importRunning = false;
        if (throwable != null || result == null) {
            this.setStatus(
                    ItemEditorText.tr("storage.import_other_mods.failed", throwable == null ? ItemEditorText.str("raw.unknown_error") : throwable.getMessage()),
                    UiColors.DANGER);
            return;
        }
        this.setStatus(ItemEditorText.tr("storage.import_other_mods.imported", result.saved().pages(), result.saved().items(), result.read().warnings().size()),
                result.saved().pages() > 0 ? UiColors.SUCCESS : UiColors.DANGER);
    }

    private void showReadProgress(ExternalStorageImportService.ProgressUpdate progress) {
        if (progress == null) {
            return;
        }
        this.minecraft.execute(() -> {
            if (!this.importRunning) {
                return;
            }
            String message = switch (progress.phase()) {
                case "read_items" -> "Reading " + progress.source() + " page " + progress.current() + "/" + Math.max(1, progress.total()) + " ("
                        + progress.items() + " slots checked)";
                case "read_done" -> "Decoded " + progress.current() + " page(s), saving...";
                default -> "Reading " + progress.source() + " page " + progress.current() + "/" + Math.max(1, progress.total());
            };
            this.setStatus(Component.literal(message), UiColors.MUTED);
        });
    }

    private void showSaveProgress(SavedItemStorageService.StorageImportProgress progress) {
        if (progress == null) {
            return;
        }
        this.minecraft.execute(() -> {
            if (!this.importRunning) {
                return;
            }
            String message = switch (progress.phase()) {
                case "save_items" ->
                    "Saving imported page " + progress.current() + "/" + Math.max(1, progress.total()) + " (" + progress.items() + " items saved)";
                case "finalize" -> "Finalizing storage index...";
                default -> "Saving imported page " + progress.current() + "/" + Math.max(1, progress.total());
            };
            this.setStatus(Component.literal(message), UiColors.MUTED);
        });
    }

    private void setStatus(Component message, int color) {
        UiFactory.updateStatusMessage(this.statusLabel, message, color);
    }

    private RegistryAccess registryAccess() {
        return this.minecraft.level == null ? RegistryAccess.EMPTY : this.minecraft.level.registryAccess();
    }

    private void openPages() {
        this.minecraft.setScreenAndShow(
                new StoragePagesScreen(this.minecraft, this.returnPage, this.returnQuery, this.returnSortMode, this.returnMode, this.returnScreen));
    }

    @Override
    public void removed() {
        var read = this.activeRead;
        this.activeRead = null;
        this.importRunning = false;
        if (read != null) read.cancel(false);
        super.removed();
    }

    @Override
    public void onClose() {
        this.openPages();
    }

    private record ImportUiResult(ExternalStorageImportService.ImportReadResult read, SavedItemStorageService.StorageImportResult saved) {}
}
