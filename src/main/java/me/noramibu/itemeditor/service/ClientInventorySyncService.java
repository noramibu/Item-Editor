package me.noramibu.itemeditor.service;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class ClientInventorySyncService {

    private ClientInventorySyncService() {}

    public static Map<Integer, ItemStack> snapshot(Minecraft minecraft) {
        Map<Integer, ItemStack> snapshot = new HashMap<>();
        if (minecraft == null || minecraft.player == null) {
            return snapshot;
        }
        Inventory inventory = minecraft.player.getInventory();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            snapshot.put(slot, inventory.getItem(slot).copy());
        }
        return snapshot;
    }

    public static void syncChangedSlots(Minecraft minecraft, Map<Integer, ItemStack> before) {
        if (minecraft == null || minecraft.player == null || before == null || before.isEmpty()) {
            return;
        }
        Inventory inventory = minecraft.player.getInventory();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            ItemStack oldStack = before.getOrDefault(slot, ItemStack.EMPTY);
            ItemStack newStack = inventory.getItem(slot);
            if (!ItemStack.matches(oldStack, newStack)) {
                syncSlot(minecraft, slot, newStack);
            }
        }
    }

    public static CompletableFuture<Boolean> syncChangedSlotsChecked(Minecraft minecraft, Map<Integer, ItemStack> before, Map<Integer, ItemStack> after) {
        if (minecraft == null || minecraft.player == null) return CompletableFuture.completedFuture(false);
        var player = minecraft.player;
        Map<Integer, ItemStack> originals = new HashMap<>();
        Map<Integer, ItemStack> replacements = new HashMap<>();
        for (var entry : after.entrySet()) {
            int slot = entry.getKey();
            ItemStack original = before.getOrDefault(slot, ItemStack.EMPTY);
            if (ItemStack.matches(original, entry.getValue())) continue;
            if (slot < 0 || slot >= Inventory.INVENTORY_SIZE || !ItemStack.matches(player.getInventory().getItem(slot), entry.getValue()))
                return CompletableFuture.completedFuture(false);
            originals.put(slot, original.copy());
            replacements.put(slot, entry.getValue().copy());
        }
        if (replacements.isEmpty()) return CompletableFuture.completedFuture(true);
        var server = minecraft.getSingleplayerServer();
        if (server != null) {
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            UUID playerId = player.getUUID();
            try {
                RegistryAccess clientRegistries = player.level().registryAccess();
                Map<Integer, CompoundTag> expectedTags = new HashMap<>();
                Map<Integer, CompoundTag> replacementTags = new HashMap<>();
                originals.forEach((slot, stack) -> expectedTags.put(slot, encodeTransferStack(stack, clientRegistries)));
                replacements.forEach((slot, stack) -> replacementTags.put(slot, encodeTransferStack(stack, clientRegistries)));
                server.execute(() -> {
                    ServerPlayer target = server.getPlayerList().getPlayer(playerId);
                    if (target == null) {
                        result.complete(false);
                        return;
                    }
                    Map<Integer, ItemStack> serverOriginals = new HashMap<>();
                    Map<Integer, ItemStack> serverReplacements = new HashMap<>();
                    boolean applying = false;
                    try {
                        RegistryAccess serverRegistries = target.level().registryAccess();
                        for (var entry : expectedTags.entrySet()) {
                            ItemStack actual = target.getInventory().getItem(entry.getKey()).copy();
                            if (!entry.getValue().equals(encodeTransferStack(actual, serverRegistries))) {
                                target.inventoryMenu.sendAllDataToRemote();
                                result.complete(false);
                                return;
                            }
                            serverOriginals.put(entry.getKey(), actual);
                            serverReplacements.put(entry.getKey(), decodeTransferStack(replacementTags.get(entry.getKey()), serverRegistries));
                        }
                        applying = true;
                        Map<Integer, ItemStack> appliedStacks = new HashMap<>();
                        serverReplacements.forEach((slot, stack) -> {
                            ItemStack applied = stack.copy();
                            target.getInventory().setItem(slot, applied);
                            appliedStacks.put(slot, applied);
                        });
                        appliedStacks.forEach((slot, applied) -> syncServerRemoteSlot(target, slot, applied));
                        target.inventoryMenu.broadcastChanges();
                        target.containerMenu.broadcastChanges();
                        result.complete(true);
                    } catch (RuntimeException failure) {
                        if (applying) {
                            serverOriginals.forEach((slot, stack) -> target.getInventory().setItem(slot, stack.copy()));
                            target.inventoryMenu.sendAllDataToRemote();
                            if (target.containerMenu != target.inventoryMenu) {
                                target.containerMenu.sendAllDataToRemote();
                            }
                        }
                        result.complete(false);
                    }
                });
            } catch (RuntimeException stopped) {
                result.complete(false);
            }
            return result;
        }
        if (!player.hasInfiniteMaterials() || minecraft.gameMode == null || minecraft.getConnection() == null) return CompletableFuture.completedFuture(false);
        for (ItemStack stack : replacements.values()) {
            if (!stack.isEmpty() && !minecraft.getConnection().isFeatureEnabled(stack.getItem().requiredFeatures()))
                return CompletableFuture.completedFuture(false);
        }
        List<Integer> sent = new java.util.ArrayList<>();
        try {
            for (var entry : replacements.entrySet()) {
                if (!syncSlot(minecraft, entry.getKey(), entry.getValue())) throw new IllegalStateException("Inventory sync unavailable.");
                sent.add(entry.getKey());
            }
            return CompletableFuture.completedFuture(true);
        } catch (RuntimeException failure) {
            for (int slot : sent) {
                try {
                    syncSlot(minecraft, slot, originals.get(slot));
                } catch (RuntimeException ignored) {
                }
            }
            return CompletableFuture.completedFuture(false);
        }
    }

    private static CompoundTag encodeTransferStack(ItemStack stack, RegistryAccess registries) {
        if (stack.isEmpty()) return new CompoundTag();
        Tag encoded = ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), stack).getOrThrow();
        if (!(encoded instanceof CompoundTag compound)) throw new IllegalStateException("Cannot encode inventory transfer.");
        return compound;
    }

    private static ItemStack decodeTransferStack(CompoundTag encoded, RegistryAccess registries) {
        return encoded.isEmpty() ? ItemStack.EMPTY : ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), encoded).getOrThrow();
    }

    public static boolean putInFreeSlot(Minecraft minecraft, ItemStack stack) {
        if (minecraft == null || minecraft.player == null || stack == null || stack.isEmpty()) {
            return false;
        }
        Inventory inventory = minecraft.player.getInventory();
        int slot = inventory.getFreeSlot();
        if (slot < 0 || slot >= Inventory.INVENTORY_SIZE) {
            return false;
        }
        ItemStack replacement = stack.copy();
        inventory.setItem(slot, replacement);
        if (syncSlot(minecraft, slot, replacement)) {
            return true;
        }
        inventory.setItem(slot, ItemStack.EMPTY);
        return false;
    }

    public static boolean dropStack(Minecraft minecraft, ItemStack stack) {
        if (minecraft == null || minecraft.player == null || stack == null || stack.isEmpty()) {
            return false;
        }
        ItemStack copy = stack.copy();
        var singleplayerServer = minecraft.getSingleplayerServer();
        if (singleplayerServer != null) {
            UUID playerId = minecraft.player.getUUID();
            singleplayerServer.execute(() -> {
                ServerPlayer serverPlayer = singleplayerServer.getPlayerList().getPlayer(playerId);
                if (serverPlayer != null) {
                    serverPlayer.drop(copy, true, Prediction.SERVER_ONLY);
                }
            });
            return true;
        }
        var connection = minecraft.getConnection();
        if (minecraft.gameMode == null || connection == null || !minecraft.player.hasInfiniteMaterials()
                || !connection.isFeatureEnabled(copy.getItem().requiredFeatures())) {
            return false;
        }
        connection.send(new ServerboundSetCreativeModeSlotPacket(-1, copy));
        minecraft.player.getDropSpamThrottler().increment();
        return true;
    }

    public static boolean syncSlot(Minecraft minecraft, int slot, ItemStack stack) {
        if (minecraft == null || minecraft.player == null || slot < 0 || slot >= Inventory.INVENTORY_SIZE) {
            return false;
        }
        ItemStack copy = stack == null ? ItemStack.EMPTY : stack.copy();
        var singleplayerServer = minecraft.getSingleplayerServer();
        if (singleplayerServer != null) {
            UUID playerId = minecraft.player.getUUID();
            singleplayerServer.execute(() -> {
                ServerPlayer serverPlayer = singleplayerServer.getPlayerList().getPlayer(playerId);
                if (serverPlayer == null) {
                    return;
                }
                ItemStack applied = copy.copy();
                serverPlayer.getInventory().setItem(slot, applied);
                syncServerRemoteSlot(serverPlayer, slot, applied);
                serverPlayer.inventoryMenu.broadcastChanges();
                serverPlayer.containerMenu.broadcastChanges();
            });
            return true;
        }
        if (minecraft.gameMode != null && minecraft.player.hasInfiniteMaterials()) {
            minecraft.gameMode.handleCreativeModeItemAdd(copy, slot < Inventory.getSelectionSize() ? Inventory.INVENTORY_SIZE + slot : slot);
            return true;
        }
        return false;
    }

    private static void syncServerRemoteSlot(ServerPlayer target, int slot, ItemStack applied) {
        target.inventoryMenu.findSlot(target.getInventory(), slot).ifPresent(menuSlot -> target.inventoryMenu.setRemoteSlot(menuSlot, applied.copy()));
        if (target.containerMenu != target.inventoryMenu) {
            target.containerMenu.findSlot(target.getInventory(), slot).ifPresent(menuSlot -> target.containerMenu.setRemoteSlot(menuSlot, applied.copy()));
        }
    }
}
