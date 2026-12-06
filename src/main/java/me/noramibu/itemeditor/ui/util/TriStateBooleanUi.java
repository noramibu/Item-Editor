package me.noramibu.itemeditor.ui.util;

import io.wispforest.owo.ui.container.FlowLayout;
import java.util.function.Consumer;
import me.noramibu.itemeditor.ui.component.CompactFieldLayout;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.network.chat.Component;

public final class TriStateBooleanUi {
    private TriStateBooleanUi() {}

    public static FlowLayout field(Component label, String value, boolean changed, int width, Consumer<String> onChange) {
        return CompactFieldLayout.selectorRow(label,
                UiFactory.actionToneButton(label(value), UiFactory.ButtonTextPreset.STANDARD, tone(value), button -> onChange.accept(next(value))), changed,
                width);
    }

    public static String next(String value) {
        return switch (value == null ? "" : value) {
            case "true", "1" -> "false";
            case "false", "0" -> "";
            default -> "true";
        };
    }

    public static Component label(String value) {
        return switch (value == null ? "" : value) {
            case "true", "1" -> Component.literal(ItemEditorText.str("common.true")).withColor(0x55FF55);
            case "false", "0" -> Component.literal(ItemEditorText.str("common.false")).withColor(0xFF5555);
            default -> Component.literal(ItemEditorText.str("common.unset")).withColor(0xAAAAAA);
        };
    }

    public static UiFactory.ActionTone tone(String value) {
        return switch (value == null ? "" : value) {
            case "true", "1" -> UiFactory.ActionTone.POSITIVE;
            case "false", "0" -> UiFactory.ActionTone.NEGATIVE;
            default -> UiFactory.ActionTone.NEUTRAL;
        };
    }
}
