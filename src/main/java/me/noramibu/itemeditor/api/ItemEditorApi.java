package me.noramibu.itemeditor.api;

import com.mojang.logging.LogUtils;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import me.noramibu.itemeditor.editor.ItemEditorSession;
import me.noramibu.itemeditor.editor.ItemEditorSessionOrigin;
import me.noramibu.itemeditor.service.ItemApplyService;
import me.noramibu.itemeditor.storage.VanillaStorageRegistries;
import me.noramibu.itemeditor.ui.screen.ItemEditorScreen;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

@Environment(EnvType.CLIENT)
public final class ItemEditorApi {
    private static final Logger LOGGER = LogUtils.getLogger();

    private ItemEditorApi() {}

    public static boolean open(ItemStack stack, Consumer<ItemStack> onSave) {
        if (stack == null || stack.isEmpty() || onSave == null) {
            return false;
        }
        ItemStack copy = stack.copy();
        return onClientThread(() -> openNow(copy, edited -> {
            onSave.accept(edited.copy());
            return ItemApplyService.ApplyResult.success("");
        }, -1));
    }

    public static boolean openPlayerInventorySlot(int inventorySlot) {
        return onClientThread(() -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player == null || inventorySlot < 0 || inventorySlot >= Inventory.INVENTORY_SIZE) {
                return false;
            }
            ItemStack original = minecraft.player.getInventory().getItem(inventorySlot).copy();
            if (original.isEmpty()) {
                return false;
            }
            return openNow(original, edited -> ItemApplyService.applyToSlot(minecraft, inventorySlot, edited, original), inventorySlot);
        });
    }

    private static boolean onClientThread(BooleanSupplier action) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.isSameThread()) {
            return action.getAsBoolean();
        }
        minecraft.execute(action::getAsBoolean);
        return true;
    }

    private static boolean openNow(ItemStack stack, Function<ItemStack, ItemApplyService.ApplyResult> saveHandler, int verificationSlot) {
        Minecraft minecraft = Minecraft.getInstance();
        var parent = minecraft.gui.screen();
        if (parent instanceof ItemEditorScreen) {
            return false;
        }
        ItemEditorSessionOrigin.External origin = new ItemEditorSessionOrigin.External(parent, saveHandler, verificationSlot);
        if (minecraft.level != null && minecraft.player != null) {
            minecraft.setScreenAndShow(new ItemEditorScreen(new ItemEditorSession(minecraft, stack, origin)));
        } else if (verificationSlot < 0 && minecraft.level == null) {
            VanillaStorageRegistries.load().whenCompleteAsync((registries, error) -> {
                if (error != null) {
                    LOGGER.warn("Could not load vanilla registries for the offline item editor", error);
                    return;
                }
                if (minecraft.level == null && minecraft.gui.screen() == parent) {
                    VanillaStorageRegistries.bindUninitializedItemComponents(registries);
                    var offline = VanillaStorageRegistries.preview(stack, registries);
                    minecraft.setScreenAndShow(new ItemEditorScreen(new ItemEditorSession(minecraft, offline, origin, registries)));
                }
            }, minecraft);
        } else {
            return false;
        }
        return true;
    }
}
