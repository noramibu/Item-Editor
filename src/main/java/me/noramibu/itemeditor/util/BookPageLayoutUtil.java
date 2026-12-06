package me.noramibu.itemeditor.util;

import me.noramibu.itemeditor.editor.text.RichTextDocument;
import me.noramibu.itemeditor.editor.text.RichTextLayoutUtil;
import net.minecraft.client.gui.Font;

public final class BookPageLayoutUtil {

    public static final int TEXT_WIDTH = 114;
    public static final int MAX_VISIBLE_LINES = 14;

    private BookPageLayoutUtil() {}

    public static int countLines(RichTextDocument document, Font font) {
        return RichTextLayoutUtil.layoutBookDocument(document, font, TEXT_WIDTH).size();
    }
}
