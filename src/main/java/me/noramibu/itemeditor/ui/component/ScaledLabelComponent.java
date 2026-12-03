package me.noramibu.itemeditor.ui.component;

import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.core.OwoUIGraphics;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Size;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import org.joml.Matrix3x2fStack;

public final class ScaledLabelComponent extends LabelComponent {

    private float textScale = 1.0F;
    private int preferredMaxWidth = Integer.MAX_VALUE;

    public ScaledLabelComponent(Component text) {
        super(text);
    }

    public ScaledLabelComponent textScale(float scale) {
        this.textScale = Math.clamp(scale, 0.5F, 2.0F);
        this.notifyParentIfMounted();
        return this;
    }

    @Override
    public ScaledLabelComponent maxWidth(int maxWidth) {
        this.preferredMaxWidth = Math.max(1, maxWidth);
        super.maxWidth(this.preferredMaxWidth);
        return this;
    }

    @Override
    public void inflate(Size space) {
        this.maxWidth = boundedWrapWidth(space.width() - this.margins.get().horizontal(), this.preferredMaxWidth, this.textScale);
        super.inflate(space);
    }

    static int boundedWrapWidth(int available, int preferred, float scale) {
        return Math.clamp(preferred, 1, Math.max(1, (int) Math.floor(available / (double) scale)));
    }

    @Override
    protected int determineHorizontalContentSize(Sizing sizing) {
        return Math.max(1, (int) Math.ceil(super.determineHorizontalContentSize(sizing) * this.textScale));
    }

    @Override
    protected int determineVerticalContentSize(Sizing sizing) {
        return Math.max(1, (int) Math.ceil(super.determineVerticalContentSize(sizing) * this.textScale)) + 1;
    }

    @Override
    public void draw(OwoUIGraphics context, int mouseX, int mouseY, float partialTicks, float delta) {
        if (Math.abs(this.textScale - 1.0F) < 0.001F) {
            super.draw(context, mouseX, mouseY, partialTicks, delta);
            return;
        }

        Matrix3x2fStack matrices = context.pose();
        matrices.pushMatrix();
        matrices.translate(this.x(), this.y());
        matrices.scale(this.textScale, this.textScale);
        matrices.translate(-this.x(), -this.y());
        super.draw(context, mouseX, mouseY, partialTicks, delta);
        matrices.popMatrix();
    }

    @Override
    protected Style styleAt(int mouseX, int mouseY) {
        Style style = super.styleAt(mouseX, mouseY);
        return style == null ? Style.EMPTY : style;
    }

    @Override
    public void drawTooltip(OwoUIGraphics context, int mouseX, int mouseY, float partialTicks, float delta) {
        try {
            super.drawTooltip(context, mouseX, mouseY, partialTicks, delta);
        } catch (NullPointerException ignored) {
        }
    }
}
