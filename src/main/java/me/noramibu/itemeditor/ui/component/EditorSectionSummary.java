package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.LabelComponent;
import java.util.List;
import me.noramibu.itemeditor.editor.ItemEditorFieldReset;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public final class EditorSectionSummary {
    private EditorSectionSummary() {}

    public static LabelComponent label(Component text, int width) {
        int available = Math.max(1, width);
        LabelComponent label = UiFactory.muted(UiFactory.fitToWidth(text, available), available);
        label.tooltip(List.of(text));
        return label;
    }

    public static Component boundValues(ItemEditorState state, String... keys) {
        var result = Component.empty();
        for (String key : keys) {
            appendValue(result, key, ItemEditorFieldReset.value(ItemEditorText.key(key), state));
        }
        return result;
    }

    public static Component values(String... pairs) {
        var result = Component.empty();
        for (int i = 0; i < pairs.length; i += 2) {
            appendValue(result, pairs[i], pairs[i + 1]);
        }
        return result;
    }

    private static void appendValue(MutableComponent result, String key, String fieldValue) {
        if (fieldValue == null || fieldValue.isBlank()) return;
        if (!result.getSiblings().isEmpty()) result.append(separator());
        result.append(ItemEditorText.tr(key).copy().withStyle(ChatFormatting.GRAY)).append(Component.literal(": ").withStyle(ChatFormatting.GRAY))
                .append(value(fieldValue));
    }

    public static Component separator() {
        return Component.literal(" | ").withStyle(ChatFormatting.GRAY);
    }

    public static Component configuredCount(long count) {
        return ItemEditorText.tr("special.entity.effects.summary", count).copy().withStyle(count == 0 ? ChatFormatting.GRAY : ChatFormatting.AQUA);
    }

    public static Component value(String value) {
        boolean unset = value.isBlank() || value.equals("-") || value.equals("?") || value.equals(ItemEditorText.str("common.unset"))
                || value.equals(ItemEditorText.str("common.none"));
        return Component.literal(value).withStyle(unset ? ChatFormatting.DARK_GRAY : value.contains(":") ? ChatFormatting.AQUA : ChatFormatting.GREEN);
    }
}
