package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.ValidationUtil;
import net.minecraft.network.chat.Component;

public final class ColorTokenListEditor {
    private static final int INPUT_FIELD_WIDTH = 220;
    private static final int PICK_BUTTON_WIDTH = 92;
    private static final int REMOVE_BUTTON_WIDTH = 84;
    private static final int HANDLE_BUTTON_WIDTH = 58;
    private static final int MOVE_BUTTON_WIDTH = 56;
    private static final int CHIP_BUTTON_WIDTH = 94;
    private static final int REMOVE_CHIP_BUTTON_WIDTH = 84;
    private static final int MIN_BUTTON_WIDTH = 42;
    private static final int MAX_BUTTON_WIDTH = 180;

    private ColorTokenListEditor() {}

    public static FlowLayout buildField(Component label, Component helpText, String historyKey, Supplier<String> currentValueSupplier, Consumer<String> setter,
            int fallbackColor, int availableWidth, Consumer<Runnable> mutateRefresh, BiConsumer<Integer, IntConsumer> openColorPicker,
            Function<Integer, Component> chipTooltip) {
        int rowGap = Math.max(1, UiFactory.scaleProfile().spacing());
        FlowLayout content = UiFactory.column();

        String currentRaw = currentValueSupplier.get();
        var input = UiFactory.persistTextHistory(historyKey, UiFactory.textBox(currentRaw, value -> mutateRefresh.accept(() -> setter.accept(value))));

        int selectedColor = firstColorOrDefault(currentRaw, fallbackColor);
        ButtonComponent pickButton = UiFactory.button(ItemEditorText.tr("common.pick").copy().withColor(selectedColor), UiFactory.ButtonTextPreset.STANDARD,
                button -> openColorPicker.accept(firstColorOrDefault(currentValueSupplier.get(), fallbackColor),
                        color -> mutateRefresh.accept(() -> setter.accept(appendColor(currentValueSupplier.get(), ValidationUtil.toHex(color))))));
        pickButton.horizontalSizing(resolveBoundedButtonSizing(PICK_BUTTON_WIDTH));

        ButtonComponent removeButton = UiFactory.button(ItemEditorText.tr("common.remove"), UiFactory.ButtonTextPreset.STANDARD,
                button -> mutateRefresh.accept(() -> setter.accept(removeLastColor(currentValueSupplier.get()))));
        removeButton.horizontalSizing(resolveBoundedButtonSizing(REMOVE_BUTTON_WIDTH));

        content.child(new FieldActionLayout(input, UiFactory.packedActionButtonRow(pickButton, removeButton), INPUT_FIELD_WIDTH,
                PICK_BUTTON_WIDTH + REMOVE_BUTTON_WIDTH + rowGap));

        List<String> colorTokens = splitColorTokens(currentRaw);
        if (!colorTokens.isEmpty()) {
            FlowLayout chips = UiFactory.column();
            chips.gap(2);
            for (int index = 0; index < colorTokens.size(); index++) {
                int currentIndex = index;
                String token = colorTokens.get(index);
                Integer parsed = ValidationUtil.tryParseHexColor(token);
                int displayColor = parsed == null ? fallbackColor : parsed;

                ButtonComponent handle = UiFactory.button(ItemEditorText.tr("special.firework.color_handle"), UiFactory.ButtonTextPreset.STANDARD,
                        button -> {});
                handle.horizontalSizing(resolveBoundedButtonSizing(HANDLE_BUTTON_WIDTH));
                handle.active(false);

                ButtonComponent moveLeft = UiFactory.button(ItemEditorText.tr("special.firework.color_move_left"), UiFactory.ButtonTextPreset.STANDARD,
                        button -> mutateRefresh.accept(() -> setter.accept(moveColorToken(currentValueSupplier.get(), currentIndex, currentIndex - 1))));
                moveLeft.horizontalSizing(resolveBoundedButtonSizing(MOVE_BUTTON_WIDTH));
                moveLeft.active(currentIndex > 0);

                ButtonComponent moveRight = UiFactory.button(ItemEditorText.tr("special.firework.color_move_right"), UiFactory.ButtonTextPreset.STANDARD,
                        button -> mutateRefresh.accept(() -> setter.accept(moveColorToken(currentValueSupplier.get(), currentIndex, currentIndex + 1))));
                moveRight.horizontalSizing(resolveBoundedButtonSizing(MOVE_BUTTON_WIDTH));
                moveRight.active(currentIndex < colorTokens.size() - 1);

                ButtonComponent chip = UiFactory.button(Component.literal(ValidationUtil.toHex(displayColor)).withColor(displayColor),
                        UiFactory.ButtonTextPreset.STANDARD, button -> openColorPicker.accept(displayColor, color -> mutateRefresh
                                .accept(() -> setter.accept(replaceColorAt(currentValueSupplier.get(), currentIndex, ValidationUtil.toHex(color))))));
                chip.horizontalSizing(resolveBoundedButtonSizing(CHIP_BUTTON_WIDTH));
                chip.tooltip(List.of(chipTooltip.apply(currentIndex)));

                ButtonComponent removeChip = UiFactory.button(ItemEditorText.tr("common.remove"), UiFactory.ButtonTextPreset.STANDARD,
                        button -> mutateRefresh.accept(() -> setter.accept(removeColorAt(currentValueSupplier.get(), currentIndex))));
                removeChip.horizontalSizing(resolveBoundedButtonSizing(REMOVE_CHIP_BUTTON_WIDTH));
                chips.child(UiFactory.packedActionButtonRow(handle, moveLeft, moveRight, chip, removeChip));
            }
            content.child(chips);
        }

        return UiFactory.field(label, helpText, content);
    }

    public static int firstColorOrDefault(String raw, int fallbackColor) {
        List<Integer> colors = parseColors(raw);
        return colors.isEmpty() ? fallbackColor : colors.getFirst();
    }

    public static List<Integer> parseColors(String raw) {
        List<Integer> colors = new ArrayList<>();
        for (String token : splitColorTokens(raw)) {
            Integer parsed = ValidationUtil.tryParseHexColor(token);
            if (parsed != null) {
                colors.add(parsed);
            }
        }
        return colors;
    }

    public static String appendColor(String raw, String color) {
        return updateColorTokens(raw, tokens -> tokens.add(color));
    }

    public static String removeLastColor(String raw) {
        return updateColorTokens(raw, tokens -> {
            if (!tokens.isEmpty()) tokens.removeLast();
        });
    }

    public static String removeColorAt(String raw, int index) {
        return updateColorTokens(raw, tokens -> {
            if (index >= 0 && index < tokens.size()) tokens.remove(index);
        });
    }

    public static String replaceColorAt(String raw, int index, String replacement) {
        return updateColorTokens(raw, tokens -> {
            if (index >= 0 && index < tokens.size()) tokens.set(index, replacement);
        });
    }

    public static String moveColorToken(String raw, int fromIndex, int toIndex) {
        return updateColorTokens(raw, tokens -> {
            if (fromIndex >= 0 && fromIndex < tokens.size() && toIndex >= 0 && toIndex < tokens.size()) {
                tokens.add(toIndex, tokens.remove(fromIndex));
            }
        });
    }

    public static List<String> splitColorTokens(String raw) {
        List<String> tokens = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return tokens;
        }

        for (String part : raw.split(",")) {
            String token = part.trim();
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static Sizing resolveBoundedButtonSizing(int baseWidth) {
        int scaled = UiFactory.scaledPixels(baseWidth);
        return Sizing.fixed(Math.clamp(scaled, MIN_BUTTON_WIDTH, MAX_BUTTON_WIDTH));
    }

    private static String updateColorTokens(String raw, Consumer<List<String>> update) {
        List<String> tokens = splitColorTokens(raw);
        update.accept(tokens);
        return String.join(", ", tokens);
    }
}
