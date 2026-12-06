package me.noramibu.itemeditor.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.editor.text.RichTextDocument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;

final class ItemDisplayTextEdit {
    private ItemDisplayTextEdit() {}

    static Component compactEdit(Component original, Component edited, boolean lore) {
        var before = new Literals();
        var after = new Literals();
        if (!before.read(original) || !after.read(edited) || after.text.isEmpty()) return edited;
        int start = 0;
        int oldEnd = before.text.length();
        int newEnd = after.text.length();
        while (start < oldEnd && start < newEnd && before.text.charAt(start) == after.text.charAt(start))
            start++;
        if (start == oldEnd && start == newEnd) return edited;
        while (oldEnd > start && newEnd > start && before.text.charAt(oldEnd - 1) == after.text.charAt(newEnd - 1)) {
            oldEnd--;
            newEnd--;
        }

        Component projectedMatch = null;
        for (Span span : before.spans) {
            if (span.start > start) break;
            if (span.end < oldEnd) continue;
            String text = before.text.substring(span.start, start) + after.text.substring(start, newEnd) + before.text.substring(oldEnd, span.end);
            Component patched = span.path.replace(text);
            if (TextComponentUtil.sameVisibleContent(patched, edited)) {
                Component compact = TextComponentCompactor.compact(patched);
                if (!sameTooltipProperties(before.spans, span, text.length(), after.spans)) return compact;
                return TextComponentCompactor.smaller(compact, edited);
            }
            if (lore && projectedMatch == null && TextComponentUtil.sameVisibleContent(RichTextDocument.fromComponent(patched).toComponent(), edited)) {
                projectedMatch = patched;
            }
        }
        return projectedMatch == null ? edited : TextComponentCompactor.compact(projectedMatch);
    }

    private static boolean sameTooltipProperties(List<Span> before, Span changed, int length, List<Span> after) {
        int right = 0;
        int consumed = 0;
        for (Span left : before) {
            int remaining = left == changed ? length : left.end - left.start;
            while (remaining > 0) {
                Span other = after.get(right);
                if (left.style.isItalic() != other.style.isItalic() || !Objects.equals(left.style.getInsertion(), other.style.getInsertion())
                        || !Objects.equals(left.style.getClickEvent(), other.style.getClickEvent())
                        || !Objects.equals(left.style.getHoverEvent(), other.style.getHoverEvent()))
                    return false;
                int step = Math.min(remaining, other.end - other.start - consumed);
                remaining -= step;
                consumed += step;
                if (consumed == other.end - other.start) {
                    right++;
                    consumed = 0;
                }
            }
        }
        return true;
    }

    private record Path(Component component, Path parent, int child) {
        Component replace(String text) {
            var replacement = Component.literal(text).setStyle(component.getStyle());
            replacement.getSiblings().addAll(component.getSiblings());
            for (Path path = this; path.parent != null; path = path.parent) {
                var copy = path.parent.component.copy();
                copy.getSiblings().set(path.child, replacement);
                replacement = copy;
            }
            return replacement;
        }
    }

    private record Span(int start, int end, Style style, Path path) {}

    private static final class Literals {
        final StringBuilder text = new StringBuilder();
        final List<Span> spans = new ArrayList<>();

        boolean read(Component root) {
            return read(new Path(root, null, 0), Style.EMPTY.withItalic(true));
        }

        private boolean read(Path path, Style parent) {
            Component node = path.component;
            if (!(node.getContents() instanceof PlainTextContents literal)) return false;
            Style style = node.getStyle().applyTo(parent);
            if (!literal.text().isEmpty()) {
                int start = text.length();
                text.append(literal.text());
                spans.add(new Span(start, text.length(), style, path));
            }
            var siblings = node.getSiblings();
            for (int i = 0; i < siblings.size(); i++) {
                if (!read(new Path(siblings.get(i), path, i), style)) return false;
            }
            return true;
        }
    }
}
