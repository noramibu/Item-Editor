package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout.Width;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.PickerFieldFactory;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ContextProviderSuggestions;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.DyeColor;

public final class ItemBehaviorSpecialDataSection {

    private enum Control implements ComponentSearchField {
        FUEL_TITLE("fuel_title", "fuel"), COOKING_TITLE("cooking_title", "fuel"), COOKING_BURN_TIME("cooking_burn_time", "fuel"), COOKING_SPEED("cooking_speed",
                "fuel"), BREWING_TITLE("brewing_title", "fuel"), BREWING_USES("brewing_uses", "fuel"), BREWING_SPEED("brewing_speed", "fuel"), ITEM_TITLE(
                        "item_title", "item"), COMPOST_LAYERS("compost_layers", "item"), VILLAGER_NUTRITION("villager_nutrition", "item"), BLOCK_TRANSFORMER(
                                "block_transformer", "item"), POTTERY_PATTERN("pottery_pattern", "item"), CUSHION_COLOR("cushion_color",
                                        "item"), MOB_TITLE("mob_title", "mob"), MOB_TYPES("mob_types", "mob"), MOB_VISIBILITY("mob_visibility", "mob");

        private final String suffix;
        private final String group;

        Control(String suffix, String group) {
            this.suffix = suffix;
            this.group = group;
        }

        @Override
        public String key() {
            return "special.behavior." + suffix;
        }
    }

    private ItemBehaviorSpecialDataSection() {}

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var targets = new ArrayList<EditorSearchDialog.Target>();
        for (Control field : Control.values()) {
            targets.add(field.target(context, EditorCategory.COMPONENTS, List.of(), () -> "item-behavior-" + field.group, () -> {
                switch (field.group) {
                    case "fuel" -> context.special().uiFuelCollapsed = false;
                    case "item" -> context.special().uiItemBehaviorCollapsed = false;
                    case "mob" -> context.special().uiMobVisibilityCollapsed = false;
                    default -> throw new IllegalStateException(field.group);
                }
            }));
        }
        return List.copyOf(targets);
    }

    public static FlowLayout buildFuels(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.FUEL_TITLE.label(), state.uiFuelCollapsed,
                value -> state.uiFuelCollapsed = value, () -> {
                    FlowLayout content = UiFactory.column();
                    content.child(UiFactory.muted(ItemEditorText.tr("special.behavior.provider_hint")).horizontalSizing(Sizing.fill(100)));
                    content.child(UiFactory.subCard().child(UiFactory.title(Control.COOKING_TITLE.label()).horizontalSizing(Sizing.fill(100)))
                            .child(context.boundIdField(Control.COOKING_BURN_TIME.key(),
                                    ContextProviderSuggestions.ids(context.screen().session().registryAccess(), false), Width.ID.pixels()))
                            .child(context.boundIdField(Control.COOKING_SPEED.key(),
                                    ContextProviderSuggestions.ids(context.screen().session().registryAccess(), true), Width.ID.pixels())));
                    content.child(UiFactory.subCard().child(UiFactory.title(Control.BREWING_TITLE.label()).horizontalSizing(Sizing.fill(100)))
                            .child(context.boundIdField(Control.BREWING_USES.key(),
                                    ContextProviderSuggestions.ids(context.screen().session().registryAccess(), false), Width.ID.pixels()))
                            .child(context.boundIdField(Control.BREWING_SPEED.key(),
                                    ContextProviderSuggestions.ids(context.screen().session().registryAccess(), true), Width.ID.pixels())));
                    return content;
                });
        section.id("item-behavior-fuel");
        return section;
    }

    public static FlowLayout buildItemBehavior(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.ITEM_TITLE.label(), state.uiItemBehaviorCollapsed,
                value -> state.uiItemBehaviorCollapsed = value, () -> {
                    FlowLayout content = UiFactory.column();
                    content.child(context.boundIdField(Control.COMPOST_LAYERS.key(),
                            ContextProviderSuggestions.ids(context.screen().session().registryAccess(), false), Width.ID.pixels()));
                    content.child(context.boundTextField(Control.VILLAGER_NUTRITION.key(), Width.NUMERIC.pixels()));
                    content.child(context.boundIdField(Control.BLOCK_TRANSFORMER.key(), context.optionalRegistryIds(Registries.BLOCK_TRANSFORMER),
                            Width.ID.pixels()));
                    content.child(context.boundIdField(Control.POTTERY_PATTERN.key(), context.optionalRegistryIds(Registries.DECORATED_POT_PATTERN),
                            Width.ID.pixels()));
                    content.child(PickerFieldFactory.enumField(context, Control.CUSHION_COLOR.label(), state.cushionColor, DyeColor.values(),
                            value -> state.cushionColor = value));
                    return content;
                });
        section.id("item-behavior-item");
        return section;
    }

    public static FlowLayout buildMobVisibility(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.MOB_TITLE.label(), state.uiMobVisibilityCollapsed,
                value -> state.uiMobVisibilityCollapsed = value, () -> {
                    FlowLayout content = UiFactory.column();
                    List<String> entities = new ArrayList<>(context.optionalRegistryIds(Registries.ENTITY_TYPE));
                    entities.addAll(context.registryTagIds(Registries.ENTITY_TYPE, "#"));
                    content.child(PickerFieldFactory.searchableTextField(context, Control.MOB_TYPES.label(), state.mobVisibilityEntityTypes,
                            value -> state.mobVisibilityEntityTypes = value, Width.FIXED_PICK.pixels(), Control.MOB_TYPES.text(), "", entities, value -> value,
                            value -> context.mutateRefresh(() -> state.mobVisibilityEntityTypes = appendEntity(state.mobVisibilityEntityTypes, value))));
                    content.child(UiFactory.muted(ItemEditorText.tr("special.behavior.mob_types_hint")).horizontalSizing(Sizing.fill(100)));
                    content.child(context.boundTextField(Control.MOB_VISIBILITY.key(), Width.NUMERIC.pixels()));
                    return content;
                });
        section.id("item-behavior-mob");
        return section;
    }

    private static String appendEntity(String current, String selected) {
        if (selected.startsWith("#") || current.trim().startsWith("#")) {
            return selected;
        }
        List<String> values = new ArrayList<>(Arrays.stream(current.split("[,\\r\\n]+")).map(String::trim).filter(value -> !value.isEmpty()).toList());
        if (!values.contains(selected)) {
            values.add(selected);
        }
        return String.join(", ", values);
    }
}
