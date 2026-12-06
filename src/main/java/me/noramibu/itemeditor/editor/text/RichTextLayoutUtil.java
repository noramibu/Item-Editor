package me.noramibu.itemeditor.editor.text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

public final class RichTextLayoutUtil {
    private static final String TOKEN_PREFIX = "[ie:";
    private static final String TOKEN_CLICK_OPEN = "[ie:click:";
    private static final String TOKEN_CLICK_CLOSE = "[ie:/click]";
    private static final String TOKEN_HOVER_OPEN = "[ie:hover:";
    private static final String TOKEN_HOVER_CLOSE = "[ie:/hover]";
    private static final String OBJECT_LAYOUT_FALLBACK_TEXT = "■";
    private static final float OBJECT_LAYOUT_MIN_WIDTH = 8f;
    private static final float EVENT_TOKEN_WRAP_WIDTH = 0f;

    private RichTextLayoutUtil() {}

    public static List<LineLayout> layoutDocumentSource(RichTextDocument document, Font font, int maxWidth, boolean renderStructuredEvents,
            boolean renderStructuredObjects) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(font, "font");
        int wrapWidth = Math.max(1, maxWidth);
        String text = document.plainText();
        CodePointWidthMeasurer measure = (source, index) -> styledCodePointWidth(document, font, source, index);
        if (!renderStructuredEvents && !renderStructuredObjects) {
            return layoutLogicalLines(text, wrapWidth, document::sliceToComponent,
                    (source, start, end) -> buildRawUnitsWithStructuredTokenWrapCost(source, start, end, measure), false);
        }
        return layoutLogicalLines(text, wrapWidth,
                (start, end) -> renderedDocumentComponentForRange(document, start, end, renderStructuredEvents, renderStructuredObjects),
                (source, start, end) -> buildStructuredUnits(source, start, end, measure, font, renderStructuredEvents, renderStructuredObjects), false);
    }

    public static List<LineLayout> layoutBookDocument(RichTextDocument document, Font font, int maxWidth) {
        return layoutLogicalLines(document.plainText(), Math.max(1, maxWidth), (start, end) -> renderedBookDocumentForRange(document, start, end), (text, start,
                end) -> buildStructuredUnits(text, start, end, (source, index) -> styledCodePointWidth(document, font, source, index), font, true, true), true);
    }

    public static Component renderedBookDocumentForRange(RichTextDocument document, int start, int end) {
        if (!TextComponentUtil.containsStructuredToken(document.plainText().substring(start, end))) {
            return document.sliceToComponent(start, end);
        }
        return TextComponentUtil.parseMarkup(TextComponentUtil.serializeBookDocument(document.slice(start, end)));
    }

    public static int logicalCharacterCount(String sourceText) {
        if (sourceText == null || sourceText.isEmpty()) {
            return 0;
        }
        int logicalChars = 0;

        for (int cursor = 0; cursor < sourceText.length();) {
            int tokenLength = TextComponentUtil.renderableTokenLengthAt(sourceText, cursor);
            if (tokenLength > 0) {
                if (TextComponentUtil.objectTokenLengthAt(sourceText, cursor) > 0) {
                    logicalChars++;
                }
                cursor += tokenLength;
                continue;
            }

            int codePoint = sourceText.codePointAt(cursor);
            if (codePoint != '\n') {
                logicalChars += Character.charCount(codePoint);
            }
            cursor += Character.charCount(codePoint);
        }
        return logicalChars;
    }

    public static List<EventOverlayRange> eventOverlayRanges(String sourceText) {
        if (sourceText == null || sourceText.isEmpty()) {
            return List.of();
        }
        List<EventOverlayRange> ranges = new ArrayList<>();
        ArrayDeque<String> clickStack = new ArrayDeque<>();
        ArrayDeque<String> hoverStack = new ArrayDeque<>();
        int rangeStart = -1;
        String rangeToken = "";

        for (int cursor = 0; cursor < sourceText.length();) {
            int tokenLength = TextComponentUtil.structuredTokenLengthAt(sourceText, cursor);
            if (tokenLength > 0) {
                if (rangeStart >= 0 && cursor > rangeStart) {
                    ranges.add(new EventOverlayRange(rangeStart, cursor, rangeToken));
                    rangeStart = -1;
                }

                int tokenEnd = cursor + tokenLength;
                String token = sourceText.substring(cursor, tokenEnd);
                if (TOKEN_CLICK_CLOSE.equals(token)) {
                    if (clickStack.isEmpty()) {
                        return List.of();
                    }
                    clickStack.removeLast();
                } else if (TOKEN_HOVER_CLOSE.equals(token)) {
                    if (hoverStack.isEmpty()) {
                        return List.of();
                    }
                    hoverStack.removeLast();
                } else if (token.startsWith(TOKEN_CLICK_OPEN)) {
                    clickStack.addLast(token);
                } else if (token.startsWith(TOKEN_HOVER_OPEN)) {
                    hoverStack.addLast(token);
                }

                String active = hoverStack.peekLast();
                if (active == null) {
                    active = clickStack.peekLast();
                }
                if (active != null) {
                    rangeStart = tokenEnd;
                    rangeToken = active;
                } else {
                    rangeToken = "";
                }
                cursor = tokenEnd;
                continue;
            }

            if (sourceText.startsWith(TOKEN_PREFIX, cursor)) {
                if (rangeStart >= 0 && cursor > rangeStart) {
                    ranges.add(new EventOverlayRange(rangeStart, cursor, rangeToken));
                }
                clickStack.clear();
                hoverStack.clear();
                rangeStart = -1;
                rangeToken = "";
            }

            String active = hoverStack.peekLast();
            if (active == null) {
                active = clickStack.peekLast();
            }
            if (active != null) {
                if (rangeStart < 0) {
                    rangeStart = cursor;
                    rangeToken = active;
                } else if (!rangeToken.equals(active)) {
                    ranges.add(new EventOverlayRange(rangeStart, cursor, rangeToken));
                    rangeStart = cursor;
                    rangeToken = active;
                }
            } else if (rangeStart >= 0) {
                ranges.add(new EventOverlayRange(rangeStart, cursor, rangeToken));
                rangeStart = -1;
                rangeToken = "";
            }

            int codePoint = sourceText.codePointAt(cursor);
            cursor += Character.charCount(codePoint);
        }

        if (!clickStack.isEmpty() || !hoverStack.isEmpty()) {
            return List.of();
        }
        if (rangeStart >= 0 && rangeStart < sourceText.length()) {
            ranges.add(new EventOverlayRange(rangeStart, sourceText.length(), rangeToken));
        }
        return List.copyOf(ranges);
    }

    public static List<VisualSpan> selectionVisualSpans(String sourceText, LineLayout line, int selectionStart, int selectionEnd,
            boolean renderStructuredEvents, boolean renderStructuredObjects) {
        if (line == null || selectionEnd <= line.start() || selectionStart >= line.end()) {
            return List.of();
        }
        int start = Math.max(selectionStart, line.start());
        int end = Math.min(selectionEnd, line.end());
        if (end <= start) {
            return List.of();
        }

        List<VisualSpan> spans = new ArrayList<>();
        for (VisualUnit unit : visualUnits(sourceText, line, renderStructuredEvents, renderStructuredObjects)) {
            if (unit.hidden() || start >= unit.end() || end <= unit.start()) {
                continue;
            }
            addVisualSpan(spans, unit.startX(), unit.endX());
        }
        return List.copyOf(spans);
    }

    public static float caretVisualX(String sourceText, LineLayout line, int cursor, boolean renderStructuredEvents, boolean renderStructuredObjects) {
        if (line == null) {
            return 0f;
        }
        int clamped = Math.clamp(cursor, line.start(), line.end());
        for (VisualUnit unit : visualUnits(sourceText, line, renderStructuredEvents, renderStructuredObjects)) {
            if (clamped < unit.start() || clamped > unit.end()) {
                continue;
            }
            if (unit.hidden()) {
                return unit.startX();
            }
            if (unit.atomic() && clamped > unit.start() && clamped < unit.end()) {
                int midpoint = unit.start() + (unit.end() - unit.start()) / 2;
                return clamped <= midpoint ? unit.startX() : unit.endX();
            }
            return line.xForPosition(clamped);
        }
        return line.xForPosition(clamped);
    }

    public static int positionForVisualX(String sourceText, LineLayout line, double x, boolean renderStructuredEvents, boolean renderStructuredObjects) {
        if (line == null) {
            return 0;
        }
        List<VisualUnit> allUnits = visualUnits(sourceText, line, renderStructuredEvents, renderStructuredObjects);
        int firstVisibleIndex = 0;
        while (firstVisibleIndex < allUnits.size() && allUnits.get(firstVisibleIndex).hidden()) {
            firstVisibleIndex++;
        }
        if (firstVisibleIndex == allUnits.size()) {
            return x <= 0 ? line.start() : line.end();
        }
        if (x <= allUnits.get(firstVisibleIndex).startX()) {
            return visualBoundaryStart(allUnits, firstVisibleIndex);
        }
        int lastVisibleIndex = allUnits.size() - 1;
        while (allUnits.get(lastVisibleIndex).hidden()) {
            lastVisibleIndex--;
        }
        for (int visibleIndex = firstVisibleIndex; visibleIndex <= lastVisibleIndex; visibleIndex++) {
            VisualUnit unit = allUnits.get(visibleIndex);
            if (unit.hidden() || x > unit.endX()) {
                continue;
            }
            float midpoint = (unit.startX() + unit.endX()) * 0.5f;
            if (x < midpoint) {
                return unit.start();
            }
            return visibleIndex == lastVisibleIndex ? visualBoundaryEnd(allUnits, visibleIndex) : unit.end();
        }

        return visualBoundaryEnd(allUnits, lastVisibleIndex);
    }

    public static SourceRange wordRangeAtVisualPosition(String sourceText, LineLayout line, int cursor, boolean renderStructuredEvents,
            boolean renderStructuredObjects) {
        if (line == null) {
            return new SourceRange(0, 0);
        }
        List<VisualUnit> units = visualUnits(sourceText, line, renderStructuredEvents, renderStructuredObjects).stream().filter(unit -> !unit.hidden())
                .toList();
        if (units.isEmpty()) {
            return new SourceRange(line.start(), line.start());
        }

        int clamped = Math.clamp(cursor, line.start(), line.end());
        int selectedUnitIndex = -1;
        for (int index = 0; index < units.size(); index++) {
            VisualUnit unit = units.get(index);
            if ((clamped >= unit.start() && clamped < unit.end()) || (clamped == line.end() && index == units.size() - 1)) {
                selectedUnitIndex = index;
                break;
            }
        }
        if (selectedUnitIndex < 0) {
            selectedUnitIndex = nearestVisualUnitIndex(units, clamped);
        }

        VisualUnit selected = units.get(selectedUnitIndex);
        SourceRange selectedRange = new SourceRange(selected.start(), selected.end());
        if (selected.atomic()) {
            return selectedRange;
        }

        if (isWordBoundary(sourceText, selected)) {
            return selectedRange;
        }

        int startIndex = selectedUnitIndex;
        while (startIndex > 0) {
            VisualUnit previous = units.get(startIndex - 1);
            if (previous.atomic() || previous.end() != units.get(startIndex).start() || isWordBoundary(sourceText, previous)) {
                break;
            }
            startIndex--;
        }

        int endIndex = selectedUnitIndex;
        while (endIndex + 1 < units.size()) {
            VisualUnit next = units.get(endIndex + 1);
            if (next.atomic() || units.get(endIndex).end() != next.start() || isWordBoundary(sourceText, next)) {
                break;
            }
            endIndex++;
        }

        return new SourceRange(units.get(startIndex).start(), units.get(endIndex).end());
    }

    private static List<LineLayout> layoutLogicalLines(String text, int wrapWidth, LineComponentFactory componentFactory, LineUnitBuilder unitBuilder,
            boolean bookWrapping) {
        if (text.isEmpty()) {
            return List.of(emptyLine(0));
        }

        List<LineLayout> lines = new ArrayList<>();
        int cursor = 0;
        while (cursor < text.length()) {
            int newlineIndex = text.indexOf('\n', cursor);
            int logicalEnd = newlineIndex >= 0 ? newlineIndex : text.length();
            if (logicalEnd == cursor) {
                lines.add(emptyLine(cursor));
            } else {
                List<Unit> units = unitBuilder.build(text, cursor, logicalEnd);
                wrapUnitsIntoLines(units, wrapWidth, componentFactory, lines, text, bookWrapping);
            }

            if (newlineIndex >= 0) {
                cursor = newlineIndex + 1;
            } else {
                cursor = text.length();
            }
        }

        if (text.charAt(text.length() - 1) == '\n') {
            lines.add(emptyLine(text.length()));
        }
        return lines;
    }

    private static LineLayout emptyLine(int position) {
        return new LineLayout(position, position, Component.empty(), new int[]{position}, new float[]{0f});
    }

    private static void addRawUnits(String sourceText, int start, int end, CodePointWidthMeasurer codePointWidthMeasurer, List<Unit> units, float layoutScale,
            boolean allowWrapBreaks) {
        for (int index = start; index < end;) {
            index = addMeasuredUnit(sourceText, index, codePointWidthMeasurer, units, layoutScale, allowWrapBreaks);
        }
    }

    private static List<Unit> buildRawUnitsWithStructuredTokenWrapCost(String sourceText, int start, int end, CodePointWidthMeasurer codePointWidthMeasurer) {
        return buildUnitsWithStructuredTokenHandler(sourceText, start, end, codePointWidthMeasurer, (text, tokenStart, tokenEnd, measurer, units) -> {
            if (!isEventTokenTokenBody(text, tokenStart, tokenEnd)) {
                return tokenStart;
            }
            addRawUnits(text, tokenStart, tokenEnd, measurer, units, EVENT_TOKEN_WRAP_WIDTH, false);
            return tokenEnd;
        });
    }

    private static List<Unit> buildUnitsWithStructuredTokenHandler(String sourceText, int start, int end, CodePointWidthMeasurer codePointWidthMeasurer,
            StructuredTokenUnitHandler tokenHandler) {
        List<Unit> units = new ArrayList<>();
        for (int index = start; index < end;) {
            int tokenLength = TextComponentUtil.structuredTokenLengthAt(sourceText, index);
            if (tokenLength > 0 && index + tokenLength <= end) {
                int next = tokenHandler.append(sourceText, index, index + tokenLength, codePointWidthMeasurer, units);
                if (next > index) {
                    index = next;
                    continue;
                }
            }

            index = addMeasuredUnit(sourceText, index, codePointWidthMeasurer, units, 1f, true);
        }
        return units;
    }

    private static List<Unit> buildStructuredUnits(String sourceText, int start, int end, CodePointWidthMeasurer codePointWidthMeasurer, Font font,
            boolean renderStructuredEvents, boolean renderStructuredObjects) {
        return buildUnitsWithStructuredTokenHandler(sourceText, start, end, codePointWidthMeasurer, (text, tokenStart, tokenEnd, measurer, units) -> {
            int tokenLength = tokenEnd - tokenStart;
            boolean renderObject = renderStructuredObjects && TextComponentUtil.objectTokenLengthAt(text, tokenStart) > 0;
            boolean hideEvent = renderStructuredEvents && isEventTokenTokenBody(text, tokenStart, tokenEnd);
            if (!renderObject && !hideEvent) {
                addRawUnits(text, tokenStart, tokenEnd, measurer, units, 1f, true);
                return tokenEnd;
            }

            float width = renderObject ? Math.max(OBJECT_LAYOUT_MIN_WIDTH, objectTokenWidth(text, tokenStart, tokenLength, font)) : 0f;
            units.add(new Unit(tokenStart, tokenEnd, width, width, !hideEvent));
            return tokenEnd;
        });
    }

    private static int addMeasuredUnit(String sourceText, int index, CodePointWidthMeasurer codePointWidthMeasurer, List<Unit> units, float layoutScale,
            boolean allowWrapBreaks) {
        int codePoint = sourceText.codePointAt(index);
        int next = visualClusterEnd(sourceText, index);
        float width = 0f;
        for (int cursor = index; cursor < next;) {
            width += Math.max(0f, codePointWidthMeasurer.width(sourceText, cursor));
            cursor += Character.charCount(sourceText.codePointAt(cursor));
        }
        units.add(new Unit(index, next, width * layoutScale, width, allowWrapBreaks && isWrapBreak(codePoint)));
        return next;
    }

    private static int visualClusterEnd(String sourceText, int index) {
        int cursor = index + Character.charCount(sourceText.codePointAt(index));
        while (cursor < sourceText.length()) {
            int codePoint = sourceText.codePointAt(cursor);
            int type = Character.getType(codePoint);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK && type != Character.ENCLOSING_MARK
                    && (codePoint < 0xFE00 || codePoint > 0xFE0F) && (codePoint < 0xE0100 || codePoint > 0xE01EF)) {
                break;
            }
            cursor += Character.charCount(codePoint);
        }
        return cursor;
    }

    private static void wrapUnitsIntoLines(List<Unit> units, int wrapWidth, LineComponentFactory componentFactory, List<LineLayout> out, String source,
            boolean bookWrapping) {
        int unitStart = 0;
        while (unitStart < units.size()) {
            float width = 0f;
            int unitEndExclusive = unitStart;
            int lastBreakExclusive = -1;
            boolean hadWidth = false;

            while (unitEndExclusive < units.size()) {
                Unit unit = units.get(unitEndExclusive);
                if (bookWrapping && unit.end() == unit.start() + 1 && source.charAt(unit.start()) == ' ') {
                    lastBreakExclusive = unitEndExclusive + 1;
                }
                if ((bookWrapping ? hadWidth : unitEndExclusive > unitStart) && width + unit.layoutWidth() > wrapWidth) {
                    break;
                }
                width += unit.layoutWidth();
                hadWidth |= unit.layoutWidth() != 0f;
                unitEndExclusive++;
                if (!bookWrapping && unit.breakAfter()) {
                    lastBreakExclusive = unitEndExclusive;
                }
            }

            int lineEndExclusive = unitEndExclusive;
            if (unitEndExclusive < units.size() && lastBreakExclusive > unitStart) {
                lineEndExclusive = lastBreakExclusive;
            }

            int hiddenSeparator = bookWrapping && unitEndExclusive < units.size() && lastBreakExclusive > unitStart ? lastBreakExclusive - 1 : -1;
            if (bookWrapping) {
                while (lineEndExclusive < units.size() && units.get(lineEndExclusive).layoutWidth() == 0f) {
                    lineEndExclusive++;
                }
            }
            out.add(buildLineFromUnits(units, unitStart, lineEndExclusive, componentFactory, hiddenSeparator));
            int end = units.getLast().end();
            if (bookWrapping && hiddenSeparator >= 0 && lineEndExclusive == units.size() && end < source.length() && source.charAt(end) == '\n') {
                out.add(emptyLine(end));
            }
            unitStart = lineEndExclusive;
        }
    }

    private static LineLayout buildLineFromUnits(List<Unit> units, int unitStart, int unitEndExclusive, LineComponentFactory componentFactory,
            int hiddenSeparator) {
        Unit first = units.get(unitStart);
        Unit last = units.get(unitEndExclusive - 1);
        int start = first.start();
        int end = last.end();

        int[] positions = new int[(unitEndExclusive - unitStart) + 1];
        float[] boundaries = new float[(unitEndExclusive - unitStart) + 1];
        positions[0] = start;

        float width = 0f;
        int outputIndex = 1;
        for (int unitIndex = unitStart; unitIndex < unitEndExclusive; unitIndex++) {
            Unit unit = units.get(unitIndex);
            if (unitIndex != hiddenSeparator) width += unit.visualWidth();
            positions[outputIndex] = unit.end();
            boundaries[outputIndex] = width;
            outputIndex++;
        }

        return new LineLayout(start, end, componentFactory.component(start, hiddenSeparator >= 0 ? units.get(hiddenSeparator).start() : end), positions,
                boundaries);
    }

    private static boolean isEventTokenTokenBody(String sourceText, int tokenStart, int tokenEndExclusive) {
        if (tokenEndExclusive - tokenStart <= TOKEN_PREFIX.length() + 1) {
            return false;
        }
        String token = sourceText.substring(tokenStart + TOKEN_PREFIX.length(), tokenEndExclusive - 1);
        return token.equals("/click") || token.equals("/hover") || token.startsWith("click:") || token.startsWith("hover:");
    }

    private static Component renderedComponentForRange(String sourceText, int start, int end, boolean renderStructuredEvents, boolean renderStructuredObjects) {
        String range = sourceText.substring(start, end);
        if (!renderStructuredEvents && !renderStructuredObjects) {
            return Component.literal(range);
        }
        String prefix = legacyFormattingPrefixBefore(sourceText, start);
        return TextComponentUtil.parseMarkup(prefix + range, renderStructuredEvents, renderStructuredObjects);
    }

    public static Component renderedDocumentComponentForRange(RichTextDocument document, int start, int end, boolean renderStructuredEvents,
            boolean renderStructuredObjects) {
        String sourceText = document.plainText();
        MutableComponent root = Component.empty();
        int firstSegment = document.segmentIndexAt(start);
        int offset = document.segmentStart(firstSegment);
        List<RichTextDocument.Segment> segments = document.segments();
        for (int index = firstSegment; index < segments.size(); index++) {
            RichTextDocument.Segment segment = segments.get(index);
            int segmentStart = offset;
            int segmentEnd = offset + segment.text().length();
            int overlapStart = Math.max(start, segmentStart);
            int overlapEnd = Math.min(end, segmentEnd);
            if (overlapStart < overlapEnd) {
                Component parsed = renderedComponentForRange(sourceText, overlapStart, overlapEnd, renderStructuredEvents, renderStructuredObjects);
                root.append(copyWithBaseStyle(parsed, segment.style().toStyle()));
            }
            offset = segmentEnd;
            if (offset >= end) {
                break;
            }
        }
        return root;
    }

    private static MutableComponent copyWithBaseStyle(Component component, Style parentStyle) {
        Style effectiveStyle = component.getStyle().applyTo(parentStyle);
        MutableComponent copy = MutableComponent.create(component.getContents()).withStyle(effectiveStyle);
        for (Component sibling : component.getSiblings()) {
            copy.append(copyWithBaseStyle(sibling, effectiveStyle));
        }
        return copy;
    }

    private static String legacyFormattingPrefixBefore(String text, int offset) {
        if (offset == 0) {
            return "";
        }
        int lineStart = text.lastIndexOf('\n', offset - 1) + 1;
        StringBuilder activeCodes = new StringBuilder();
        for (int index = lineStart; index < offset; index++) {
            int length = TextComponentUtil.formattingCodeLengthAt(text, index, offset, true);
            if (length <= 0) continue;
            char code = text.charAt(index + 1);
            if (code != text.charAt(index)) {
                if (code == '#' || code == 'x' || code == 'X' || TextComponentUtil.isLegacyColorOrReset(code)) activeCodes.setLength(0);
                activeCodes.append(text, index, index + length);
            }
            index += length - 1;
        }
        return activeCodes.toString();
    }

    private static boolean isWrapBreak(int codePoint) {
        if (Character.isWhitespace(codePoint)) {
            return true;
        }
        return switch (codePoint) {
            case ',', ';', ':', ']', '}', ')', '/', '\\', '-', '_' -> true;
            default -> false;
        };
    }

    private static float styledCodePointWidth(RichTextDocument document, Font font, String sourceText, int index) {
        int codePoint = sourceText.codePointAt(index);
        RichTextStyle style = document.segments().get(document.segmentIndexAt(index)).style();
        if (RichTextStyle.EMPTY.equals(style)) {
            return font.getSplitter().stringWidth(Character.toString(codePoint));
        }
        return font.getSplitter().stringWidth(Component.literal(Character.toString(codePoint)).withStyle(style.toStyle()));
    }

    private static float objectTokenWidth(String fullText, int tokenStart, int tokenLength, Font font) {
        float fallback = Math.max(OBJECT_LAYOUT_MIN_WIDTH, font.width(OBJECT_LAYOUT_FALLBACK_TEXT));
        try {
            String tokenMarkup = fullText.substring(tokenStart, tokenStart + tokenLength);
            int measuredWidth = font.width(TextComponentUtil.parseMarkup(tokenMarkup));
            return measuredWidth > 0 ? measuredWidth : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static List<VisualUnit> visualUnits(String sourceText, LineLayout line, boolean renderStructuredEvents, boolean renderStructuredObjects) {
        if (line.end() <= line.start()) {
            return List.of();
        }
        String text = sourceText == null ? "" : sourceText;
        if (text.isEmpty()) {
            return List.of();
        }
        int lineStart = Math.clamp(line.start(), 0, text.length());
        int lineEnd = Math.clamp(line.end(), lineStart, text.length());
        List<VisualUnit> units = new ArrayList<>();

        for (int cursor = lineStart; cursor < lineEnd;) {
            int tokenLength = renderStructuredEvents || renderStructuredObjects ? TextComponentUtil.structuredTokenLengthAt(text, cursor) : -1;
            if (tokenLength > 0 && cursor + tokenLength <= lineEnd) {
                int tokenEnd = cursor + tokenLength;
                if (renderStructuredEvents && isEventTokenTokenBody(text, cursor, tokenEnd)) {
                    units.add(new VisualUnit(cursor, tokenEnd, line.xForPosition(cursor), line.xForPosition(tokenEnd), true, false));
                    cursor = tokenEnd;
                    continue;
                }
                if (renderStructuredObjects && TextComponentUtil.objectTokenLengthAt(text, cursor) > 0) {
                    units.add(new VisualUnit(cursor, tokenEnd, line.xForPosition(cursor), line.xForPosition(tokenEnd), false, true));
                    cursor = tokenEnd;
                    continue;
                }
            }

            int codePointLength = Character.charCount(text.codePointAt(cursor));
            int next = Math.min(visualClusterEnd(text, cursor), lineEnd);
            units.add(new VisualUnit(cursor, next, line.xForPosition(cursor), line.xForPosition(next), false, next > cursor + codePointLength));
            cursor = next;
        }
        return units;
    }

    private static void addVisualSpan(List<VisualSpan> spans, float left, float right) {
        if (right <= left) {
            return;
        }
        if (!spans.isEmpty()) {
            VisualSpan previous = spans.getLast();
            if (Math.abs(previous.endX() - left) < 0.001f) {
                spans.set(spans.size() - 1, new VisualSpan(previous.startX(), right));
                return;
            }
        }
        spans.add(new VisualSpan(left, right));
    }

    private static int nearestVisualUnitIndex(List<VisualUnit> units, int cursor) {
        int nearest = 0;
        int nearestDistance = Integer.MAX_VALUE;
        for (int index = 0; index < units.size(); index++) {
            VisualUnit unit = units.get(index);
            int distance;
            if (cursor < unit.start()) {
                distance = unit.start() - cursor;
            } else if (cursor > unit.end()) {
                distance = cursor - unit.end();
            } else {
                return index;
            }
            if (distance < nearestDistance) {
                nearest = index;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    private static boolean isWordBoundary(String sourceText, VisualUnit unit) {
        int codePoint = sourceText.codePointAt(unit.start());
        return !Character.isLetterOrDigit(codePoint) && codePoint != '_' && codePoint != '-' && codePoint != ':' && codePoint != '/' && codePoint != '.';
    }

    private static int visualBoundaryStart(List<VisualUnit> units, int visibleIndex) {
        int start = units.get(visibleIndex).start();
        for (int index = visibleIndex - 1; index >= 0; index--) {
            VisualUnit previous = units.get(index);
            if (!previous.hidden() || previous.end() != start) {
                break;
            }
            start = previous.start();
        }
        return start;
    }

    private static int visualBoundaryEnd(List<VisualUnit> units, int visibleIndex) {
        int end = units.get(visibleIndex).end();
        for (int index = visibleIndex + 1; index < units.size(); index++) {
            VisualUnit next = units.get(index);
            if (!next.hidden() || next.start() != end) {
                break;
            }
            end = next.end();
        }
        return end;
    }

    private record Unit(int start, int end, float layoutWidth, float visualWidth, boolean breakAfter) {}

    private record VisualUnit(int start, int end, float startX, float endX, boolean hidden, boolean atomic) {}

    public record VisualSpan(float startX, float endX) {}

    public record SourceRange(int start, int end) {}

    public record LineLayout(int start, int end, Component component, int[] positions, float[] boundaries) {

        public float xForPosition(int position) {
            if (position <= this.start) {
                return 0f;
            }

            for (int index = 1; index < this.positions.length; index++) {
                if (position <= this.positions[index]) {
                    return this.boundaries[index];
                }
            }

            return this.boundaries[this.boundaries.length - 1];
        }
    }

    public record EventOverlayRange(int start, int end, String openToken) {}

    @FunctionalInterface
    private interface CodePointWidthMeasurer {
        float width(String sourceText, int index);
    }

    @FunctionalInterface
    private interface LineComponentFactory {
        Component component(int start, int end);
    }

    @FunctionalInterface
    private interface LineUnitBuilder {
        List<Unit> build(String sourceText, int start, int end);
    }

    @FunctionalInterface
    private interface StructuredTokenUnitHandler {
        int append(String sourceText, int tokenStart, int tokenEnd, CodePointWidthMeasurer codePointWidthMeasurer, List<Unit> units);
    }
}
