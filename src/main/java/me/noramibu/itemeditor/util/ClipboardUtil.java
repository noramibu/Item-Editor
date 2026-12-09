package me.noramibu.itemeditor.util;

import com.mojang.logging.LogUtils;
import org.lwjgl.sdl.SDLClipboard;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

public final class ClipboardUtil {
    private static final Logger LOGGER = LogUtils.getLogger();

    private ClipboardUtil() {}

    public static boolean tryCopy(String text) {
        if (text.isEmpty()) return true;
        var utf8 = MemoryUtil.memUTF8(text, true);
        try {
            if (SDLClipboard.SDL_SetClipboardText(utf8)) return true;
            LOGGER.error("Failed to set clipboard: {}", SDLError.SDL_GetError());
            return false;
        } finally {
            MemoryUtil.memFree(utf8);
        }
    }
}
