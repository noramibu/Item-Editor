package me.noramibu.itemeditor.ui.panel.specialdata;

import static me.noramibu.itemeditor.util.ItemEditorTypes.*;

import io.wispforest.owo.ui.component.UIComponents;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.VerticalAlignment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import me.noramibu.itemeditor.editor.EditorCategory;
import me.noramibu.itemeditor.editor.ItemEditorState;
import me.noramibu.itemeditor.editor.text.RichTextDocument;
import me.noramibu.itemeditor.ui.component.DyeColorSelectorSection;
import me.noramibu.itemeditor.ui.component.EditorSearchDialog;
import me.noramibu.itemeditor.ui.component.FilteredTextControls;
import me.noramibu.itemeditor.ui.component.StyledTextFieldSection;
import me.noramibu.itemeditor.ui.component.UiFactory;
import me.noramibu.itemeditor.util.ItemEditorCapabilities;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class SignSpecialDataSection {
    public static List<EditorSearchDialog.Target> searchTargets(SpecialDataPanelContext context) {
        var result = new ArrayList<>(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA, "special.sign.title", "sign", () -> {}, Field.values()));
        var sign = context.special().sign;
        for (var side : List.of(sign.front, sign.back)) {
            String title = side == sign.front ? "special.sign.front" : "special.sign.back";
            result.addAll(SpecialDataSearch.targets(context, EditorCategory.SPECIAL_DATA,
                    List.of(ItemEditorText.str("special.sign.title"), ItemEditorText.str(title)), SpecialDataSearch.scope("sign-side", side), () -> {},
                    SideField.values()));
            result.add(new EditorSearchDialog.Target(
                    List.of(SpecialDataSearch.categoryTitle(context, EditorCategory.SPECIAL_DATA), ItemEditorText.str("special.sign.title"),
                            ItemEditorText.str(title)),
                    title + " text " + EditorSearchDialog.english(title), () -> context.screen().revealSearchTarget(EditorCategory.SPECIAL_DATA,
                            new EditorSearchDialog.Location(SpecialDataSearch.scope("sign-side", side), "sign-text"))));
        }
        return result;
    }

    private static final int COMPACT_LAYOUT_WIDTH_THRESHOLD = 620;
    private static final int SIGN_COLOR_PICKER_WIDTH = 180;
    private static final int SIGN_EDITOR_VERTICAL_PADDING_BASE = 12;
    private static final int SIGN_EDITOR_RIGHT_PADDING = 6;
    private static final int SIGN_PREVIEW_SIZE_MIN = 84;
    private static final int SIGN_PREVIEW_SIZE_MAX = 180;
    private static final int SIGN_PREVIEW_HINT_WIDTH = 220;
    private static final int SIGN_LINE_NUMBER_WIDTH = 18;
    private static final int SIGN_LINE_NUMBER_TOP_OFFSET = 6;
    private static final int SIGN_LINE_SLOT_HEIGHT = 9;

    private static final int SIGN_LINE_COUNT = 4;

    private SignSpecialDataSection() {}

    public static boolean supports(ItemStack stack) {
        return ItemEditorCapabilities.supportsSignData(stack);
    }

    public static FlowLayout build(SpecialDataPanelContext context) {
        ItemEditorState.SignData signData = context.special().sign;
        FlowLayout section = UiFactory.section(ItemEditorText.tr("special.sign.title"), Component.empty());
        section.id("sign");
        section.child(UiFactory.checkbox(Field.WAXED.text(), signData.waxed, context.bindToggle(value -> signData.waxed = value)));
        var allowOpFeatures = UiFactory.checkbox(Field.ALLOW_OP_FEATURES.text(), signData.allowOpFeatures,
                context.bindToggle(value -> signData.allowOpFeatures = value));
        allowOpFeatures.tooltip(UiFactory.tooltipLines(ItemEditorText.tr("special.sign.allow_op_features_hint"), 320));
        section.child(allowOpFeatures);

        section.child(buildSignSideSection(context, ItemEditorText.tr("special.sign.front"), signData.front));
        section.child(buildSignSideSection(context, ItemEditorText.tr("special.sign.back"), signData.back));
        return section;
    }

    private static FlowLayout buildSignSideSection(SpecialDataPanelContext context, Component title, ItemEditorState.SignSideDraft sideDraft) {
        boolean compactLayout = isCompactLayout(context);
        ensureSignLineCount(sideDraft);

        FlowLayout card = UiFactory.subCard();
        card.id(SpecialDataSearch.scope("sign-side", sideDraft));
        card.child(UiFactory.title(title).shadow(false));
        card.child(DyeColorSelectorSection.build(context, SideField.COLOR.text(), Component.empty(), SideField.COLOR.text(), sideDraft.color,
                compactLayout ? -1 : SIGN_COLOR_PICKER_WIDTH, null, color -> sideDraft.color = color.name()));
        card.child(UiFactory.checkbox(SideField.GLOWING.text(), sideDraft.glowing, value -> context.mutateRefresh(() -> sideDraft.glowing = value)));

        SignPreviewWidgets preview = buildPreviewWidgets(context, sideDraft);
        AtomicBoolean normalizingDocument = new AtomicBoolean(false);
        AtomicReference<StyledTextFieldSection.BoundEditor> editorRef = new AtomicReference<>();
        StyledTextFieldSection.BoundEditor editorSection = StyledTextFieldSection.create(context.screen(), documentFromSideDraft(sideDraft), Sizing.fill(100),
                Sizing.fixed(signEditorHeight()), ItemEditorText.str("special.sign.placeholder"), StyledTextFieldSection.StylePreset.signContent(),
                ItemEditorText.str("special.sign.color_dialog"), ItemEditorText.str("special.sign.gradient_dialog"),
                SignSpecialDataSection::validateSignDocument, document -> {
                    if (normalizingDocument.get()) {
                        return;
                    }
                    RichTextDocument normalized = normalizeSignDocument(document);
                    if (normalized.logicalLineCount() != document.logicalLineCount()) {
                        StyledTextFieldSection.BoundEditor editor = editorRef.get();
                        if (editor != null) {
                            normalizingDocument.set(true);
                            editor.editor().setDocument(normalized);
                            normalizingDocument.set(false);
                        }
                    }
                    context.mutate(() -> {
                        applyDocumentToSideDraft(sideDraft, normalized);
                        double panelScrollOffset = context.screen().panelScrollOffset();
                        refreshPreview(preview, sideDraft);
                        context.screen().restorePanelScroll(panelScrollOffset);
                    });
                });
        editorSection.editor().id("sign-text");
        editorSection.editor().lineWrap(false);
        if (sideDraft.uiFiltered) {
            var original = context.screen().session().originalValue(state -> {
                var side = sideDraft == context.special().sign.front ? state.special.sign.front : state.special.sign.back;
                return side.filteredLines.isEmpty() ? null : List.copyOf(side.filteredLines);
            });
            FilteredTextControls.bind(context.screen(), editorSection.editor(), title, () -> sideDraft.filteredLines.isEmpty() ? null : sideDraft.filteredLines,
                    original, lines -> {
                        sideDraft.filteredLines.clear();
                        if (lines != null) sideDraft.filteredLines.addAll(lines);
                    });
        }
        boolean renderObjects = context.screen().session().state().uiRenderObjectsInSign;
        editorSection.editor().renderStructuredObjects(renderObjects);
        editorRef.set(editorSection);

        FlowLayout editorFrame = UiFactory.framedEditorCard();
        editorFrame.child(editorSection.toolbar());
        editorFrame.child(FilteredTextControls.mode(UiFactory.checkbox(SideField.RENDER_OBJECTS.text(), renderObjects, value -> context.mutateRefresh(() -> {
            context.screen().session().state().uiRenderObjectsInSign = value;
            editorSection.editor().renderStructuredObjects(value);
        })), sideDraft.uiFiltered, value -> {
            sideDraft.uiFiltered = value;
            context.screen().refreshCurrentPanel();
        }));
        FlowLayout editorRow = UiFactory.row();
        editorRow.horizontalSizing(Sizing.fill(100));
        editorRow.verticalAlignment(VerticalAlignment.TOP);
        editorRow.child(buildLineNumberGutter());
        editorRow.child(editorSection.editor().horizontalSizing(Sizing.fill(100)));
        FlowLayout editorStack = UiFactory.column();
        editorStack.gap(0);
        editorStack.padding(Insets.of(0, 0, 0, UiFactory.scaledPixels(SIGN_EDITOR_RIGHT_PADDING)));
        editorStack.child(editorRow);
        editorStack.child(UiFactory.horizontalScrollbarRow(editorSection.editor(), SIGN_LINE_NUMBER_WIDTH));
        editorFrame.child(editorStack);
        editorFrame.child(editorSection.validation());

        card.child(UiFactory.field(ItemEditorText.tr("special.sign.editor"), Component.empty(), editorFrame));
        card.child(preview.card());

        return card;
    }

    private static String validateSignDocument(RichTextDocument document) {
        int candidateLineCount = document.logicalLineCount();
        if (candidateLineCount <= SIGN_LINE_COUNT) {
            return null;
        }

        List<Component> lines = document.toLineComponents();
        for (int index = SIGN_LINE_COUNT; index < lines.size(); index++) {
            Component overflow = lines.get(index);
            if (!overflow.getString().isBlank()) {
                return ItemEditorText.str("special.sign.lines_limit", SIGN_LINE_COUNT);
            }
        }

        return null;
    }

    private static RichTextDocument normalizeSignDocument(RichTextDocument document) {
        List<Component> lines = document.toLineComponents();
        if (lines.size() >= SIGN_LINE_COUNT) {
            return RichTextDocument.fromLines(lines.subList(0, SIGN_LINE_COUNT));
        }
        List<Component> padded = new ArrayList<>(lines);
        while (padded.size() < SIGN_LINE_COUNT) {
            padded.add(Component.empty());
        }
        return RichTextDocument.fromLines(padded);
    }

    private static RichTextDocument documentFromSideDraft(ItemEditorState.SignSideDraft sideDraft) {
        ensureSignLineCount(sideDraft);
        List<Component> lines = new ArrayList<>(SIGN_LINE_COUNT);
        for (int index = 0; index < SIGN_LINE_COUNT; index++) {
            lines.add(TextComponentUtil.parseMarkup(Objects.toString(sideDraft.editingLines().get(index), "")));
        }
        return RichTextDocument.fromLines(lines);
    }

    private static void applyDocumentToSideDraft(ItemEditorState.SignSideDraft sideDraft, RichTextDocument document) {
        List<String> target = sideDraft.writableLines();
        target.clear();
        String serialized = TextComponentUtil.serializeEditorDocument(document);
        if (TextComponentUtil.containsStructuredToken(serialized)) {
            String[] lines = serialized.split("\n", -1);
            for (int index = 0; index < SIGN_LINE_COUNT; index++) {
                String line = index < lines.length ? lines[index] : "";
                target.add(TextComponentUtil.ensureLeadingWhiteForStructuredTokens(line));
            }
            return;
        }
        List<Component> lines = document.toLineComponents();
        for (int index = 0; index < SIGN_LINE_COUNT; index++) {
            Component lineComponent = index < lines.size() ? lines.get(index) : Component.empty();
            target.add(TextComponentUtil.toMarkup(lineComponent));
        }
    }

    private static SignPreviewWidgets buildPreviewWidgets(SpecialDataPanelContext context, ItemEditorState.SignSideDraft sideDraft) {
        int previewSize = UiFactory.responsiveSquareSize(context.panelWidthHint(), context.screen().editorContentHeightHint(), 0.13, 0.24,
                SIGN_PREVIEW_SIZE_MIN, SIGN_PREVIEW_SIZE_MAX);
        FlowLayout previewCard = UiFactory.subCard();
        previewCard.child(UiFactory.title(ItemEditorText.tr("screen.preview")).shadow(false));
        BlockState previewState = orientedPreviewState(previewBlock(context.originalStack()).defaultBlockState());
        SignBlockEntity previewEntity = (SignBlockEntity) Objects
                .requireNonNull(((EntityBlock) previewState.getBlock()).newBlockEntity(BlockPos.ZERO, previewState));
        var level = Minecraft.getInstance().level;
        if (level != null) {
            previewEntity.setLevel(level);
        }
        updatePreviewEntity(previewEntity, sideDraft);
        FlowLayout previewRow = UiFactory.row();
        previewRow.child(
                UIComponents.block(previewState, previewEntity).horizontalSizing(UiFactory.fixed(previewSize)).verticalSizing(UiFactory.fixed(previewSize)));
        previewRow.child(UiFactory.muted(ItemEditorText.tr("special.sign.preview_hint"), SIGN_PREVIEW_HINT_WIDTH));
        previewCard.child(previewRow);
        return new SignPreviewWidgets(previewCard, previewEntity);
    }

    private static BlockState orientedPreviewState(BlockState state) {
        if (state.hasProperty(BlockStateProperties.FACING)) {
            state = state.setValue(BlockStateProperties.FACING, Direction.SOUTH);
        }
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        }
        if (state.hasProperty(BlockStateProperties.ROTATION_16)) {
            state = state.setValue(BlockStateProperties.ROTATION_16, 8);
        }
        return state;
    }

    private static void refreshPreview(SignPreviewWidgets preview, ItemEditorState.SignSideDraft sideDraft) {
        ensureSignLineCount(sideDraft);
        updatePreviewEntity(preview.entity(), sideDraft);
    }

    private static void updatePreviewEntity(SignBlockEntity entity, ItemEditorState.SignSideDraft sideDraft) {
        if (entity.getLevel() == null) {
            return;
        }
        SignText text = buildSignText(sideDraft);
        entity.setText(text, SignTextSlot.FRONT);
        entity.setText(text, SignTextSlot.BACK);
    }

    private static SignText buildSignText(ItemEditorState.SignSideDraft sideDraft) {
        SignText.Mutable signText = SignText.EMPTY.asMutable().setColor(resolveSignColor(sideDraft.color)).setTextGlowing(sideDraft.glowing);
        for (int index = 0; index < SIGN_LINE_COUNT; index++) {
            String raw = Objects.toString(sideDraft.editingLines().get(index), "");
            signText.setLine(index, TextComponentUtil.parseMarkup(raw));
        }
        return signText.asImmutable();
    }

    private static DyeColor resolveSignColor(String colorName) {
        if (colorName == null || colorName.isBlank()) {
            return DyeColor.BLACK;
        }
        try {
            return DyeColor.valueOf(colorName);
        } catch (IllegalArgumentException ignored) {
            return DyeColor.BLACK;
        }
    }

    private static Block previewBlock(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem item && item.getBlock() instanceof SignBlock) {
            return item.getBlock();
        }
        return isHangingSign(stack) ? Blocks.OAK_WALL_HANGING_SIGN : Blocks.OAK_WALL_SIGN;
    }

    private static boolean isHangingSign(ItemStack stack) {
        if (stack.getItem() instanceof HangingSignItem) {
            return true;
        }
        TypedEntityData<BlockEntityType<?>> blockEntityData = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return blockEntityData != null && blockEntityData.type() == HANGING_SIGN;
    }

    private static void ensureSignLineCount(ItemEditorState.SignSideDraft sideDraft) {
        while (sideDraft.lines.size() < SIGN_LINE_COUNT) {
            sideDraft.lines.add("");
        }
        while (sideDraft.lines.size() > SIGN_LINE_COUNT) {
            sideDraft.lines.removeLast();
        }
    }

    private static boolean isCompactLayout(SpecialDataPanelContext context) {
        return context.isCompactPanel(COMPACT_LAYOUT_WIDTH_THRESHOLD);
    }

    private static FlowLayout buildLineNumberGutter() {
        FlowLayout gutter = UiFactory.column();
        gutter.horizontalSizing(UiFactory.fixed(SIGN_LINE_NUMBER_WIDTH));
        gutter.gap(0);
        for (int line = 1; line <= SIGN_LINE_COUNT; line++) {
            FlowLayout lineSlot = UiFactory.row();
            lineSlot.horizontalSizing(Sizing.fill(100));
            lineSlot.verticalSizing(UiFactory.fixed(SIGN_LINE_SLOT_HEIGHT));
            lineSlot.verticalAlignment(VerticalAlignment.TOP);
            lineSlot.child(UiFactory.muted(Component.literal(Integer.toString(line)), SIGN_LINE_NUMBER_WIDTH).shadow(false));
            gutter.child(lineSlot);
        }
        gutter.margins(Insets.top(UiFactory.scaledPixels(SIGN_LINE_NUMBER_TOP_OFFSET)));
        return gutter;
    }

    private static int signEditorHeight() {
        return (SIGN_LINE_COUNT * SIGN_LINE_SLOT_HEIGHT) + UiFactory.scaledPixels(SIGN_EDITOR_VERTICAL_PADDING_BASE);
    }

    private record SignPreviewWidgets(FlowLayout card, SignBlockEntity entity) {}

    private enum Field implements SpecialDataSearch.Field {
        WAXED("special.sign.waxed"), ALLOW_OP_FEATURES("special.sign.allow_op_features");

        private final String key;

        Field(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private enum SideField implements SpecialDataSearch.Field {
        COLOR("special.sign.color"), GLOWING("special.sign.glowing"), RENDER_OBJECTS("common.render_objects");

        private final String key;

        SideField(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }
}
