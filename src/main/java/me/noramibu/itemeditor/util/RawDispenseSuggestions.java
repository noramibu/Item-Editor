package me.noramibu.itemeditor.util;

import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.dispenser.DispenseBehavior;
import net.minecraft.core.dispenser.ShootProjectileDispenseBehavior;
import net.minecraft.core.dispenser.TransformBlockDispenseBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

final class RawDispenseSuggestions {
    private static final String COMPONENT = "minecraft:dispense_behavior";
    private static final String INLINE_LIST = "[{type: \"minecraft:drop_item\"}]";

    private RawDispenseSuggestions() {}

    static RawSuggestionSources.Value value(RawAutocompleteIndex.Context context, String currentKey, boolean insideQuote, Map<String, String> sameObjectValues,
            RegistryAccess registryAccess) {
        if (isPreset(context, currentKey)) {
            return registryValue(RawAutocompleteHints.dispenseRegistryIds(COMPONENT, registryAccess));
        }
        if (!isAction(context)) {
            return null;
        }
        if ("type".equals(currentKey)) {
            return registryValue(RawAutocompleteHints.dispenseRegistryIds(currentKey, registryAccess));
        }
        if ("transformer".equals(currentKey)) {
            var action = actionCodec(context, sameObjectValues);
            return registryValue(action == null || action == TransformBlockDispenseBehavior.MAP_CODEC
                    ? RawAutocompleteHints.dispenseRegistryIds(currentKey, registryAccess)
                    : List.of());
        }
        if (!insideQuote && ("power".equals(currentKey) || "uncertainty".equals(currentKey))) {
            String example = actionFieldValue(context, sameObjectValues, currentKey);
            if (!example.isEmpty()) {
                return new RawSuggestionSources.Value(RawSlotType.VALUE_FLOAT, EnumSet.of(RawValueMode.NUMBER), List.of(), List.of(),
                        List.of("0", example, "128"));
            }
        }
        return null;
    }

    static String inlineListSnippet(RawAutocompleteIndex.Context context, String currentKey) {
        return isPreset(context, currentKey) ? INLINE_LIST : "";
    }

    static List<String> actionKeys(RawAutocompleteIndex.Context context, Map<String, String> sameObjectValues) {
        MapCodec<? extends DispenseBehavior> codec = actionCodec(context, sameObjectValues);
        if (codec == null) {
            return List.of();
        }
        try {
            return Stream.concat(Stream.of("type"),
                    codec.keys(JsonOps.INSTANCE).filter(key -> key.isJsonPrimitive() && key.getAsJsonPrimitive().isString()).map(key -> key.getAsString()))
                    .distinct().toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    static String actionFieldValue(RawAutocompleteIndex.Context context, Map<String, String> sameObjectValues, String field) {
        if (actionCodec(context, sameObjectValues) != ShootProjectileDispenseBehavior.MAP_CODEC) {
            return "";
        }
        ShootProjectileDispenseBehavior projectile = ShootProjectileDispenseBehavior.DEFAULT;
        return switch (field) {
            case "offset" -> "[" + projectile.offset().x() + ", " + projectile.offset().y() + ", " + projectile.offset().z() + "]";
            case "scale" -> String.valueOf(projectile.scale());
            case "power" -> projectile.power() + "f";
            case "uncertainty" -> projectile.uncertainty() + "f";
            case "sound" -> "{sound: \"" + SoundEvents.DISPENSER_LAUNCH.getRegisteredName() + "\", volume: 1.0, pitch: 1.2}";
            default -> "";
        };
    }

    private static RawSuggestionSources.Value registryValue(List<String> ids) {
        return new RawSuggestionSources.Value(RawSlotType.VALUE_STRING, EnumSet.of(RawValueMode.STRING), List.of(), ids, List.of());
    }

    private static MapCodec<? extends DispenseBehavior> actionCodec(RawAutocompleteIndex.Context context, Map<String, String> sameObjectValues) {
        if (!isAction(context)) {
            return null;
        }
        String selector = sameObjectValues.getOrDefault("type", "").trim();
        if (selector.length() >= 2 && (selector.charAt(0) == '"' || selector.charAt(0) == '\'')
                && selector.charAt(0) == selector.charAt(selector.length() - 1)) {
            selector = selector.substring(1, selector.length() - 1);
        }
        Identifier id = selector.isEmpty() ? null : Identifier.tryParse(selector);
        return id == null ? null : BuiltInRegistries.DISPENSE_BEHAVIOR_TYPE.get(id).map(entry -> entry.value()).orElse(null);
    }

    private static boolean isPreset(RawAutocompleteIndex.Context context, String currentKey) {
        return context.inComponentsObject() && isDispenseComponent(currentKey) && !isCustomData(context.containerPath());
    }

    private static boolean isAction(RawAutocompleteIndex.Context context) {
        String path = context.containerPath();
        String owner = context.containerKey();
        String suffix = "components/" + owner;
        return context.inObject() && isDispenseComponent(owner) && !isCustomData(path) && (path.equals(suffix) || path.endsWith("/" + suffix));
    }

    private static boolean isDispenseComponent(String key) {
        return COMPONENT.equals(key) || "dispense_behavior".equals(key);
    }

    private static boolean isCustomData(String path) {
        String qualified = "/" + path + "/";
        return qualified.contains("/minecraft:custom_data/") || qualified.contains("/custom_data/");
    }
}
