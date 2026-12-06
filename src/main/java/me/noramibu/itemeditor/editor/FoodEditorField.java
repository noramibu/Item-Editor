package me.noramibu.itemeditor.editor;

import java.util.Arrays;
import java.util.List;
import me.noramibu.itemeditor.editor.ItemEditorFieldReset.Binding;

public enum FoodEditorField {
    NUTRITION("special.advanced.food.nutrition",
            new Binding<>(state -> state.special.foodNutrition, (state, value) -> state.special.foodNutrition = value)), SATURATION(
                    "special.advanced.food.saturation",
                    new Binding<>(state -> state.special.foodSaturation, (state, value) -> state.special.foodSaturation = value)), CONSUME_SECONDS(
                            "special.advanced.consumable.consume_seconds",
                            new Binding<>(state -> state.special.consumableConsumeSeconds,
                                    (state, value) -> state.special.consumableConsumeSeconds = value)), COOLDOWN_SECONDS(
                                            "special.advanced.use_cooldown.seconds", new Binding<>(state -> state.special.useCooldownSeconds,
                                                    (state, value) -> state.special.useCooldownSeconds = value));

    public static final String TITLE_KEY = "special.advanced.food.title";

    public static final List<FoodEditorField> PRIMARY_FIELDS = Arrays.stream(values()).filter(field -> field != COOLDOWN_SECONDS).toList();

    private final String key;
    private final Binding<String> binding;

    FoodEditorField(String key, Binding<String> binding) {
        this.key = key;
        this.binding = binding;
    }

    public String key() {
        return this.key;
    }

    public Binding<String> binding() {
        return this.binding;
    }

    public static void clear(ItemEditorState state) {
        for (FoodEditorField field : values()) {
            field.binding().write().accept(state, "");
        }
    }
}
