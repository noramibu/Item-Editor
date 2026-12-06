package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.FieldActionLayout;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.BlockStateField;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

public final class DebugStickSpecialDataSection {
    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var result = new ArrayList<>(
                SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.debug_stick.title", "debug-stick", () -> {}, Field.values()));
        for (int index = 0; index < context.special().debugStickStates.size(); index++) {
            var draft = context.special().debugStickStates.get(index);
            result.addAll(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA,
                    List.of(ItemEditorText.str("special.debug_stick.title"), ItemEditorText.str("special.debug_stick.entry", index + 1)),
                    SpecialDataSearch.scope("debug-stick-entry", draft), () -> {}, EntryField.values()));
        }
        return result;
    }

    private static final int EMPTY_HINT_WIDTH = 320;
    private static final int SUMMARY_WIDTH = 360;
    private static final int ROW_GAP = 4;

    private DebugStickSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return ItemEditorCapabilities.supportsDebugStickData(stack);
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        ItemEditorState.SpecialData special = context.special();
        FlowLayout card = UiFactory.card();
        card.id("debug-stick");
        card.child(UiFactory.title(ItemEditorText.tr("special.debug_stick.title")));

        ButtonComponent add = UiFactory.positiveButton(Field.ADD.text(), UiFactory.ButtonTextPreset.STANDARD,
                button -> context.mutateRefresh(() -> special.debugStickStates.add(new ItemEditorState.DebugStickStateDraft())));
        ButtonComponent clear = UiFactory.negativeButton(Field.CLEAR_ALL.text(), UiFactory.ButtonTextPreset.STANDARD,
                button -> context.mutateRefresh(special.debugStickStates::clear));
        card.child(UiFactory.actionButtonRow(add, clear));

        if (special.debugStickStates.isEmpty()) {
            card.child(UiFactory.muted(ItemEditorText.tr("special.debug_stick.empty"), EMPTY_HINT_WIDTH));
            return card;
        }

        List<String> blockIds = blockIdsWithProperties(context);
        for (int index = 0; index < special.debugStickStates.size(); index++) {
            card.child(buildEntry(context, special, index, blockIds));
        }
        return card;
    }

    private static FlowLayout buildEntry(SpecialDataPanelContext context, ItemEditorState.SpecialData special, int index, List<String> blockIds) {
        ItemEditorState.DebugStickStateDraft draft = special.debugStickStates.get(index);
        FlowLayout entry = UiFactory.subCard();
        entry.id(SpecialDataSearch.scope("debug-stick-entry", draft));
        entry.child(UiFactory.title(ItemEditorText.str("special.debug_stick.entry", index + 1)).shadow(false));
        entry.child(UiFactory.muted(summary(draft), SUMMARY_WIDTH));

        entry.child(OrderedListControls.actionRow(context, special.debugStickStates, index, ItemEditorState.DebugStickStateDraft::copy));

        boolean stacked = usesStackedRows(context);
        FlowLayout row = stacked ? UiFactory.column() : UiFactory.row();
        row.gap(ROW_GAP);
        Sizing fieldWidth = stacked ? Sizing.fill(100) : Sizing.expand(50);
        row.child(blockField(context, draft, blockIds).horizontalSizing(fieldWidth));
        row.child(propertyField(context, draft).horizontalSizing(fieldWidth));
        entry.child(row);
        return entry;
    }

    private static UIComponent blockField(SpecialDataPanelContext context, ItemEditorState.DebugStickStateDraft draft, List<String> blockIds) {
        Consumer<String> setBlock = id -> {
            draft.blockId = id;
            Block block = resolveBlock(context, id);
            if (block == null || draft.propertyName == null || block.getStateDefinition().getProperty(draft.propertyName) == null) {
                draft.propertyName = "";
            }
        };
        var input = UiFactory.textBox(draft.blockId, text -> context.mutate(() -> setBlock.accept(IdFieldNormalizer.normalize(text))));
        ButtonComponent button = UiFactory.button(ItemEditorText.tr("common.pick"), UiFactory.ButtonTextPreset.STANDARD, anchor -> context
                .openSearchablePicker(EntryField.BLOCK.text().getString(), "", blockIds, id -> id, id -> context.mutateRefresh(() -> setBlock.accept(id))));
        int width = buttonWidth(context);
        button.horizontalSizing(Sizing.fixed(width));
        FlowLayout row = new FieldActionLayout(input, button, 100, width);
        return UiFactory.field(EntryField.BLOCK.text(), Component.empty(), row);
    }

    private static UIComponent propertyField(SpecialDataPanelContext context, ItemEditorState.DebugStickStateDraft draft) {
        var input = UiFactory.textBox(draft.propertyName, context.bindText(value -> draft.propertyName = value == null ? "" : value.trim()));
        ButtonComponent button = UiFactory.button(ItemEditorText.tr("common.pick"), UiFactory.ButtonTextPreset.STANDARD,
                anchor -> context.openClearableDropdown(anchor, ItemEditorText.tr("common.none"), () -> context.mutateRefresh(() -> draft.propertyName = ""),
                        BlockStateField.namesForBlock(resolveBlock(context, draft.blockId)), value -> value,
                        value -> context.mutateRefresh(() -> draft.propertyName = value)));
        button.active(draft.blockId != null && !draft.blockId.isBlank());
        int width = buttonWidth(context);
        button.horizontalSizing(Sizing.fixed(width));
        FlowLayout row = new FieldActionLayout(input, button, 100, width);
        return UiFactory.field(EntryField.PROPERTY.text(), Component.empty(), row);
    }

    private static String summary(ItemEditorState.DebugStickStateDraft draft) {
        if (draft.blockId == null || draft.blockId.isBlank()) {
            return ItemEditorText.str("special.debug_stick.summary_empty");
        }
        if (draft.propertyName == null || draft.propertyName.isBlank()) {
            return ItemEditorText.str("special.debug_stick.summary_block_only", draft.blockId);
        }
        return ItemEditorText.str("special.debug_stick.summary", draft.blockId, draft.propertyName);
    }

    private static List<String> blockIdsWithProperties(SpecialDataPanelContext context) {
        Registry<Block> registry = context.screen().session().registryAccess().lookupOrThrow(Registries.BLOCK);
        return registry.entrySet().stream().filter(entry -> !entry.getValue().getStateDefinition().getProperties().isEmpty())
                .map(entry -> entry.getKey().identifier().toString()).sorted().toList();
    }

    private static Block resolveBlock(SpecialDataPanelContext context, String blockId) {
        if (blockId == null || blockId.isBlank()) return null;
        Registry<Block> registry = context.screen().session().registryAccess().lookupOrThrow(Registries.BLOCK);
        Holder<Block> block = RegistryUtil.resolveHolder(registry, blockId);
        return block == null ? null : block.value();
    }

    private static int buttonWidth(SpecialDataPanelContext context) {
        return Math.clamp(context.panelWidthHint() / 8, 48, 72);
    }

    private static boolean usesStackedRows(SpecialDataPanelContext context) {
        return context.isCompactPanel(620);
    }

    private enum Field implements SpecialDataSearch.Field {
        ADD("special.debug_stick.add"), CLEAR_ALL("common.clear_all");

        private final String key;

        Field(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private enum EntryField implements SpecialDataSearch.Field {
        BLOCK("special.debug_stick.block"), PROPERTY("special.debug_stick.property");

        private final String key;

        EntryField(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }
}
