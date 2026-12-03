package me.noramibu.itemeditor.mixin;

import java.nio.file.Path;
import java.util.List;
import me.noramibu.itemeditor.ui.screen.ImportScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "onDrop", at = @At("TAIL"))
    private void itemeditor$importDroppedFiles(long window, List<Path> files, int invalidPaths, CallbackInfo callback) {
        if (invalidPaths == 0) ImportScreen.importDroppedFiles(this.minecraft, files);
    }
}
