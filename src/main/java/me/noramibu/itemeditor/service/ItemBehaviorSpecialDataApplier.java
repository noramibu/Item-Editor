package me.noramibu.itemeditor.service;

import com.mojang.serialization.Codec;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.ValidationMessage;
import me.noramibu.itemeditor.util.IdFieldNormalizer;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RegistryUtil;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.dispenser.DispenseBehavior;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.food.VillagerFood;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwingAnimationType;
import net.minecraft.world.item.component.BrewingFuel;
import net.minecraft.world.item.component.Compostable;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat;
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt;

final class ItemBehaviorSpecialDataApplier extends AbstractPreviewApplierSupport implements SpecialDataApplier {

    static void read(ItemStack stack, ItemEditorState.SpecialData state) {
        CookingFuel cooking = stack.get(DataComponents.COOKING_FUEL);
        if (cooking != null) {
            state.cookingBurnTime = providerText(ResolvableInt.CODEC, cooking.burnTime());
            state.cookingSpeedMultiplier = providerText(ResolvableFloat.CODEC, cooking.speedMultiplier());
        }
        BrewingFuel brewing = stack.get(DataComponents.BREWING_FUEL);
        if (brewing != null) {
            state.brewingUses = providerText(ResolvableInt.CODEC, brewing.uses());
            state.brewingSpeedMultiplier = providerText(ResolvableFloat.CODEC, brewing.speedMultiplier());
        }
        Compostable compostable = stack.get(DataComponents.COMPOSTABLE);
        if (compostable != null) {
            state.compostLayers = providerText(ResolvableInt.CODEC, compostable.layers());
        }
        VillagerFood food = stack.get(DataComponents.VILLAGER_FOOD);
        if (food != null) {
            state.villagerFoodNutrition = Integer.toString(food.nutrition());
        }
        var visibility = stack.get(DataComponents.MOB_VISIBILITY);
        if (visibility != null) {
            state.mobVisibilityEntityTypes = visibility.targetingEntityTypes().unwrapKey().map(key -> "#" + key.location())
                    .orElseGet(() -> String.join(", ", visibility.targetingEntityTypes().stream().map(ItemBehaviorSpecialDataApplier::holderId).toList()));
            state.mobVisibilityFactor = ValidationUtil.trimTrailingZeros(visibility.visibility());
        }
        state.blockTransformerId = holderId(stack.get(DataComponents.BLOCK_TRANSFORMER));
        state.dispenseBehaviorOverride = stack.getComponentsPatch().get(DataComponentMap.EMPTY, DataComponents.DISPENSE_BEHAVIOR);
        state.potteryPatternId = holderId(stack.get(DataComponents.PROVIDES_POTTERY_PATTERN));
        DyeColor color = stack.get(DataComponents.CUSHION_COLOR);
        if (color != null) {
            state.cushionColor = color.name();
        }
        SwingAnimation animation = stack.get(DataComponents.INTERACT_ANIMATION);
        if (animation != null) {
            state.interactAnimationType = animation.type().name();
            state.interactAnimationDuration = Integer.toString(animation.duration());
        }
    }

    @Override
    public void apply(SpecialDataApplyContext context) {
        var state = context.special();
        var before = context.baselineSpecial();
        if (!handleUnchangedOrCleared(context, DataComponents.COOKING_FUEL,
                same(state.cookingBurnTime, before.cookingBurnTime) && same(state.cookingSpeedMultiplier, before.cookingSpeedMultiplier),
                blank(state.cookingBurnTime, state.cookingSpeedMultiplier))) {
            var burnTime = provider(context, state.cookingBurnTime, "0", ResolvableInt.CODEC, false, "special.behavior.cooking_burn_time");
            var speed = provider(context, state.cookingSpeedMultiplier, "1", ResolvableFloat.CODEC, true, "special.behavior.cooking_speed");
            if (burnTime != null && speed != null) {
                context.setValidated(DataComponents.COOKING_FUEL, new CookingFuel(burnTime, speed), ItemEditorText.str("special.behavior.cooking_title"));
            }
        }
        if (!handleUnchangedOrCleared(context, DataComponents.BREWING_FUEL,
                same(state.brewingUses, before.brewingUses) && same(state.brewingSpeedMultiplier, before.brewingSpeedMultiplier),
                blank(state.brewingUses, state.brewingSpeedMultiplier))) {
            var uses = provider(context, state.brewingUses, "0", ResolvableInt.CODEC, false, "special.behavior.brewing_uses");
            var speed = provider(context, state.brewingSpeedMultiplier, "1", ResolvableFloat.CODEC, true, "special.behavior.brewing_speed");
            if (uses != null && speed != null) {
                context.setValidated(DataComponents.BREWING_FUEL, new BrewingFuel(uses, speed), ItemEditorText.str("special.behavior.brewing_title"));
            }
        }
        if (!handleUnchangedOrCleared(context, DataComponents.COMPOSTABLE, same(state.compostLayers, before.compostLayers), state.compostLayers.isBlank())) {
            var layers = provider(context, state.compostLayers, "0", ResolvableInt.CODEC, false, "special.behavior.compost_layers");
            if (layers != null) {
                context.setValidated(DataComponents.COMPOSTABLE, new Compostable(layers), ItemEditorText.str("special.behavior.compost_layers"));
            }
        }
        if (!handleUnchangedOrCleared(context, DataComponents.VILLAGER_FOOD, same(state.villagerFoodNutrition, before.villagerFoodNutrition),
                state.villagerFoodNutrition.isBlank())) {
            Integer nutrition = context.intValue(state.villagerFoodNutrition, 1, "special.behavior.villager_nutrition", 1, Integer.MAX_VALUE);
            if (nutrition != null) {
                context.setValidated(DataComponents.VILLAGER_FOOD, new VillagerFood(nutrition), ItemEditorText.str("special.behavior.villager_nutrition"));
            }
        }
        applyDispenseBehavior(context);
        applyRegistry(context, DataComponents.BLOCK_TRANSFORMER, Registries.BLOCK_TRANSFORMER, state.blockTransformerId, before.blockTransformerId,
                "special.behavior.block_transformer");
        applyRegistry(context, DataComponents.PROVIDES_POTTERY_PATTERN, Registries.DECORATED_POT_PATTERN, state.potteryPatternId, before.potteryPatternId,
                "special.behavior.pottery_pattern");
        if (!handleUnchangedOrCleared(context, DataComponents.CUSHION_COLOR, same(state.cushionColor, before.cushionColor), state.cushionColor.isBlank())) {
            try {
                context.previewStack().set(DataComponents.CUSHION_COLOR, DyeColor.valueOf(state.cushionColor));
            } catch (IllegalArgumentException exception) {
                error(context, "special.behavior.cushion_color", state.cushionColor);
            }
        }
        applyVisibility(context);
        applyInteractionAnimation(context);
    }

    private void applyDispenseBehavior(SpecialDataApplyContext context) {
        var state = context.special();
        if (context.state().removedComponents.contains(DataComponents.DISPENSE_BEHAVIOR)) {
            return;
        }
        if (state.dispenseBehaviorPreset.isBlank()) {
            this.setOrClearComponent(context.previewStack(), DataComponents.DISPENSE_BEHAVIOR, state.dispenseBehaviorOverride,
                    state.dispenseBehaviorOverride == null);
        } else {
            var value = DispenseBehavior.CODEC.parse(context.registryAccess().createSerializationContext(NbtOps.INSTANCE),
                    StringTag.valueOf(state.dispenseBehaviorPreset));
            String label = ItemEditorText.str("special.behavior.dispense_behavior");
            if (context.validate(value, label)) {
                context.setValidated(DataComponents.DISPENSE_BEHAVIOR, value.getOrThrow(), label);
            }
        }
    }

    private void applyVisibility(SpecialDataApplyContext context) {
        var state = context.special();
        var before = context.baselineSpecial();
        if (handleUnchangedOrCleared(context, DataComponents.MOB_VISIBILITY,
                same(state.mobVisibilityEntityTypes, before.mobVisibilityEntityTypes) && same(state.mobVisibilityFactor, before.mobVisibilityFactor),
                blank(state.mobVisibilityEntityTypes, state.mobVisibilityFactor))) {
            return;
        }
        Float visibility = context.floatValue(state.mobVisibilityFactor, 1, "special.behavior.mob_visibility");
        if (visibility == null) {
            return;
        }
        if (!Float.isFinite(visibility) || visibility < 0 || visibility > 10) {
            error(context, "special.behavior.mob_visibility", "0 - 10");
            return;
        }
        CompoundTag tag = new CompoundTag();
        List<String> ids = Arrays.stream(state.mobVisibilityEntityTypes.split("[,\\r\\n]+")).map(IdFieldNormalizer::normalize).filter(value -> !value.isEmpty())
                .toList();
        if (ids.size() == 1) {
            tag.putString("targeting_entity_types", ids.getFirst());
        } else {
            ListTag values = new ListTag();
            ids.forEach(id -> values.add(StringTag.valueOf(id)));
            tag.put("targeting_entity_types", values);
        }
        tag.putFloat("visibility", visibility);
        var result = DataComponents.MOB_VISIBILITY.codec().parse(context.registryAccess().createSerializationContext(NbtOps.INSTANCE), tag);
        if (context.validate(result, ItemEditorText.str("special.behavior.mob_title"))) {
            context.setValidated(DataComponents.MOB_VISIBILITY, result.getOrThrow(), ItemEditorText.str("special.behavior.mob_title"));
        }
    }

    private void applyInteractionAnimation(SpecialDataApplyContext context) {
        var state = context.special();
        var before = context.baselineSpecial();
        if (handleUnchangedOrCleared(context, DataComponents.INTERACT_ANIMATION,
                same(state.interactAnimationType, before.interactAnimationType) && same(state.interactAnimationDuration, before.interactAnimationDuration),
                blank(state.interactAnimationType, state.interactAnimationDuration))) {
            return;
        }
        SwingAnimation original = context.originalStack().getOrDefault(DataComponents.INTERACT_ANIMATION, SwingAnimation.DEFAULT);
        Integer duration = context.intValue(state.interactAnimationDuration, original.duration(), "special.advanced.combat.interact_animation_duration", 0,
                Integer.MAX_VALUE);
        if (duration == null) {
            return;
        }
        try {
            SwingAnimationType type = state.interactAnimationType.isBlank() ? original.type() : SwingAnimationType.valueOf(state.interactAnimationType);
            context.setValidated(DataComponents.INTERACT_ANIMATION, new SwingAnimation(type, duration),
                    ItemEditorText.str("special.advanced.combat.interact_animation_type"));
        } catch (IllegalArgumentException exception) {
            error(context, "special.advanced.combat.interact_animation_type", state.interactAnimationType);
        }
    }

    private <T> void applyRegistry(SpecialDataApplyContext context, DataComponentType<Holder<T>> component, ResourceKey<Registry<T>> registryKey,
            String current, String baseline, String label) {
        if (handleUnchangedOrCleared(context, component, same(current, baseline), current.isBlank())) {
            return;
        }
        Holder<T> holder = RegistryUtil.resolveRequiredHolder(context.registryAccess().lookupOrThrow(registryKey), current, ItemEditorText.str(label),
                context.messages());
        if (holder != null) {
            context.setValidated(component, holder, ItemEditorText.str(label));
        }
    }

    private static <T> T provider(SpecialDataApplyContext context, String raw, String fallback, Codec<T> codec, boolean floating, String label) {
        String value = raw.isBlank() ? fallback : raw.trim();
        Tag tag;
        if (value.matches("(?i)[+-]?(NaN|Infinity)[fd]?")) {
            error(context, label, value);
            return null;
        }
        var id = IdFieldNormalizer.parse(value);
        if (id != null && !isNumericLiteral(value)) {
            tag = StringTag.valueOf(id.toString());
        } else if (floating) {
            Float number = ValidationUtil.parseFloat(value, ItemEditorText.str(label), context.messages());
            if (number == null) {
                return null;
            }
            if (!Float.isFinite(number)) {
                error(context, label, value);
                return null;
            }
            tag = FloatTag.valueOf(number);
        } else {
            Integer number = ValidationUtil.parseInt(value, ItemEditorText.str(label), Integer.MIN_VALUE, Integer.MAX_VALUE, context.messages());
            if (number == null) {
                return null;
            }
            tag = IntTag.valueOf(number);
        }
        var result = codec.parse(NbtOps.INSTANCE, tag);
        return context.validate(result, ItemEditorText.str(label)) ? result.getOrThrow() : null;
    }

    private static boolean isNumericLiteral(String value) {
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static <T> String providerText(Codec<T> codec, T value) {
        Tag encoded = codec.encodeStart(NbtOps.INSTANCE, value).getOrThrow();
        return encoded instanceof StringTag string
                ? string.value()
                : encoded instanceof FloatTag number ? ValidationUtil.trimTrailingZeros(number.value()) : encoded.toString();
    }

    private static String holderId(Holder<?> holder) {
        return holder == null ? "" : holder.unwrapKey().map(key -> key.identifier().toString()).orElse("");
    }

    private static boolean same(String current, String baseline) {
        return Objects.equals(current, baseline);
    }

    private static boolean blank(String... fields) {
        return Arrays.stream(fields).allMatch(String::isBlank);
    }

    private static void error(SpecialDataApplyContext context, String label, String detail) {
        context.messages().add(ValidationMessage.error(ItemEditorText.str("preview.validation.component_failed", ItemEditorText.str(label) + ": " + detail)));
    }
}
