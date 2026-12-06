package me.noramibu.itemeditor.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class RawAutocompleteIndex {

    private final String text;
    private final boolean[] insideStringAt;
    private final int[] lastKeyRefAt;
    private final List<String> keyTable;
    private final List<String> seenKeys;
    private final Map<String, List<String>> seenKeysByContainer;

    private RawAutocompleteIndex(String text, boolean[] insideStringAt, int[] lastKeyRefAt, List<String> keyTable, List<String> seenKeys,
            Map<String, List<String>> seenKeysByContainer) {
        this.text = text;
        this.insideStringAt = insideStringAt;
        this.lastKeyRefAt = lastKeyRefAt;
        this.keyTable = keyTable;
        this.seenKeys = seenKeys;
        this.seenKeysByContainer = seenKeysByContainer;
    }

    public static RawAutocompleteIndex create(String rawText) {
        String text = rawText == null ? "" : rawText;
        int length = text.length();
        boolean[] insideStringAt = new boolean[length + 1];
        int[] lastKeyRefAt = new int[length + 1];
        List<String> keyTable = new ArrayList<>();
        keyTable.add("");
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Set<String>> seenByContainer = new LinkedHashMap<>();
        List<Frame> stack = new ArrayList<>();
        int pendingStart = -1;
        int pendingEnd = 0;
        boolean pendingQuoted = false;
        int lastKeyRef = 0;
        boolean inString = false;
        boolean escaping = false;

        for (int index = 0; index <= length; index++) {
            insideStringAt[index] = inString;
            lastKeyRefAt[index] = lastKeyRef;

            if (index == length) {
                break;
            }

            char value = text.charAt(index);
            if (inString) {
                if (escaping) {
                    escaping = false;
                } else if (value == '\\') {
                    escaping = true;
                } else if (value == '"') {
                    inString = false;
                    pendingEnd = index;
                }
                continue;
            }

            if (pendingStart >= 0 && !Character.isWhitespace(value)) {
                if (value == ':') {
                    String key = text.substring(pendingStart, pendingEnd);
                    if (pendingQuoted) {
                        key = key.replace("\\\"", "\"");
                    }
                    lastKeyRef = recordKey(key, stack, keyTable, seen, seenByContainer);
                }
                pendingStart = -1;
            }

            if (isUnquotedKeyChar(value)) {
                pendingStart = index;
                pendingEnd = index + 1;
                pendingQuoted = false;
                while (pendingEnd < length && isUnquotedKeyChar(text.charAt(pendingEnd))) {
                    pendingEnd++;
                }
                index = pendingEnd - 1;
                continue;
            }

            switch (value) {
                case '"' -> {
                    inString = true;
                    pendingStart = index + 1;
                    pendingQuoted = true;
                }
                case ':' -> {
                }
                case '{' -> stack.add(new Frame(true, resolveParentKeyRef(stack)));
                case '[' -> stack.add(new Frame(false, resolveParentKeyRef(stack)));
                case '}', ']' -> {
                    if (!stack.isEmpty()) {
                        stack.removeLast();
                    }
                }
                case ',' -> {
                    Frame frame = top(stack);
                    if (frame != null && frame.object) {
                        frame.pendingKeyRef = 0;
                    }
                }
                default -> {
                    if (!Character.isWhitespace(value)) {
                        consumePendingKey(stack);
                    }
                }
            }
        }

        Map<String, List<String>> finalizedSeenByContainer = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : seenByContainer.entrySet()) {
            finalizedSeenByContainer.put(entry.getKey(), List.copyOf(entry.getValue()));
        }

        return new RawAutocompleteIndex(text, insideStringAt, lastKeyRefAt, keyTable, List.copyOf(seen), Map.copyOf(finalizedSeenByContainer));
    }

    public static RawAutocompleteIndex update(RawAutocompleteIndex previous, String updatedText, int editStart, int editEnd, String replacement,
            boolean structural) {
        String text = updatedText == null ? "" : updatedText;
        if (previous == null || structural) {
            return create(text);
        }
        int oldLength = previous.text.length();
        int safeStart = Math.clamp(editStart, 0, oldLength);
        int safeEnd = Math.clamp(editEnd, safeStart, oldLength);
        int insertedLength = replacement == null ? 0 : replacement.length();
        if (!canFastSplice(previous.text, text, safeStart, safeEnd, insertedLength)) {
            return create(text);
        }

        int newLength = text.length();

        boolean[] insideStringAt = spliceBooleanArray(previous.insideStringAt, oldLength, newLength, safeStart, safeEnd, insertedLength);
        int[] lastKeyRefAt = spliceIntArray(previous.lastKeyRefAt, oldLength, newLength, safeStart, safeEnd, insertedLength);

        return new RawAutocompleteIndex(text, insideStringAt, lastKeyRefAt, previous.keyTable, previous.seenKeys, previous.seenKeysByContainer);
    }

    public boolean matches(String candidate) {
        return this.text.equals(candidate == null ? "" : candidate);
    }

    public boolean insideStringAt(int cursor) {
        return this.insideStringAt[clamp(cursor)];
    }

    public String lastObjectKeyAt(int cursor) {
        return resolveKey(this.keyTable, this.lastKeyRefAt[clamp(cursor)]);
    }

    public List<String> seenKeys() {
        return this.seenKeys;
    }

    public List<String> seenKeysForContainer(String containerKey) {
        return this.seenKeysByContainer.getOrDefault(normalizeContainerKey(containerKey), List.of());
    }

    private int clamp(int cursor) {
        return Math.clamp(cursor, 0, this.text.length());
    }

    private static int internKey(List<String> keyTable, String key) {
        for (int index = 1; index < keyTable.size(); index++) {
            if (keyTable.get(index).equals(key)) {
                return index;
            }
        }
        keyTable.add(key);
        return keyTable.size() - 1;
    }

    private static String resolveKey(List<String> keyTable, int keyRef) {
        if (keyRef <= 0 || keyRef >= keyTable.size()) {
            return "";
        }
        return keyTable.get(keyRef);
    }

    private static int consumePendingKey(List<Frame> stack) {
        Frame top = top(stack);
        if (top == null || !top.object || top.pendingKeyRef == 0) {
            return 0;
        }
        int value = top.pendingKeyRef;
        top.pendingKeyRef = 0;
        return value;
    }

    private static int resolveParentKeyRef(List<Frame> stack) {
        int explicitKeyRef = consumePendingKey(stack);
        if (explicitKeyRef != 0) {
            return explicitKeyRef;
        }
        Frame top = top(stack);
        if (top != null && !top.object) {
            return top.parentKeyRef;
        }
        return 0;
    }

    private static Frame top(List<Frame> stack) {
        return stack.isEmpty() ? null : stack.getLast();
    }

    private static int recordKey(String key, List<Frame> stack, List<String> keyTable, Set<String> seen, Map<String, Set<String>> seenByContainer) {
        int keyRef = internKey(keyTable, key);
        Frame frame = top(stack);
        if (frame != null && frame.object) {
            frame.pendingKeyRef = keyRef;
        }
        seen.add(key);
        if (!key.isBlank()) {
            String containerKey = normalizeContainerKey(resolveKey(keyTable, frame == null ? 0 : frame.parentKeyRef));
            seenByContainer.computeIfAbsent(containerKey, ignored -> new LinkedHashSet<>()).add(key);
        }
        return keyRef;
    }

    private static String normalizeContainerKey(String containerKey) {
        if (containerKey == null || containerKey.isBlank()) {
            return "";
        }
        return containerKey.toLowerCase(Locale.ROOT);
    }

    private static boolean isUnquotedKeyChar(char value) {
        return Character.isLetterOrDigit(value) || value == '_' || value == '-' || value == '.';
    }

    private static boolean canFastSplice(String previousText, String updatedText, int safeStart, int safeEnd, int insertedLength) {
        int oldLength = previousText.length();
        int expectedNewLength = oldLength - (safeEnd - safeStart) + insertedLength;
        if (updatedText.length() != expectedNewLength) {
            return false;
        }

        if (!previousText.regionMatches(0, updatedText, 0, safeStart)) {
            return false;
        }
        int newSuffixStart = safeStart + insertedLength;
        int suffixLength = oldLength - safeEnd;
        return previousText.regionMatches(safeEnd, updatedText, newSuffixStart, suffixLength);
    }

    private static boolean[] spliceBooleanArray(boolean[] source, int oldLength, int newLength, int safeStart, int safeEnd, int insertedLength) {
        boolean[] target = new boolean[newLength + 1];
        int newSegmentEnd = safeStart + insertedLength;

        System.arraycopy(source, 0, target, 0, safeStart + 1);
        boolean fill = source[safeStart];
        for (int index = safeStart + 1; index < newSegmentEnd; index++) {
            target[index] = fill;
        }

        int suffixCopyLength = oldLength - safeEnd + 1;
        System.arraycopy(source, safeEnd, target, newSegmentEnd, suffixCopyLength);
        return target;
    }

    private static int[] spliceIntArray(int[] source, int oldLength, int newLength, int safeStart, int safeEnd, int insertedLength) {
        int[] target = new int[newLength + 1];
        int newSegmentEnd = safeStart + insertedLength;

        System.arraycopy(source, 0, target, 0, safeStart + 1);
        int fill = source[safeStart];
        for (int index = safeStart + 1; index < newSegmentEnd; index++) {
            target[index] = fill;
        }

        int suffixCopyLength = oldLength - safeEnd + 1;
        System.arraycopy(source, safeEnd, target, newSegmentEnd, suffixCopyLength);
        return target;
    }

    public record Context(boolean inObject, boolean inRootObject, boolean inComponentsObject, String containerKey, String containerPath) {}

    private static final class Frame {
        private final boolean object;
        private final int parentKeyRef;
        private int pendingKeyRef;

        private Frame(boolean object, int parentKeyRef) {
            this.object = object;
            this.parentKeyRef = parentKeyRef;
        }
    }
}
