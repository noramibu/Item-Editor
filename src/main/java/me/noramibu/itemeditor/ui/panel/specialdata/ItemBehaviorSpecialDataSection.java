package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout.Width;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.EditorSectionSummary;
import me.noramibu.itemeditor.ui.component.PickerFieldFactory;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ContextProviderSuggestions;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;

public final class ItemBehaviorSpecialDataSection {

    private enum Control implements ComponentSearchField {
        FUEL_TITLE("fuel_title"), COOKING_TITLE("cooking_title"), COOKING_BURN_TIME("cooking_burn_time"), COOKING_SPEED("cooking_speed"), BREWING_TITLE(
                "brewing_title"), BREWING_USES("brewing_uses"), BREWING_SPEED("brewing_speed"), ITEM_TITLE("item_title"), COMPOST_LAYERS(
                        "compost_layers"), VILLAGER_NUTRITION("villager_nutrition"), BLOCK_TRANSFORMER("block_transformer"), DISPENSE_BEHAVIOR(
                                "dispense_behavior"), POTTERY_PATTERN("pottery_pattern"), CUSHION_COLOR(
                                        "cushion_color"), MOB_TITLE("mob_title"), MOB_TYPES("mob_types"), MOB_VISIBILITY("mob_visibility");

        private final String suffix;

        Control(String suffix) {
            this.suffix = suffix;
        }

        @Override
        public String key() {
            return "special.behavior." + suffix;
        }
    }

    private record FuelFields(Control title, Control amount, Control speed) {}

    private record Field(Control control, Function<SpecialDataPanelContext, FlowLayout> build) {}

    private static final String FUEL_SCOPE = "item-behavior-fuel";
    private static final String ITEM_SCOPE = "item-behavior-item";
    private static final String MOB_SCOPE = "item-behavior-mob";

    private static final List<FuelFields> FUELS = List.of(new FuelFields(Control.COOKING_TITLE, Control.COOKING_BURN_TIME, Control.COOKING_SPEED),
            new FuelFields(Control.BREWING_TITLE, Control.BREWING_USES, Control.BREWING_SPEED));

    private static final List<Field> ITEM_FIELDS = List.of(new Field(Control.COMPOST_LAYERS, context -> providerField(context, Control.COMPOST_LAYERS, false)),
            new Field(Control.VILLAGER_NUTRITION, context -> context.boundTextField(Control.VILLAGER_NUTRITION.key(), Width.NUMERIC.pixels())),
            new Field(Control.BLOCK_TRANSFORMER,
                    context -> context
                            .boundIdField(Control.BLOCK_TRANSFORMER.key(), context.optionalRegistryIds(Registries.BLOCK_TRANSFORMER), Width.ID.pixels())),
            new Field(Control.DISPENSE_BEHAVIOR, ItemBehaviorSpecialDataSection::buildDispenseBehavior),
            new Field(Control.POTTERY_PATTERN,
                    context -> context.boundIdField(Control.POTTERY_PATTERN.key(), context.optionalRegistryIds(Registries.DECORATED_POT_PATTERN),
                            Width.ID.pixels())),
            new Field(Control.CUSHION_COLOR, context -> PickerFieldFactory.enumField(context, Control.CUSHION_COLOR.label(), context.special().cushionColor,
                    DyeColor.values(), value -> context.special().cushionColor = value)));

    private static final List<Field> MOB_FIELDS = List.of(new Field(Control.MOB_TYPES, ItemBehaviorSpecialDataSection::buildMobTypes),
            new Field(Control.MOB_VISIBILITY, context -> context.boundTextField(Control.MOB_VISIBILITY.key(), Width.NUMERIC.pixels())));

    private ItemBehaviorSpecialDataSection() {}

    public static List<EditorSearchDialog.Target> searchFuelTargets(SpecialDataPanelContext context) {
        Runnable expand = () -> context.special().uiFuelCollapsed = false;
        var targets = new ArrayList<EditorSearchDialog.Target>();
        targets.add(Control.FUEL_TITLE.target(context, EditorCategory.COMPONENTS, List.of(), () -> FUEL_SCOPE, expand));
        for (var fuel : FUELS) {
            targets.add(fuel.title().target(context, EditorCategory.COMPONENTS, List.of(), () -> FUEL_SCOPE, expand));
            targets.add(fuel.amount().target(context, EditorCategory.COMPONENTS, List.of(), () -> FUEL_SCOPE, expand));
            targets.add(fuel.speed().target(context, EditorCategory.COMPONENTS, List.of(), () -> FUEL_SCOPE, expand));
        }
        return targets;
    }

    public static List<EditorSearchDialog.Target> searchItemTargets(SpecialDataPanelContext context) {
        return searchTargets(context, Control.ITEM_TITLE, ITEM_SCOPE, ITEM_FIELDS, () -> context.special().uiItemBehaviorCollapsed = false);
    }

    public static List<EditorSearchDialog.Target> searchMobTargets(SpecialDataPanelContext context) {
        return searchTargets(context, Control.MOB_TITLE, MOB_SCOPE, MOB_FIELDS, () -> context.special().uiMobVisibilityCollapsed = false);
    }

    private static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context, Control title, String scope, List<Field> fields,
            Runnable expand) {
        var targets = new ArrayList<EditorSearchDialog.Target>();
        targets.add(title.target(context, EditorCategory.COMPONENTS, List.of(), () -> scope, expand));
        for (Field field : fields) {
            targets.add(field.control().target(context, EditorCategory.COMPONENTS, List.of(), () -> scope, expand));
        }
        return targets;
    }

    static Component fuelSummary(ItemEditorState state) {
        return EditorSectionSummary.boundValues(state,
                FUELS.stream().flatMap(fuel -> Stream.of(fuel.amount(), fuel.speed())).map(Control::key).toArray(String[]::new));
    }

    static Component itemSummary(ItemEditorState state) {
        return EditorSectionSummary.boundValues(state,
                ITEM_FIELDS.stream().map(Field::control).filter(field -> field != Control.DISPENSE_BEHAVIOR).map(Control::key).toArray(String[]::new));
    }

    static Component mobSummary(ItemEditorState state) {
        return EditorSectionSummary.boundValues(state, MOB_FIELDS.stream().map(Field::control).map(Control::key).toArray(String[]::new));
    }

    public static FlowLayout buildFuels(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.FUEL_TITLE.label(), state.uiFuelCollapsed,
                value -> state.uiFuelCollapsed = value, () -> fuelSummary(context.screen().session().state()), () -> {
                    FlowLayout content = UiFactory.column();
                    content.child(UiFactory.muted(ItemEditorText.tr("special.behavior.provider_hint")).horizontalSizing(Sizing.fill(100)));
                    for (var fuel : FUELS) {
                        content.child(UiFactory.subCard().child(UiFactory.title(fuel.title().label()).horizontalSizing(Sizing.fill(100)))
                                .child(providerField(context, fuel.amount(), false)).child(providerField(context, fuel.speed(), true)));
                    }
                    return content;
                });
        section.id(FUEL_SCOPE);
        return section;
    }

    private static FlowLayout providerField(SpecialDataPanelContext context, Control field, boolean floating) {
        var session = context.screen().session();
        return context.boundReloadableIdField(field.key(), () -> ContextProviderSuggestions.request(session.minecraft(), session.registryAccess(), floating),
                Width.ID.pixels());
    }

    public static FlowLayout buildItemBehavior(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.ITEM_TITLE.label(), state.uiItemBehaviorCollapsed,
                value -> state.uiItemBehaviorCollapsed = value, () -> itemSummary(context.screen().session().state()), () -> buildFields(context, ITEM_FIELDS));
        section.id(ITEM_SCOPE);
        return section;
    }

    private static FlowLayout buildDispenseBehavior(SpecialDataPanelContext context) {
        var screen = context.screen();
        var state = screen.session().state();
        var type = DataComponents.DISPENSE_BEHAVIOR;
        var stack = screen.session().previewStack();
        var behavior = stack.get(type);
        Component selection;
        if (behavior == null) {
            selection = ItemEditorText.tr("special.behavior.dispense_removed");
        } else {
            Component value = behavior.unwrapKey().map(key -> Component.literal(key.identifier().toString()))
                    .orElseGet(() -> ItemEditorText.tr("special.behavior.dispense_inline", behavior.value().size()).copy());
            selection = stack.getComponentsPatch().get(DataComponentMap.EMPTY, type) == null
                    ? ItemEditorText.tr("special.behavior.dispense_default", value)
                    : value;
        }
        var field = PickerFieldFactory.searchableField(context, Control.DISPENSE_BEHAVIOR.label(), Component.empty(), selection, Width.ID.pixels(),
                Control.DISPENSE_BEHAVIOR.text(), "", context.optionalRegistryIds(Registries.DISPENSE_BEHAVIOR), id -> id, id -> context.mutateRefresh(() -> {
                    state.special.dispenseBehaviorPreset = id;
                    state.removedComponents.remove(type);
                }));
        var reset = UiFactory.button(ItemEditorText.tr("common.reset"), UiFactory.ButtonTextPreset.COMPACT, button -> context.mutateRefresh(() -> {
            state.special.dispenseBehaviorPreset = "";
            state.special.dispenseBehaviorOverride = null;
            state.removedComponents.remove(type);
        }));
        var remove = UiFactory.button(ItemEditorText.tr("common.remove"), UiFactory.ButtonTextPreset.COMPACT,
                button -> context.mutateRefresh(() -> state.removedComponents.add(type)));
        remove.active(behavior != null);
        var actions = UiFactory.button(ItemEditorText.tr("special.behavior.dispense_edit_actions"), UiFactory.ButtonTextPreset.COMPACT,
                button -> screen.openDispenseActions(behavior == null ? List.of() : behavior.value(), behavior == null, value -> context.mutateRefresh(() -> {
                    state.special.dispenseBehaviorPreset = "";
                    state.special.dispenseBehaviorOverride = Holder.direct(value);
                    state.removedComponents.remove(type);
                })));
        field.child(UiFactory.actionButtonRow(true, actions, reset, remove));
        return field;
    }

    public static FlowLayout buildMobVisibility(SpecialDataPanelContext context) {
        var state = context.special();
        FlowLayout section = AdvancedItemSpecialDataSection.collapsibleCard(context, Control.MOB_TITLE.label(), state.uiMobVisibilityCollapsed,
                value -> state.uiMobVisibilityCollapsed = value, () -> mobSummary(context.screen().session().state()), () -> buildFields(context, MOB_FIELDS));
        section.id(MOB_SCOPE);
        return section;
    }

    private static FlowLayout buildFields(SpecialDataPanelContext context, List<Field> fields) {
        FlowLayout content = UiFactory.column();
        for (Field field : fields) {
            content.child(field.build().apply(context));
        }
        return content;
    }

    private static FlowLayout buildMobTypes(SpecialDataPanelContext context) {
        var state = context.special();
        List<String> entities = new ArrayList<>(context.optionalRegistryIds(Registries.ENTITY_TYPE));
        entities.addAll(context.registryTagIds(Registries.ENTITY_TYPE, "#"));
        return UiFactory.column()
                .child(PickerFieldFactory.searchableTextField(context, Control.MOB_TYPES.label(), state.mobVisibilityEntityTypes,
                        value -> state.mobVisibilityEntityTypes = value, Width.FIXED_PICK.pixels(), Control.MOB_TYPES.text(), entities,
                        value -> context.mutateRefresh(() -> state.mobVisibilityEntityTypes = appendEntity(state.mobVisibilityEntityTypes, value))))
                .child(UiFactory.muted(ItemEditorText.tr("special.behavior.mob_types_hint")).horizontalSizing(Sizing.fill(100)));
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
