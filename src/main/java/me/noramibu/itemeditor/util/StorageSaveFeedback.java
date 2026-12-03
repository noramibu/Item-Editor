package me.noramibu.itemeditor.util;

import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StorageSaveFeedback {
    private static final Logger LOGGER = LoggerFactory.getLogger(StorageSaveFeedback.class);

    private StorageSaveFeedback() {}

    public static boolean run(Runnable save) {
        try {
            save.run();
            return true;
        } catch (AtomicFileUtil.JsonSaveException failure) {
            report(failure);
            return false;
        }
    }

    public static void report(AtomicFileUtil.JsonSaveException failure) {
        LOGGER.error("[Item Editor] Settings were not saved", failure);
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> SystemToast.addOrUpdate(minecraft.gui.toastManager(), SystemToast.SystemToastId.PACK_LOAD_FAILURE,
                Component.literal("Item Editor save failed"), Component.literal(failure.getMessage())));
    }
}
