package me.noramibu.itemeditor.ui.panel.specialdata;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.EntityVariantFields;
import me.noramibu.itemeditor.editor.ItemEditorFieldReset;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.PickerFieldFactory;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.axolotl.Axolotl;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.entity.animal.fish.TropicalFish;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.component.TypedEntityData;

public final class EntityVariantSpecialDataSection {

    static final List<VariantDefinition> VARIANTS = List.of(
            new VariantDefinition("axolotl_variant", DataComponents.AXOLOTL_VARIANT, context -> serializedValues(Axolotl.Variant.values())),
            fromField(EntityVariantFields.CAT_VARIANT), fromField(EntityVariantFields.CAT_SOUND_VARIANT), fromField(EntityVariantFields.CAT_COLLAR),
            fromField(EntityVariantFields.CHICKEN_VARIANT), fromField(EntityVariantFields.CHICKEN_SOUND_VARIANT), fromField(EntityVariantFields.COW_VARIANT),
            fromField(EntityVariantFields.COW_SOUND_VARIANT), fromField(EntityVariantFields.FOX_VARIANT), fromField(EntityVariantFields.FROG_VARIANT),
            fromField(EntityVariantFields.HORSE_VARIANT), fromField(EntityVariantFields.LLAMA_VARIANT), fromField(EntityVariantFields.MOOSHROOM_VARIANT),
            new VariantDefinition("painting_variant", DataComponents.PAINTING_VARIANT, context -> context.registryIds(Registries.PAINTING_VARIANT)),
            fromField(EntityVariantFields.PARROT_VARIANT), fromField(EntityVariantFields.PIG_VARIANT), fromField(EntityVariantFields.PIG_SOUND_VARIANT),
            fromField(EntityVariantFields.RABBIT_VARIANT),
            new VariantDefinition("salmon_size", DataComponents.SALMON_SIZE, context -> serializedValues(Salmon.Variant.values())),
            fromField(EntityVariantFields.SHEEP_COLOR), fromField(EntityVariantFields.SHULKER_COLOR),
            new VariantDefinition("tropical_pattern", DataComponents.TROPICAL_FISH_PATTERN, context -> serializedValues(TropicalFish.Pattern.values())),
            new VariantDefinition("tropical_base_color", DataComponents.TROPICAL_FISH_BASE_COLOR, context -> dyeColorValues()),
            new VariantDefinition("tropical_pattern_color", DataComponents.TROPICAL_FISH_PATTERN_COLOR, context -> dyeColorValues()),
            fromField(EntityVariantFields.VILLAGER_VARIANT), fromField(EntityVariantFields.WOLF_VARIANT), fromField(EntityVariantFields.WOLF_SOUND_VARIANT),
            fromField(EntityVariantFields.WOLF_COLLAR), fromField(EntityVariantFields.ZOMBIE_NAUTILUS_VARIANT));

    private static VariantDefinition fromField(EntityVariantFields.Field<?> field) {
        return new VariantDefinition(field.name(), field.component(), context -> field.entries().apply(context.screen().session().registryAccess()));
    }

    record VariantDefinition(String name, DataComponentType<?> component, Function<SpecialDataPanelContext, List<String>> entries) {
        boolean visible(ItemStack stack, String selectedEntity, String value) {
            String entity = entityForKey("special.entity_variant." + name);
            boolean present = stack.has(component);
            if (name.equals("painting_variant")) {
                return stack.is(Items.PAINTING) || present || !value.isBlank();
            }
            if (name.equals("chicken_variant")) present |= stack.is(Items.EGG);
            if (name.equals("llama_variant") && selectedEntity.equals("minecraft:trader_llama")) {
                selectedEntity = "minecraft:llama";
            }
            return show(selectedEntity, entity, present, value);
        }
    }

    private EntityVariantSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return ItemEditorCapabilities.supportsEntityVariantData(stack);
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        FlowLayout result = UiFactory.column();
        var groups = new LinkedHashSet<String>();
        fields(context, field -> groups.add(field.entityId()));
        for (String entityId : groups) {
            if (embedded(context, entityId)) continue;
            FlowLayout section = UiFactory.section(entityTitle(entityId), Component.empty());
            section.child(buildFields(context, entityId));
            result.child(section);
        }
        return result;
    }

    private record VariantField(String key, String value, Consumer<String> setter, Supplier<List<String>> entries) implements SpecialDataSearch.Field {
        String entityId() {
            return entityForKey(key);
        }
    }

    static String entityForKey(String key) {
        String suffix = key.substring("special.entity_variant.".length());
        if (suffix.startsWith("tropical_")) return "minecraft:tropical_fish";
        if (suffix.startsWith("zombie_nautilus_")) return "minecraft:zombie_nautilus";
        return "minecraft:" + suffix.substring(0, suffix.indexOf('_'));
    }

    private static Component entityTitle(String entityId) {
        return Component.translatable("entity." + entityId.replace(':', '.'));
    }

    private static boolean matches(VariantField field, String entityId) {
        return field.entityId().equals(entityId) || entityId.equals("minecraft:trader_llama") && field.entityId().equals("minecraft:llama");
    }

    private static boolean embedded(SpecialDataPanelContext context, String entityId) {
        String selected = selectedEntityId(context.originalStack(), context.special());
        return SpawnEggSpecialDataSection.supports(context.originalStack())
                && (entityId.equals(selected) || entityId.equals("minecraft:llama") && selected.equals("minecraft:trader_llama"));
    }

    static long fieldCount(SpecialDataPanelContext context, String entityId, boolean configuredOnly) {
        var fields = new ArrayList<VariantField>();
        fields(context, field -> {
            if (matches(field, entityId) && (!configuredOnly || !field.value().isBlank())) fields.add(field);
        });
        return fields.size();
    }

    static FlowLayout buildFields(SpecialDataPanelContext context, String entityId) {
        FlowLayout result = UiFactory.column();
        String scopeEntity = entityId.equals("minecraft:trader_llama") ? "minecraft:llama" : entityId;
        result.id("entity-variants:" + scopeEntity);
        fields(context, field -> {
            if (matches(field, entityId)) result.child(variantPicker(context, field.text(), field.value(), field.setter(), field.entries().get()));
        });
        return result;
    }

    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var result = new ArrayList<EditorSearchDialog.Target>();
        fields(context, field -> result.addAll(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA,
                List.of(entityTitle(field.entityId()).getString()), "entity-variants:" + field.entityId(), () -> {
                    if (embedded(context, field.entityId())) context.special().spawnEggEntity.ui.expandedTagGroups.add("entity");
                }, field)));
        return result;
    }

    private static void fields(SpecialDataPanelContext context, Consumer<VariantField> fields) {
        ItemStack stack = context.originalStack();
        var state = context.screen().session().state();
        String entityId = selectedEntityId(stack, context.special());
        for (VariantDefinition definition : VARIANTS) {
            var binding = ItemEditorFieldReset.variant(definition.name());
            String value = binding.read().apply(state);
            if (definition.visible(stack, entityId, value)) {
                fields.accept(new VariantField("special.entity_variant." + definition.name(), value, selected -> binding.write().accept(state, selected),
                        () -> definition.entries().apply(context)));
            }
        }
    }

    private static FlowLayout variantPicker(SpecialDataPanelContext context, Component label, String value, Consumer<String> setter, List<String> entries) {
        ButtonComponent picker = PickerFieldFactory.clearableIdButton(context, value, entries, setter);
        return CompactFieldLayout.selectorRow(label, picker);
    }

    static boolean show(String selectedEntityId, String entityId, boolean componentPresent, String currentValue) {
        return (!entityId.equals("minecraft:horse") && Objects.equals(selectedEntityId, entityId)) || componentPresent
                || (currentValue != null && !currentValue.isBlank());
    }

    private static String selectedEntityId(ItemStack stack, ItemEditorState.SpecialData special) {
        if (special.spawnEggEntity.entityId != null && !special.spawnEggEntity.entityId.isBlank()) {
            return IdFieldNormalizer.normalize(special.spawnEggEntity.entityId);
        }
        if (stack.getItem() instanceof SpawnEggItem) {
            EntityType<?> type = TypedEntityData.getType(stack);
            if (type == null) {
                return "";
            }
            Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            return id.toString();
        }
        return "";
    }

    private static <T extends Enum<T> & StringRepresentable> List<String> serializedValues(T[] values) {
        return Arrays.stream(values).map(StringRepresentable::getSerializedName).toList();
    }

    private static List<String> dyeColorValues() {
        return Arrays.stream(DyeColor.values()).map(color -> color.name().toLowerCase(Locale.ROOT)).toList();
    }
}
