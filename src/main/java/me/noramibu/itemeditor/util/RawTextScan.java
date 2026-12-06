package me.noramibu.itemeditor.util;

import java.util.function.IntPredicate;

public final class RawTextScan {
    private RawTextScan() {}

    public static int quotedEnd(String text, int start, char quote) {
        return quotedEnd(text, start, text.length(), quote, false);
    }

    static int quotedEndOnLine(String text, int start, char quote) {
        return quotedEnd(text, start, text.length(), quote, true);
    }

    private static int quotedEnd(String text, int start, int end, char quote, boolean sameLine) {
        boolean escaping = false;
        for (int index = start; index < end; index++) {
            char value = text.charAt(index);
            if (sameLine && isLineBreak(value)) return -1;
            if (escaping) escaping = false;
            else if (value == '\\') escaping = true;
            else if (value == quote) return index;
        }
        return -1;
    }

    public static int appendQuoted(StringBuilder output, String text, int start) {
        int end = quotedTokenEnd(text, start);
        output.append(text, start, end);
        return end - 1;
    }

    public static int quotedTokenEnd(String text, int openingQuote) {
        int end = quotedEnd(text, openingQuote + 1, text.charAt(openingQuote));
        return end < 0 ? text.length() : end + 1;
    }

    public static int skipWhitespaceForward(String text, int start) {
        int index = Math.max(0, start);
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    static int skipWhitespaceBackward(String text, int start) {
        int index = Math.min(start, text.length() - 1);
        while (index >= 0 && Character.isWhitespace(text.charAt(index))) {
            index--;
        }
        return index;
    }

    static int skipWhitespaceForwardSameLine(String text, int start) {
        return firstNonWhitespaceOnLine(text, Math.max(0, start), 1);
    }

    static int skipWhitespaceBackwardSameLine(String text, int start) {
        return firstNonWhitespaceOnLine(text, start, -1);
    }

    private static int firstNonWhitespaceOnLine(String text, int start, int step) {
        for (int index = start; index >= 0 && index < text.length(); index += step) {
            char value = text.charAt(index);
            if (isLineBreak(value)) return -1;
            if (!Character.isWhitespace(value)) return index;
        }
        return -1;
    }

    private static boolean isLineBreak(int value) {
        return value == '\n' || value == '\r';
    }

    public static boolean hasFollowingColon(String text, int tokenEnd) {
        int next = skipWhitespaceForward(text, tokenEnd);
        return next < text.length() && text.charAt(next) == ':';
    }

    static int tokenStart(String text, int cursor, IntPredicate allowed) {
        while (cursor > 0 && allowed.test(text.charAt(cursor - 1))) {
            cursor--;
        }
        return cursor;
    }

    public static int tokenEnd(String text, int cursor, IntPredicate allowed) {
        return tokenEnd(text, cursor, text.length(), allowed);
    }

    private static int tokenEnd(String text, int cursor, int limit, IntPredicate allowed) {
        while (cursor < limit && allowed.test(text.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    public static boolean isResourceTokenChar(int value) {
        return isBareKeyChar(value) || value == ':';
    }

    static boolean isCompletionTokenChar(int value) {
        return isResourceTokenChar(value) || value == '#';
    }

    public static boolean isBareKeyChar(int value) {
        return Character.isLetterOrDigit(value) || value == '_' || value == '.' || value == '-' || value == '/';
    }

    @FunctionalInterface
    interface ObjectFieldVisitor {
        int visit(String key, int tokenEnd, int valueStart, int limit);
    }

    static void scanObjectFields(String text, int start, int end, ObjectFieldVisitor visitor) {
        int cursor = Math.clamp(start, 0, text.length());
        int limit = Math.clamp(end, cursor, text.length());
        int depth = 0;
        while (cursor < limit) {
            char ch = text.charAt(cursor);
            int keyStart;
            int keyEnd;
            if (ch == '"' || ch == '\'') {
                keyStart = cursor + 1;
                keyEnd = quotedEnd(text, keyStart, limit, ch, false);
                if (keyEnd < 0) return;
                cursor = keyEnd + 1;
            } else if (depth == 0 && isBareKeyChar(ch)) {
                keyStart = cursor;
                keyEnd = tokenEnd(text, cursor + 1, limit, RawTextScan::isBareKeyChar);
                cursor = keyEnd;
            } else {
                if (ch == '{' || ch == '[') depth++;
                else if (ch == '}' || ch == ']') depth = Math.max(0, depth - 1);
                cursor++;
                continue;
            }
            if (depth != 0) continue;
            int separator = skipWhitespaceForward(text, cursor);
            if (separator < limit && text.charAt(separator) == ':') {
                cursor = visitor.visit(text.substring(keyStart, keyEnd), cursor, separator + 1, limit);
            }
        }
    }
}
