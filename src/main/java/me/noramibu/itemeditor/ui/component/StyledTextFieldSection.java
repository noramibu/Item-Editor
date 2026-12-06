package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Sizing;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import me.noramibu.itemeditor.editor.text.RichTextDocument;
import me.noramibu.itemeditor.editor.text.RichTextStyle;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;
import me.noramibu.itemeditor.util.ItemEditorText;

public final class StyledTextFieldSection {
    private static final int COMPACT_TOOLBAR_CONTENT_WIDTH_THRESHOLD = 560;
    private static final boolean DEFAULT_COMPACT_TOOLBAR = false;
    private static final int DEFAULT_TOOLBAR_WIDTH_HINT = -1;

    private StyledTextFieldSection() {}

    public static BoundEditor create(ItemEditorScreen screen, RichTextDocument initialDocument, Sizing width, Sizing height, String placeholder,
            StylePreset preset, String colorDialogTitle, String gradientDialogTitle, Function<RichTextDocument, String> validator,
            Consumer<RichTextDocument> onDocumentChanged) {
        return create(screen, initialDocument, width, height, placeholder, preset, colorDialogTitle, gradientDialogTitle, validator, onDocumentChanged,
                DEFAULT_COMPACT_TOOLBAR, DEFAULT_TOOLBAR_WIDTH_HINT);
    }

    public static BoundEditor create(ItemEditorScreen screen, RichTextDocument initialDocument, Sizing width, Sizing height, String placeholder,
            StylePreset preset, String colorDialogTitle, String gradientDialogTitle, Function<RichTextDocument, String> validator,
            Consumer<RichTextDocument> onDocumentChanged, boolean compactToolbar) {
        return create(screen, initialDocument, width, height, placeholder, preset, colorDialogTitle, gradientDialogTitle, validator, onDocumentChanged,
                compactToolbar, DEFAULT_TOOLBAR_WIDTH_HINT);
    }

    public static BoundEditor create(ItemEditorScreen screen, RichTextDocument initialDocument, Sizing width, Sizing height, String placeholder,
            StylePreset preset, String colorDialogTitle, String gradientDialogTitle, Function<RichTextDocument, String> validator,
            Consumer<RichTextDocument> onDocumentChanged, boolean compactToolbar, int toolbarWidthHint) {
        int effectiveToolbarWidthHint = toolbarWidthHint > 1 ? toolbarWidthHint : screen.editorContentWidthHint();
        boolean effectiveCompactToolbar = compactToolbar || effectiveToolbarWidthHint < UiFactory.scaledPixels(COMPACT_TOOLBAR_CONTENT_WIDTH_THRESHOLD);
        RichTextAreaComponent editor = new RichTextAreaComponent(width, height, initialDocument);
        editor.placeholder(placeholder);
        editor.displayCharCount(preset.displayCharCount());
        if (preset.defaultStyle() != null) {
            editor.defaultStyle(preset.defaultStyle());
        }
        editor.palette(preset.palettePrimary(), preset.paletteSecondary(), preset.paletteSelection(), preset.palettePlaceholder());
        editor.chrome(preset.chromeFill(), preset.chromeOutline());

        Integer initialColor = editor.initialStyle().color();
        AtomicInteger selectedColor = new AtomicInteger(initialColor == null ? preset.initialColor() : initialColor);
        LabelComponent validation = UiFactory.message("", 0xF2C26B);
        FlowLayout toolbar = RichTextToolbarUtil.buildToolbar(screen, editor, selectedColor, preset.actions(), colorDialogTitle, gradientDialogTitle,
                preset.includeColorPicker(), preset.includeGradient(), effectiveCompactToolbar, toolbarWidthHint);
        TextStylingController.bindValidatedDocument(editor, validation, validator, onDocumentChanged);
        editor.renderStructuredObjects(preset.renderStructuredObjectsByDefault());
        return new BoundEditor(editor, toolbar, validation);
    }

    public record StylePreset(RichTextStyle defaultStyle, boolean displayCharCount, int initialColor, int palettePrimary, int paletteSecondary,
            int paletteSelection, int palettePlaceholder, int chromeFill, int chromeOutline, List<RichTextToolbarUtil.ToolAction> actions,
            boolean includeColorPicker, boolean includeGradient, boolean renderStructuredObjectsByDefault) {
        public static StylePreset name() {
            return new StylePreset(null, true, 0xFFFFFF, 0xFFF2F5F8, 0x90768496, 0xC56E93FF, 0xFFF2F5F8, 0xD0111620, 0xFF42506A,
                    RichTextToolbarUtil.BASIC_ACTIONS, true, true, true);
        }

        public static StylePreset lore(int baseColor, RichTextStyle defaultStyle) {
            return new StylePreset(defaultStyle, true, baseColor, baseColor, 0x90786692, 0xCC8D7BFF, 0xFFF6EEFF, 0xD0121723, 0xFF4B5670,
                    RichTextToolbarUtil.BASIC_ACTIONS, true, true, true);
        }

        public static StylePreset bookPage() {
            return new StylePreset(null, false, 0x3D2D1F, 0x3D2D1F, 0x9076644E, 0xB99AB7FF, 0xFF3C2E22, 0xFFF3E6C8, 0xFFB29A72,
                    RichTextToolbarUtil.BOOK_OUTPUT_ACTIONS, true, true, true);
        }

        public static StylePreset writableBookPage() {
            return new StylePreset(RichTextStyle.EMPTY, false, 0x3D2D1F, 0x3D2D1F, 0x9076644E, 0xB99AB7FF, 0xFF3C2E22, 0xFFF3E6C8, 0xFFB29A72,
                    List.of(new RichTextToolbarUtil.ToolAction(ItemEditorText.tr("toolbar.cap"), RichTextToolbarUtil.tooltipFor("toolbar.cap"),
                            RichTextAreaComponent::capitalizeSelectionOrAll),
                            new RichTextToolbarUtil.ToolAction(ItemEditorText.tr("toolbar.low"), RichTextToolbarUtil.tooltipFor("toolbar.low"),
                                    RichTextAreaComponent::lowercaseSelectionOrAll),
                            new RichTextToolbarUtil.ToolAction(ItemEditorText.tr("common.reset"), RichTextToolbarUtil.tooltipFor("common.reset"),
                                    RichTextAreaComponent::clearFormatting)),
                    false, false, false);
        }

        public static StylePreset bookMetadata(boolean paletteOnly) {
            return new StylePreset(RichTextStyle.EMPTY, true, 0xFFFFFF, 0xFFF3F5F7, 0x90768496, 0xC56E93FF, 0xFFF2F5F8, 0xD0111620, 0xFF42506A,
                    RichTextToolbarUtil.BOOK_METADATA_ACTIONS, !paletteOnly, !paletteOnly, false);
        }

        public static StylePreset signContent() {
            return new StylePreset(RichTextStyle.EMPTY, true, 0xFFFFFF, 0xFFF3F5F7, 0x90768496, 0xC56E93FF, 0xFFF2F5F8, 0xD0111620, 0xFF42506A,
                    RichTextToolbarUtil.SIGN_OUTPUT_ACTIONS, true, true, true);
        }
    }

    public record BoundEditor(RichTextAreaComponent editor, FlowLayout toolbar, LabelComponent validation) {}
}
