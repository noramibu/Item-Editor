package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Size;
import net.minecraft.network.chat.Component;

public final class ConfirmationDialog {

    private static final int DIALOG_WIDTH = 400;
    private static final int DIALOG_GAP = 8;
    private static final int COMPACT_BUTTON_WIDTH_THRESHOLD = 320;
    private static final int COMPACT_BUTTON_ROWS = 2;
    private static final int BUTTON_RESERVE_COMPACT_EXTRA = 22;
    private static final int HEADER_RESERVE_WITH_BODY = 88;
    private static final int BODY_SCROLL_HEIGHT = 150;
    private static final int BODY_SCROLL_MIN_HEIGHT = 72;
    private static final int BODY_TEXT_MARGIN = 32;
    private static final int BODY_TEXT_COLOR = 0xA9B5C0;
    private static final int FOOTER_BUTTON_MIN_WIDTH = 72;
    private static final int FOOTER_BUTTON_MAX_WIDTH = 140;
    private static final int FOOTER_BUTTON_WIDTH_DIVISOR = 4;

    private ConfirmationDialog() {}

    public static FlowLayout create(String title, String body, String confirmText, Runnable onConfirm, String cancelText, Runnable onCancel) {
        return create(title, Component.literal(body), confirmText, onConfirm, cancelText, onCancel);
    }

    public static FlowLayout create(String title, Component body, String confirmText, Runnable onConfirm, String cancelText, Runnable onCancel) {
        return create(title, body, Component.literal(confirmText), onConfirm, Component.literal(cancelText), onCancel);
    }

    public static FlowLayout create(String title, Component body, Component confirmText, Runnable onConfirm, Component cancelText, Runnable onCancel) {
        FlowLayout overlay = DialogUiUtil.overlay();
        int dialogWidth = DialogUiUtil.dialogWidth(DIALOG_WIDTH);
        boolean compactButtons = DialogUiUtil.compactButtons(dialogWidth, COMPACT_BUTTON_WIDTH_THRESHOLD);
        FlowLayout dialog = UiFactory.centeredCard(dialogWidth).gap(DIALOG_GAP);
        dialog.child(UiFactory.title(title));
        if (!body.getString().isBlank()) {
            int buttonReserve = DialogUiUtil.buttonRowReserve(compactButtons, COMPACT_BUTTON_ROWS, BUTTON_RESERVE_COMPACT_EXTRA);
            int headerReserve = UiFactory.scaledPixels(HEADER_RESERVE_WITH_BODY);
            int bodyHeight = DialogUiUtil.scrollContentHeight(BODY_SCROLL_HEIGHT, headerReserve + buttonReserve, BODY_SCROLL_MIN_HEIGHT);
            int bodyWidth = DialogUiUtil.dialogTextWidth(dialogWidth, BODY_TEXT_MARGIN);
            FlowLayout bodyContent = UiFactory.column();
            bodyContent.child(UiFactory.message(body, BODY_TEXT_COLOR).maxWidth(bodyWidth));
            bodyContent.inflate(Size.of(bodyWidth, bodyHeight));
            if (bodyContent.height() <= bodyHeight) {
                dialog.child(bodyContent);
            } else {
                dialog.child(DialogUiUtil.scrollCard(bodyContent, bodyHeight));
            }
        }

        FlowLayout buttonRow = DialogUiUtil.footerRowByDivisor(dialogWidth, compactButtons, FOOTER_BUTTON_MIN_WIDTH, FOOTER_BUTTON_MAX_WIDTH,
                FOOTER_BUTTON_WIDTH_DIVISOR, new DialogUiUtil.FooterAction(cancelText, button -> onCancel.run()),
                new DialogUiUtil.FooterAction(confirmText, button -> onConfirm.run()));

        dialog.child(buttonRow);
        overlay.child(dialog);
        return overlay;
    }
}
