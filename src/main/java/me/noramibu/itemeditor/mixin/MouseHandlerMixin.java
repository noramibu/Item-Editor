package me.noramibu.itemeditor.mixin;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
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
    private void itemeditor$importDroppedFiles(long window, List<String> files, CallbackInfo callback) {
        List<Path> paths = new ArrayList<>(files.size());
        for (String file : files) {
            try {
                paths.add(Path.of(file));
            } catch (InvalidPathException ignored) {
                return;
            }
        }
        ImportScreen.importDroppedFiles(this.minecraft, paths);
    }
}
