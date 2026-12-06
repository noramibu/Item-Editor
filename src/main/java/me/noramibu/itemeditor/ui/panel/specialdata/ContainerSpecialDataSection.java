package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import java.util.List;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.ui.screen.ContainerEditorScreen;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public final class ContainerSpecialDataSection {

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        return SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.container.title", "container", () -> {}, Field.values());
    }

    private static final int TEXT_WIDTH_RESERVE = 28;

    private ContainerSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return ItemEditorCapabilities.supportsContainerData(stack);
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        ItemEditorState.SpecialData special = context.special();
        FlowLayout section = UiFactory.section(ItemEditorText.tr("special.container.title"), Component.empty());
        section.id("container");

        int editableSlots = ContainerEntryDraftUtil.containerSlotCount(context.originalStack());
        int textWidth = Math.max(1, context.panelWidthHint() - UiFactory.scaledPixels(TEXT_WIDTH_RESERVE));
        section.child(UiFactory.muted(summary(special, editableSlots), textWidth));
        section.child(UiFactory.actionButtonRow(openButton(context)));
        section.child(UiFactory.actionButtonRow(resetButton(context), clearButton(context)));
        section.child(UiFactory.muted(ItemEditorText.tr("special.container.editor_hint"), textWidth));
        section.child(UiFactory.muted(ItemEditorText.tr("special.container.metadata_hint"), textWidth));
        return section;
    }

    private static Component summary(ItemEditorState.SpecialData special, int editableSlots) {
        int shownItems = 0;
        int preservedItems = 0;
        for (ItemEditorState.ContainerEntryDraft draft : special.containerEntries) {
            Integer slot = ContainerEntryDraftUtil.parseSlot(draft.slot);
            if (slot != null && slot >= 0 && slot < editableSlots) {
                shownItems++;
            } else {
                preservedItems++;
            }
        }
        return ItemEditorText.tr("special.container.summary", shownItems, preservedItems);
    }

    private static ButtonComponent openButton(SpecialDataPanelContext context) {
        return UiFactory.button(Field.OPEN_EDITOR.text(), UiFactory.ButtonTextPreset.COMPACT, ignored -> context.screen().session().minecraft()
                .setScreenAndShow(new ContainerEditorScreen(context.screen(), context.special(), context.originalStack())));
    }

    private static ButtonComponent resetButton(SpecialDataPanelContext context) {
        return UiFactory.button(Field.RESET.text(), UiFactory.ButtonTextPreset.COMPACT,
                ignored -> context.mutateRefresh(() -> context.special().loadContainerContents(context.originalStack().get(DataComponents.CONTAINER))));
    }

    private static ButtonComponent clearButton(SpecialDataPanelContext context) {
        return UiFactory.button(Field.CLEAR_ALL.text().copy().withColor(0xFF8A8A), UiFactory.ButtonTextPreset.COMPACT,
                ignored -> context.mutateRefresh(() -> context.special().containerEntries.clear()));
    }

    private enum Field implements SpecialDataSearch.Field {
        OPEN_EDITOR("special.container.open_editor"), RESET("common.reset"), CLEAR_ALL("common.clear_all");

        private final String key;

        Field(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }
}
