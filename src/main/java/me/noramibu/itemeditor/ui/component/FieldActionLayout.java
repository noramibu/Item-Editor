package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Size;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.UIComponent;
import io.wispforest.owo.ui.core.VerticalAlignment;

public final class FieldActionLayout extends FlowLayout {
    private final UIComponent field;
    private final UIComponent actions;
    private final int minimumFieldWidth;
    private final int preferredActionWidth;

    public FieldActionLayout(UIComponent field, UIComponent actions, int minimumFieldWidth, int preferredActionWidth) {
        super(Sizing.fill(100), Sizing.content(), Algorithm.HORIZONTAL);
        this.field = field;
        this.actions = actions;
        this.minimumFieldWidth = Math.max(1, minimumFieldWidth);
        this.preferredActionWidth = Math.max(1, preferredActionWidth);
        gap(Math.max(1, UiFactory.scaleProfile().tightSpacing()));
        verticalAlignment(VerticalAlignment.CENTER);
        allowOverflow(false);
        child(field);
        child(actions);
    }

    @Override
    protected void applySizing() {
        super.applySizing();
        this.width = Math.clamp(this.width, 1, Math.max(1, this.space.width() - this.margins.get().horizontal()));
    }

    @Override
    public void layout(Size space) {
        Widths widths = widths(calculateChildSpace(space).width(), minimumFieldWidth, preferredActionWidth, gap());
        field.horizontalSizing(Sizing.fixed(widths.field()));
        actions.horizontalSizing(Sizing.fixed(widths.actions()));
        (widths.stacked() ? Algorithm.VERTICAL : Algorithm.HORIZONTAL).layout(this);
    }

    static Widths widths(int available, int minimumField, int preferredActions, int gap) {
        int width = Math.max(1, available);
        int actionWidth = Math.clamp(preferredActions, 1, width);
        boolean stacked = (long) Math.max(1, minimumField) + actionWidth + Math.max(0, gap) > width;
        return new Widths(stacked ? width : width - actionWidth - Math.max(0, gap), stacked ? width : actionWidth, stacked);
    }

    record Widths(int field, int actions, boolean stacked) {}
}
