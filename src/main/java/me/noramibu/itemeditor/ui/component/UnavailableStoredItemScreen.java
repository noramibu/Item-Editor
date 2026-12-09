package me.noramibu.itemeditor.ui.component;

import static me.noramibu.itemeditor.util.AsyncDispatchUtil.unwrapCompletion;

import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.container.StackLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.storage.model.SavedIndexItemEntry;
import me.noramibu.itemeditor.ui.util.MenuBackgroundSurface;
import me.noramibu.itemeditor.ui.util.UiColors;
import me.noramibu.itemeditor.util.ClipboardUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

public final class UnavailableStoredItemScreen extends BaseOwoScreen<StackLayout> {

    private final Screen owner;
    private final String itemId;
    private final int dataVersion;
    private final String error;
    private final CompoundTag original;

    public UnavailableStoredItemScreen(Screen owner, SavedIndexItemEntry entry, String error, CompoundTag original) {
        super(ItemEditorText.tr("storage.unavailable"));
        this.owner = owner;
        this.itemId = entry.id;
        this.dataVersion = entry.dataVersion;
        this.error = error;
        this.original = original == null ? null : original.copy();
    }

    @Override
    protected OwoUIAdapter<StackLayout> createAdapter() {
        return OwoUIAdapter.create(this, UIContainers::stack);
    }

    @Override
    protected void build(StackLayout root) {
        root.surface(MenuBackgroundSurface.standard());
        var card = UiFactory.centeredCard(420);
        card.child(UiFactory.title(this.title));
        var details = UiFactory.column();
        details.child(
                UiFactory.message(Component.literal(this.error), UiColors.DANGER).maxWidth(DialogUiUtil.dialogTextWidth(DialogUiUtil.dialogWidth(420), 28)));
        card.child(DialogUiUtil.scrollCard(details, Math.clamp(this.height - 200, 60, 240)));
        var status = UiFactory.message(Component.empty(), UiColors.MUTED).maxWidth(DialogUiUtil.dialogTextWidth(DialogUiUtil.dialogWidth(420), 28));
        card.child(status);
        String[] keys = {"storage.retry", "category.raw_editor.title", "storage.copy_raw", "dialog.raw_data.export_nbt", "common.close"};
        Runnable[] actions = {() -> {
            StorageServices.savedItems().retryUnavailableItems();
            this.onClose();
        }, () -> this.minecraft.setScreenAndShow(new RawStoredItemScreen(this.owner, this.itemId, this.dataVersion, this.original, this.error)), () -> {
            status.text(ClipboardUtil.tryCopy(this.original.toString())
                    ? ItemEditorText.tr("dialog.raw_data.copy_success")
                    : ItemEditorText.tr("dialog.raw_data.copy_failed", ItemEditorText.str("raw.unknown_error")));
        }, () -> StorageServices.savedItems().exportRawItemAsync(this.itemId).whenComplete((path, failure) -> this.minecraft.execute(() -> {
            Throwable cause = unwrapCompletion(failure);
            status.text(cause == null
                    ? ItemEditorText.tr("dialog.raw_data.export_success", path)
                    : ItemEditorText.tr("dialog.raw_data.export_failed", cause.getMessage()));
        })), this::onClose};
        for (int i = 0; i < keys.length; i++) {
            var button = DialogUiUtil.fullWidthButton(keys[i], actions[i]);
            button.active(i == 0 || i == keys.length - 1 || this.original != null);
            card.child(button);
        }
        UiFactory.centerInRoot(root, card, 8);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreenAndShow(this.owner);
    }
}
