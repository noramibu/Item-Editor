package me.noramibu.itemeditor.ui.component.raw;

public final class RawGutterMetrics {
    public static final int PADDING = 2;
    private static final int MIN_WIDTH = 24;
    private static final int FOLD_MARKER_WIDTH = 8;
    private static final int MARKER_TEXT_PADDING = 2;
    private static final int FOLD_GAP = 1;
    private static final int LINE_RIGHT_INSET = 2;

    private RawGutterMetrics() {}

    public static Metrics calculate(RawEditorTextMeasurer measurer, int lineCount) {
        int markerTextWidth = Math.max(measurer.textWidth("+"), measurer.textWidth("-"));
        int foldMarkerWidth = Math.max(FOLD_MARKER_WIDTH, markerTextWidth + MARKER_TEXT_PADDING * 2);
        int digits = Integer.toString(Math.max(1, lineCount)).length();
        String sample = "0".repeat(Math.max(2, digits));
        int lineNumberWidth = measurer.textWidth(sample);
        int numberLeftOffset = PADDING + foldMarkerWidth + FOLD_GAP + 1;
        int gutterWidth = Math.max(MIN_WIDTH, numberLeftOffset + lineNumberWidth + LINE_RIGHT_INSET);
        return new Metrics(gutterWidth, foldMarkerWidth, numberLeftOffset);
    }

    public static int centeredMarkerTextOffset(RawEditorTextMeasurer measurer, String marker, int foldMarkerWidth) {
        int textWidth = measurer.textWidth(marker);
        return Math.max(1, (foldMarkerWidth - textWidth) / 2);
    }

    public record Metrics(int gutterWidth, int foldMarkerWidth, int numberLeftOffset) {}
}
