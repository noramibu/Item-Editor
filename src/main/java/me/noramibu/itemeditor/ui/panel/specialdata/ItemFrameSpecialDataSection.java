package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.UIComponent;
import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

public final class ItemFrameSpecialDataSection {
    private static final SpecialDataSearch.Field ITEM_TITLE = () -> "special.entity.item.title";

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var fields = new ArrayList<SpecialDataSearch.Field>();
        fields.addAll(FLAGS);
        fields.addAll(VALUES);
        fields.add(() -> "special.item_frame.invulnerable_time");
        var result = new ArrayList<>(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.item_frame.title", "item-frame", () -> {},
                fields.toArray(SpecialDataSearch.Field[]::new)));
        result.addAll(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.item_frame.title", "item-frame", () -> {}, ITEM_TITLE));
        result.addAll(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.item_frame.title", "item-frame", () -> {},
                SpecialDataPanelContext.CUSTOM_NAME_FIELD));
        result.addAll(context.itemActionSearchTargets(EditorCategory.SPECIAL_DATA,
                List.of(ItemEditorText.str("special.item_frame.title"), ITEM_TITLE.text().getString()), "item-frame", () -> {},
                context.special().itemFrameItem));
        return result;
    }

    private static final List<EntityEditorField<ItemEditorState.SpecialData, Boolean>> FLAGS = List.of(
            new EntityEditorField<>("special.entity.flags", "special.entity.invisible", d -> d.itemFrameInvisible, (d, v) -> d.itemFrameInvisible = v),
            new EntityEditorField<>("special.entity.flags", "special.item_frame.fixed", d -> d.itemFrameFixed, (d, v) -> d.itemFrameFixed = v),
            new EntityEditorField<>("special.entity.flags", "special.entity.no_gravity", d -> d.itemFrameNoGravity, (d, v) -> d.itemFrameNoGravity = v),
            new EntityEditorField<>("special.entity.flags", "special.entity.invulnerable", d -> d.itemFrameInvulnerable, (d, v) -> d.itemFrameInvulnerable = v),
            new EntityEditorField<>("special.entity.flags", "special.entity.name_visible", d -> d.itemFrameCustomNameVisible,
                    (d, v) -> d.itemFrameCustomNameVisible = v));
    private static final List<EntityEditorField<ItemEditorState.SpecialData, String>> VALUES = List.of(
            new EntityEditorField<>("special.entity.values", "special.item_frame.item_rotation", d -> d.itemFrameRotation, (d, v) -> d.itemFrameRotation = v),
            new EntityEditorField<>("special.entity.values", "special.item_frame.item_drop_chance", d -> d.itemFrameDropChance,
                    (d, v) -> d.itemFrameDropChance = v),
            new EntityEditorField<>("special.entity.values", "special.item_frame.facing", d -> d.itemFrameFacing, (d, v) -> d.itemFrameFacing = v));

    private ItemFrameSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return ItemEditorCapabilities.supportsItemFrameData(stack);
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        ItemEditorState.SpecialData special = context.special();
        FlowLayout section = UiFactory.section(ItemEditorText.tr("special.item_frame.title"), Component.empty());
        section.id("item-frame");
        section.child(buildNameCard(context, special));
        section.child(buildItem(context, special));
        section.child(buildFlagsCard(context, special));
        section.child(buildValuesCard(context, special));
        section.child(context.boundTextField("special.item_frame.invulnerable_time", 120));
        return section;
    }

    private static FlowLayout buildItem(SpecialDataPanelContext context, ItemEditorState.SpecialData special) {
        return UiFactory.column().gap(2).child(UiFactory.title(ITEM_TITLE.text()).shadow(false)).child(context.itemRow(() -> special.itemFrameItem,
                stack -> special.itemFrameItem = stack.copy(), () -> special.itemFrameItem = ItemStack.EMPTY, ITEM_TITLE.text()));
    }

    private static FlowLayout buildNameCard(SpecialDataPanelContext context, ItemEditorState.SpecialData special) {
        return context.entityNameEditor(special.itemFrameCustomName, "special.item_frame.name", value -> special.itemFrameCustomName = value);
    }

    private static FlowLayout buildFlagsCard(SpecialDataPanelContext context, ItemEditorState.SpecialData special) {
        FlowLayout card = UiFactory.subCard();
        card.child(UiFactory.title(ItemEditorText.tr("special.entity.flags")).shadow(false));
        card.child(CompactFieldLayout.compactCheckboxRow(
                FLAGS.subList(0, 3).stream().map(field -> EntityEditorField.checkbox(field, special, context)).toArray(UIComponent[]::new)));
        card.child(CompactFieldLayout.compactCheckboxRow(
                FLAGS.subList(3, FLAGS.size()).stream().map(field -> EntityEditorField.checkbox(field, special, context)).toArray(UIComponent[]::new)));
        return card;
    }

    private static FlowLayout buildValuesCard(SpecialDataPanelContext context, ItemEditorState.SpecialData special) {
        FlowLayout card = UiFactory.subCard();
        card.child(UiFactory.title(ItemEditorText.tr("special.entity.values")).shadow(false));
        card.child(new CompactFieldLayout(VALUES.stream().map(field -> EntityEditorField.text(field, special, context)).toList(), 180));
        return card;
    }
}
