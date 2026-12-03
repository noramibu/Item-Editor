package me.noramibu.itemeditor.util;

import me.noramibu.itemeditor.editor.text.RichTextDocument;
import me.noramibu.itemeditor.editor.text.RichTextLayoutUtil;
import net.minecraft.client.gui.Font;

public final class BookPageLayoutUtil {

    public static final int TEXT_WIDTH = 114;
    public static final int MAX_VISIBLE_LINES = 14;

    private BookPageLayoutUtil() {}

    public static PageMetrics measure(RichTextDocument document, Font font, boolean collapseStructuredTokens) {
        var lines = collapseStructuredTokens
                ? RichTextLayoutUtil.layoutBookDocument(document, font, TEXT_WIDTH)
                : RichTextLayoutUtil.layout(document, font, TEXT_WIDTH, false);
        int totalLines = lines.size();
        boolean overflow = totalLines > MAX_VISIBLE_LINES;
        return new PageMetrics(document.plainText().length(), totalLines, overflow);
    }

    public record PageMetrics(int rawLength, int totalLines, boolean overflow) {}
}
