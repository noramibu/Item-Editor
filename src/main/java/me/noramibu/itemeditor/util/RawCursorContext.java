package me.noramibu.itemeditor.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

public final class RawCursorContext {
    private static final Pattern LOOT_KEY = Pattern.compile("loot_?table", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOOT_VALUE_KEY = Pattern.compile("(?:.*:)?(?:death_?)?loot_?table", Pattern.CASE_INSENSITIVE);

    private final Slot slot;
    private final char stringQuote;
    private final boolean inObject;
    private final boolean inRootObject;
    private final boolean inComponentsObject;
    private final String currentKey;
    private final String containerKey;
    private final String containerPath;
    private final int nestedItemStart;
    private final int objectStart;

    private RawCursorContext(Slot slot, char stringQuote, boolean inObject, boolean inRootObject, boolean inComponentsObject, String currentKey,
            String containerKey, String containerPath, int nestedItemStart, int objectStart) {
        this.slot = slot;
        this.stringQuote = stringQuote;
        this.inObject = inObject;
        this.inRootObject = inRootObject;
        this.inComponentsObject = inComponentsObject;
        this.currentKey = Objects.requireNonNullElse(currentKey, "");
        this.containerKey = Objects.requireNonNullElse(containerKey, "");
        this.containerPath = Objects.requireNonNullElse(containerPath, "");
        this.nestedItemStart = nestedItemStart;
        this.objectStart = objectStart;
    }

    static RawCursorContext create(String rawText, int caretIndex) {
        String text = Objects.requireNonNullElse(rawText, "");
        int cursor = Math.clamp(caretIndex, 0, text.length());
        Scanner scanner = new Scanner(text, cursor);
        return scanner.scan();
    }

    public static boolean needsLootTableIds(String text, int caret) {
        if (text == null || !LOOT_KEY.matcher(text).find()) return false;
        RawCursorContext context = create(text, caret);
        return (context.slot == Slot.VALUE || context.slot == Slot.UNKNOWN) && LOOT_VALUE_KEY.matcher(context.currentKey).matches();
    }

    Slot slot() {
        return this.slot;
    }

    boolean insideString() {
        return this.stringQuote != 0;
    }

    char stringQuote() {
        return this.stringQuote;
    }

    String currentKey() {
        return this.currentKey;
    }

    int nestedItemStart() {
        return this.nestedItemStart;
    }

    int objectStart() {
        return this.objectStart;
    }

    RawAutocompleteIndex.Context indexContext() {
        return new RawAutocompleteIndex.Context(this.inObject, this.inRootObject, this.inComponentsObject, this.containerKey, this.containerPath);
    }

    enum Slot {
        OBJECT_KEY, VALUE, AFTER_VALUE, UNKNOWN
    }

    private static final class Scanner {
        private final String text;
        private final int cursor;
        private final List<Frame> stack = new ArrayList<>();
        private Slot activeSlot = Slot.UNKNOWN;
        private String activeKey = "";
        private char stringQuote;

        private Scanner(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }

        private RawCursorContext scan() {
            int index = 0;
            while (index < this.cursor) {
                char value = this.text.charAt(index);
                if (Character.isWhitespace(value)) {
                    index++;
                    continue;
                }

                switch (value) {
                    case '"', '\'' -> index = scanString(index);
                    case '{' -> {
                        openFrame(true, index);
                        index++;
                    }
                    case '[' -> {
                        openFrame(false, index);
                        index++;
                    }
                    case '}', ']' -> {
                        closeFrame();
                        index++;
                    }
                    case ':' -> {
                        consumeColon();
                        index++;
                    }
                    case ',' -> {
                        consumeComma();
                        index++;
                    }
                    default -> {
                        Frame frame = top();
                        Slot tokenSlot = frame == null ? Slot.VALUE : frame.tokenSlot();
                        if (isTokenCharacter(value, tokenSlot)) {
                            index = scanToken(index, frame, tokenSlot);
                        } else {
                            index++;
                        }
                    }
                }
            }
            return createContext();
        }

        private int scanString(int quoteStart) {
            Frame frame = top();
            Slot stringSlot = frame == null ? Slot.VALUE : frame.tokenSlot();
            StringBuilder token = stringSlot == Slot.OBJECT_KEY ? new StringBuilder() : null;
            char quote = this.text.charAt(quoteStart);
            boolean escaping = false;
            int index = quoteStart + 1;
            while (index < this.cursor) {
                char value = this.text.charAt(index);
                if (escaping) {
                    if (token != null) token.append(value);
                    escaping = false;
                    index++;
                    continue;
                }
                if (value == '\\') {
                    escaping = true;
                    index++;
                    continue;
                }
                if (value == quote) {
                    consumeStringToken(frame, stringSlot, token == null ? "" : token.toString());
                    return index + 1;
                }
                if (token != null) token.append(value);
                index++;
            }

            this.stringQuote = quote;
            this.activeSlot = stringSlot;
            this.activeKey = stringSlot == Slot.VALUE && frame != null ? frame.pendingKey() : "";
            return this.cursor;
        }

        private int scanToken(int tokenStart, Frame frame, Slot tokenSlot) {
            int end = tokenStart + 1;
            while (end < this.cursor && isTokenCharacter(this.text.charAt(end), tokenSlot)) {
                end++;
            }

            if (frame == null) {
                this.activeSlot = Slot.VALUE;
                return end;
            }

            if (end == this.cursor) {
                this.activeSlot = tokenSlot;
                this.activeKey = tokenSlot == Slot.VALUE ? frame.pendingKey() : "";
                return end;
            }

            if (tokenSlot == Slot.OBJECT_KEY) {
                frame.acceptKey(this.text.substring(tokenStart, end));
            } else if (tokenSlot == Slot.VALUE) {
                frame.consumeValue();
            }
            return end;
        }

        private void openFrame(boolean object, int start) {
            Frame parent = top();
            String parentKey = parent == null ? "" : parent.childParentKey();
            if (parent != null && parent.tokenSlot() == Slot.VALUE) {
                parent.consumeValue();
            }
            Frame frame = new Frame(object, parentKey, start);
            this.stack.add(frame);
            this.activeSlot = object ? Slot.OBJECT_KEY : Slot.VALUE;
            this.activeKey = "";
        }

        private void closeFrame() {
            if (!this.stack.isEmpty()) {
                this.stack.removeLast();
            }
            this.activeSlot = Slot.AFTER_VALUE;
            Frame top = top();
            this.activeKey = top == null ? "" : top.lastKey();
        }

        private void consumeColon() {
            Frame frame = top();
            if (frame != null && frame.object) {
                frame.expectValue();
                this.activeSlot = Slot.VALUE;
                this.activeKey = frame.pendingKey();
            }
        }

        private void consumeComma() {
            Frame frame = top();
            if (frame != null) {
                frame.consumeComma();
                this.activeSlot = frame.object ? Slot.OBJECT_KEY : Slot.VALUE;
                this.activeKey = "";
            }
        }

        private void consumeStringToken(Frame frame, Slot stringSlot, String token) {
            if (frame == null) {
                this.activeSlot = Slot.AFTER_VALUE;
                return;
            }
            if (stringSlot == Slot.OBJECT_KEY) {
                frame.acceptKey(token);
                this.activeSlot = Slot.OBJECT_KEY;
                this.activeKey = "";
            } else if (stringSlot == Slot.VALUE) {
                this.activeKey = frame.pendingKey();
                frame.consumeValue();
                this.activeSlot = Slot.AFTER_VALUE;
            }
        }

        private RawCursorContext createContext() {
            Frame top = top();
            Slot slot = resolveSlot(top);
            String currentKey = resolveCurrentKey(top, slot);
            String containerKey = top == null ? "" : top.parentKey();
            int componentFrame = itemComponentFrame();
            int nestedItemStart = componentFrame > 1 ? this.stack.get(componentFrame - 1).start : -1;
            String containerPath = containerPath(nestedItemStart >= 0 ? componentFrame : 0);
            int objectStart = top != null && top.object ? top.start : -1;
            return new RawCursorContext(slot, this.stringQuote, top != null && top.object, top != null && top.object && this.stack.size() == 1,
                    top != null && top.object && "components".equals(top.parentKey()), currentKey, containerKey, containerPath, nestedItemStart, objectStart);
        }

        private int itemComponentFrame() {
            int components = -1;
            for (int index = 1; index < this.stack.size(); index++) {
                Frame frame = this.stack.get(index);
                Frame owner = this.stack.get(index - 1);
                if (!frame.object || !owner.object || !"components".equalsIgnoreCase(frame.parentKey())) {
                    continue;
                }
                if (index == 1 || components >= 0 && isNestedItemOwner(components + 1, index - 1)) {
                    components = index;
                }
            }
            return components;
        }

        private boolean isNestedItemOwner(int componentIndex, int ownerIndex) {
            Frame component = this.stack.get(componentIndex);
            String componentId = component.parentKey().toLowerCase(Locale.ROOT);
            if (componentId.startsWith("minecraft:")) {
                componentId = componentId.substring("minecraft:".length());
            }
            return switch (componentId) {
                case "use_remainder" -> ownerIndex == componentIndex;
                case "bundle_contents", "charged_projectiles" -> !component.object && ownerIndex == componentIndex + 1;
                case "container" -> !component.object && ownerIndex == componentIndex + 2 && "item".equalsIgnoreCase(this.stack.get(ownerIndex).parentKey());
                default -> false;
            };
        }

        private Slot resolveSlot(Frame top) {
            if (this.activeSlot != Slot.UNKNOWN) {
                return this.activeSlot;
            }
            if (top == null) {
                return Slot.UNKNOWN;
            }
            return top.tokenSlot();
        }

        private String resolveCurrentKey(Frame top, Slot slot) {
            if (!this.activeKey.isBlank()) {
                return this.activeKey;
            }
            if (top == null) {
                return "";
            }
            if (slot == Slot.VALUE) {
                return top.pendingKey();
            }
            if (slot == Slot.AFTER_VALUE) {
                return top.lastKey();
            }
            return "";
        }

        private String containerPath(int firstFrame) {
            if (this.stack.isEmpty()) {
                return "";
            }

            StringBuilder path = new StringBuilder();
            String previousKey = "";
            for (int index = firstFrame; index < this.stack.size(); index++) {
                Frame frame = this.stack.get(index);
                String key = frame.parentKey();
                if (key.isBlank() || key.equals(previousKey)) {
                    continue;
                }
                if (!path.isEmpty()) {
                    path.append('/');
                }
                path.append(key.toLowerCase(Locale.ROOT));
                previousKey = key;
            }
            return path.toString();
        }

        private Frame top() {
            return this.stack.isEmpty() ? null : this.stack.getLast();
        }

        private static boolean isTokenCharacter(char value, Slot slot) {
            return Character.isLetterOrDigit(value) || value == '_' || (slot == Slot.VALUE && value == ':') || value == '.' || value == '-' || value == '/'
                    || value == '+';
        }
    }

    private static final class Frame {
        private final boolean object;
        private final String parentKey;
        private final int start;
        private boolean expectingKey;
        private boolean expectingValue;
        private String pendingKey = "";
        private String lastKey = "";

        private Frame(boolean object, String parentKey, int start) {
            this.object = object;
            this.parentKey = Objects.requireNonNullElse(parentKey, "");
            this.start = start;
            this.expectingKey = object;
            this.expectingValue = !object;
        }

        private Slot tokenSlot() {
            if (!this.object) {
                return Slot.VALUE;
            }
            if (this.expectingValue) {
                return Slot.VALUE;
            }
            if (this.expectingKey || !this.pendingKey.isBlank()) {
                return Slot.OBJECT_KEY;
            }
            return Slot.AFTER_VALUE;
        }

        private String childParentKey() {
            if (this.object && this.expectingValue && !this.pendingKey.isBlank()) {
                return this.pendingKey;
            }
            return this.parentKey;
        }

        private void acceptKey(String key) {
            this.pendingKey = key;
            this.expectingKey = false;
            this.expectingValue = false;
        }

        private void expectValue() {
            if (this.pendingKey.isBlank()) {
                return;
            }
            this.expectingValue = true;
            this.expectingKey = false;
        }

        private void consumeValue() {
            if (this.object) {
                this.lastKey = this.pendingKey;
                this.pendingKey = "";
                this.expectingValue = false;
                this.expectingKey = false;
            }
        }

        private void consumeComma() {
            if (this.object) {
                this.pendingKey = "";
                this.expectingKey = true;
                this.expectingValue = false;
            }
        }

        private String parentKey() {
            return this.parentKey;
        }

        private String pendingKey() {
            return this.pendingKey;
        }

        private String lastKey() {
            return this.lastKey;
        }
    }
}
