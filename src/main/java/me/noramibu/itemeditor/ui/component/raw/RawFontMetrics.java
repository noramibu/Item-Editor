package me.noramibu.itemeditor.ui.component.raw;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

public final class RawFontMetrics implements RawEditorTextMeasurer {
    private static final Style RAW_STYLE = Style.EMPTY;
    private static final float TEXT_SCALE_MIN = 0.10F;
    private static final float TEXT_SCALE_MAX = 5.00F;
    private static final int LINE_SPACING = 2;

    private final Map<Integer, Float> glyphAdvanceCache = new HashMap<>();
    private int fontSizePercent = 100;
    private float textScale = 1.0F;

    public boolean setFontSizePercent(int fontSizePercent) {
        int clamped = Math.clamp(fontSizePercent, 1, 500);
        if (this.fontSizePercent == clamped) {
            return false;
        }
        this.fontSizePercent = clamped;
        this.textScale = Math.clamp(clamped / 100.0F, TEXT_SCALE_MIN, TEXT_SCALE_MAX);
        this.glyphAdvanceCache.clear();
        return true;
    }

    public float textScale() {
        return this.textScale;
    }

    public int lineHeight() {
        return Math.max(6, (int) Math.ceil(Minecraft.getInstance().font.lineHeight * this.textScale));
    }

    public int lineHeightWithSpacing() {
        int scaledSpacing = Math.max(1, (int) Math.ceil(LINE_SPACING * this.textScale));
        return this.lineHeight() + scaledSpacing;
    }

    @Override
    public int textWidth(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        return (int) Math.ceil(Minecraft.getInstance().font.width(this.formattedSequence(value)) * this.textScale);
    }

    @Override
    public int indexAtWidth(String value, double targetWidth) {
        if (value == null || value.isEmpty() || targetWidth <= 0d) {
            return 0;
        }
        int boundary = 0;
        double width = 0d;
        while (boundary < value.length()) {
            int codePoint = value.codePointAt(boundary);
            int nextBoundary = boundary + Character.charCount(codePoint);
            double glyphWidth = this.glyphAdvance(codePoint);
            double midpoint = width + (glyphWidth * 0.5d);
            if (targetWidth < midpoint) {
                return boundary;
            }
            width += glyphWidth;
            if (targetWidth < width) {
                return nextBoundary;
            }
            boundary = nextBoundary;
        }
        return value.length();
    }

    public String trimToWidth(String value, int maxWidth) {
        if (value == null || value.isEmpty() || maxWidth <= 0) {
            return "";
        }
        int end = this.indexAtWidth(value, maxWidth);
        return end <= 0 ? "" : value.substring(0, end);
    }

    @Override
    public float glyphAdvance(int codePoint) {
        return this.glyphAdvanceCache.computeIfAbsent(codePoint, cp -> {
            String symbol = new String(Character.toChars(cp));
            return Minecraft.getInstance().font.width(symbol) * this.textScale;
        });
    }

    public FormattedCharSequence formattedSequence(String value) {
        if (value == null || value.isEmpty()) {
            return FormattedCharSequence.EMPTY;
        }
        return sink -> {
            int index = 0;
            int cursor = 0;
            while (cursor < value.length()) {
                int codePoint = value.codePointAt(cursor);
                if (!sink.accept(index, RAW_STYLE, codePoint)) {
                    return false;
                }
                cursor += Character.charCount(codePoint);
                index++;
            }
            return true;
        };
    }
}
