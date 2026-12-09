package me.noramibu.itemeditor.ui.component;

import static me.noramibu.itemeditor.util.AsyncDispatchUtil.unwrapCompletion;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.StackLayout;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent.FocusSource;
import java.util.function.Consumer;
import me.noramibu.itemeditor.storage.RawEditorOptionsService;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.ui.util.MenuBackgroundSurface;
import me.noramibu.itemeditor.ui.util.UiColors;
import me.noramibu.itemeditor.util.ClipboardUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.SnbtPrinterTagVisitor;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;

public final class RawStoredItemScreen extends BaseOwoScreen<StackLayout> {
    private final Screen owner;
    private final String itemId;
    private final int dataVersion;
    private final CompoundTag original;
    private final String initialText;
    private final String error;
    private final RawTextAreaComponent editor;
    private StackLayout root;
    private FlowLayout shell;
    private FlowLayout modal;
    private RawTextSearchDialog finder;
    private LabelComponent status;
    private ButtonComponent undo;
    private ButtonComponent redo;
    private ButtonComponent save;
    private String query = "";
    private boolean busy;
    private boolean focusPending = true;

    public RawStoredItemScreen(Screen owner, String itemId, int dataVersion, CompoundTag original, String error) {
        super(ItemEditorText.tr("category.raw_editor.title"));
        this.owner = owner;
        this.itemId = itemId;
        this.dataVersion = dataVersion;
        this.original = original.copy();
        this.error = error;
        this.initialText = new SnbtPrinterTagVisitor().visit(this.original);
        var options = RawEditorOptionsService.instance().load();
        this.editor = new RawTextAreaComponent(Sizing.fill(100), Sizing.expand(100), this.initialText).wordWrap(options.wordWrap)
                .fontSizePercent(options.fontSizePercent);
        this.editor.onHistoryChanged(this::refreshButtons);
    }

    @Override
    protected OwoUIAdapter<StackLayout> createAdapter() {
        return OwoUIAdapter.create(this, UIContainers::stack);
    }

    @Override
    protected void build(StackLayout root) {
        this.root = root;
        root.clearChildren();
        root.surface(MenuBackgroundSurface.standard());
        this.shell = UiFactory.column();
        this.shell.sizing(Sizing.fill(100));
        this.shell.padding(Insets.of(6));
        this.shell.child(UiFactory.title(this.title));
        this.shell.child(UiFactory.actionButtonRow(this.action("raw_editor.find.title", () -> this.openFinder(0)),
                this.action("dialog.apply.raw.format", this::format), this.action("common.copy", () -> ClipboardUtil.tryCopy(this.editor.getValue()))));
        this.shell.child(this.editor);
        this.status = UiFactory.message(ItemEditorText.tr("storage.unavailable"), UiColors.DANGER).maxWidth(Math.max(1, this.width - 24));
        this.status.tooltip(UiFactory.tooltipLines(Component.literal(this.error), 320));
        this.shell.child(this.status);
        this.undo = this.action("raw_editor.undo", this.editor::undo);
        this.redo = this.action("raw_editor.redo", this.editor::redo);
        this.save = this.action("common.save", this::requestSave);
        this.shell.child(UiFactory.actionButtonRow(this.undo, this.redo, this.action("common.cancel", this::onClose), this.save));
        root.child(this.shell);
        this.modal = null;
        this.editor.readOnly(this.busy);
        this.refreshButtons();
        this.focusPending = true;
    }

    private ButtonComponent action(String key, Runnable action) {
        return UiFactory.button(ItemEditorText.tr(key), UiFactory.ButtonTextPreset.COMPACT, ignored -> {
            if (!this.busy && this.modal == null) action.run();
        });
    }

    private void refreshButtons() {
        if (this.undo != null) this.undo.active(!this.busy && this.editor.canUndo());
        if (this.redo != null) this.redo.active(!this.busy && this.editor.canRedo());
        if (this.save != null) this.save.active(!this.busy && !this.initialText.equals(this.editor.getValue()));
    }

    private void withParsed(Consumer<CompoundTag> action) {
        if (this.busy || this.modal != null) return;
        try {
            action.accept(TagParser.parseCompoundFully(this.editor.getValue()));
        } catch (CommandSyntaxException | RuntimeException failure) {
            this.setStatus(Component.literal(failure.getMessage()), UiColors.DANGER);
        }
    }

    private void format() {
        this.withParsed(tag -> {
            this.editor.replaceRange(0, this.editor.getValue().length(), new SnbtPrinterTagVisitor().visit(tag));
            this.setStatus(ItemEditorText.tr("raw_editor.status.valid"), UiColors.SUCCESS);
        });
    }

    private void requestSave() {
        this.withParsed(edited -> {
            var choices = UiFactory.centeredCard(DialogUiUtil.dialogWidth(420));
            choices.child(UiFactory.title(ItemEditorText.tr("common.save")));
            for (boolean replace : new boolean[]{false, true}) {
                var choice = DialogUiUtil.fullWidthButton(replace ? "storage.repair_replace" : "storage.repair_copy", () -> this.save(edited, replace));
                if (replace) choice.tooltip(UiFactory.tooltipLines(ItemEditorText.tr("storage.repair_replace_hint"), 320));
                choices.child(choice);
            }
            choices.child(DialogUiUtil.fullWidthButton("common.cancel", () -> this.setModal(null)));
            this.setModal(DialogUiUtil.overlay().child(choices));
        });
    }

    private void save(CompoundTag edited, boolean replace) {
        if (this.busy) return;
        this.busy = true;
        this.setModal(null);
        this.refreshButtons();
        this.setStatus(ItemEditorText.tr("import.saving"), UiColors.MUTED);
        StorageServices.savedItems()
                .enqueueSaveRawRepair(this.itemId, this.dataVersion, this.original, edited, replace,
                        this.minecraft.level == null ? RegistryAccess.EMPTY : this.minecraft.level.registryAccess())
                .whenComplete((location, failure) -> this.minecraft.execute(() -> {
                    this.busy = false;
                    this.editor.readOnly(false);
                    if (this.minecraft.gui.screen() != this) return;
                    if (failure == null) {
                        this.minecraft.setScreenAndShow(this.owner);
                    } else {
                        this.setStatus(ItemEditorText.tr("editor.apply.save_storage_failed", unwrapCompletion(failure).getMessage()), UiColors.DANGER);
                        this.refreshButtons();
                    }
                }));
    }

    private void setStatus(Component text, int color) {
        this.status.text(text);
        this.status.color(Color.ofRgb(color));
    }

    private void openFinder(int tab) {
        if (this.finder == null || this.finder.isClosed())
            this.finder = new RawTextSearchDialog(this.editor, this.shell, this.query, value -> this.query = value);
        else
            this.finder.rebind(this.editor);
        this.finder.openTab(tab);
    }

    private void setModal(FlowLayout modal) {
        if (this.modal != null) this.root.removeChild(this.modal);
        this.modal = modal;
        this.editor.readOnly(this.busy || modal != null);
        if ((this.busy || modal != null) && this.finder != null) this.finder.suspend();
        if (modal == null) this.focusPending = true;
        else this.root.child(modal);
    }

    @Override
    public void tick() {
        super.tick();
        if (this.busy || this.modal != null) return;
        if (this.focusPending && this.editor.focusHandler() != null) {
            this.focusPending = false;
            this.editor.focusHandler().focus(this.editor, FocusSource.KEYBOARD_CYCLE);
            if (this.finder != null && !this.finder.isClosed()) this.finder.rebind(this.editor);
        }
        if (this.finder != null) this.finder.tick();
    }

    @Override
    public boolean keyPressed(KeyEvent key) {
        if (this.busy) return true;
        if (this.modal != null) {
            if (key.key() == InputConstants.KEY_ESCAPE) this.setModal(null);
            else return super.keyPressed(key);
            return true;
        }
        if (this.finder != null && this.finder.isOpen() && this.finder.handle(key)) return true;
        int tab = RawTextSearchDialog.shortcutTab(key);
        if (tab >= 0) {
            this.openFinder(tab);
            return true;
        }
        if (key.hasControlDownWithQuirk() && key.key() == InputConstants.KEY_S) {
            this.requestSave();
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (this.finder != null && this.modal == null && !this.busy) this.finder.mouseClicked(click.x(), click.y());
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return (!this.busy && this.modal == null && this.finder != null && this.finder.mouseScrolled(x, y, vertical))
                || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public void onClose() {
        if (this.busy) return;
        if (this.modal != null) this.setModal(null);
        else if (this.initialText.equals(this.editor.getValue())) this.minecraft.setScreenAndShow(this.owner);
        else
            this.setModal(ConfirmationDialog.create(ItemEditorText.str("dialog.discard.title"), "", ItemEditorText.str("common.discard"),
                    () -> this.minecraft.setScreenAndShow(this.owner), ItemEditorText.str("common.stay"), () -> this.setModal(null)));
    }

    @Override
    public void removed() {
        this.editor.readOnly(true);
        if (this.finder != null) this.finder.suspend();
        super.removed();
    }
}
