package me.noramibu.itemeditor.ui.component;

import net.minecraft.client.Minecraft;

record GuiMousePosition(double screenX, double screenY) {

    private static final double LOCAL_COORDINATE_BIAS = 0.75d;

    static double currentX() {
        Minecraft minecraft = Minecraft.getInstance();
        var window = minecraft.getWindow();
        double scale = (double) window.getGuiScaledWidth() / window.getScreenWidth();
        return minecraft.mouseHandler.xpos() * scale;
    }

    static double currentY() {
        Minecraft minecraft = Minecraft.getInstance();
        var window = minecraft.getWindow();
        double scale = (double) window.getGuiScaledHeight() / window.getScreenHeight();
        return minecraft.mouseHandler.ypos() * scale;
    }

    static GuiMousePosition resolveEvent(double eventX, double eventY, int originX, int originY, HitTest hitTest) {
        double localX = originX + eventX;
        double localY = originY + eventY;
        boolean absoluteInside = hitTest.contains(eventX, eventY);
        boolean localInside = hitTest.contains(localX, localY);
        if (absoluteInside != localInside) {
            return absoluteInside ? new GuiMousePosition(eventX, eventY) : new GuiMousePosition(localX, localY);
        }

        double mouseX = currentX();
        double mouseY = currentY();
        double absoluteDistance = Math.abs(eventX - mouseX) + Math.abs(eventY - mouseY);
        double localDistance = Math.abs(localX - mouseX) + Math.abs(localY - mouseY);
        return localDistance + LOCAL_COORDINATE_BIAS < absoluteDistance ? new GuiMousePosition(localX, localY) : new GuiMousePosition(eventX, eventY);
    }

    @FunctionalInterface
    interface HitTest {
        boolean contains(double x, double y);
    }
}
