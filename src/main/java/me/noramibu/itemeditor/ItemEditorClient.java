package me.noramibu.itemeditor;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import me.noramibu.itemeditor.client.command.StorageCommands;
import me.noramibu.itemeditor.client.input.ItemEditorKeybinds;
import me.noramibu.itemeditor.service.PostApplyVerificationService;
import me.noramibu.itemeditor.service.UsageReporter;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.ui.screen.StorageScreen;
import me.noramibu.itemeditor.util.RawAutocompleteUtil;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.minecraft.client.Minecraft;

public final class ItemEditorClient implements ClientModInitializer {

    public static final String MOD_ID = "itemeditor";

    @Override
    public void onInitializeClient() {
        StorageServices.initialize(Minecraft.getInstance());
        ItemEditorKeybinds.register();
        StorageCommands.register();
        PostApplyVerificationService.initialize();
        UsageReporter.initialize();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                var screen = client.gui.screen();
                CompletableFuture<Void> cursor = screen instanceof StorageScreen storageScreen
                        ? storageScreen.prepareForShutdown()
                        : CompletableFuture.completedFuture(null);
                cursor.thenCompose(ignored -> StorageServices.savedItems().enqueueShutdownTransfers())
                        .thenCompose(ignored -> StorageServices.savedItems().flushQueuedWritesAsync()).orTimeout(10, TimeUnit.SECONDS).join();
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(ItemEditorClient.class).error("Could not finish storage saves before shutdown", failure);
            }
        });
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> {
            RawAutocompleteUtil.invalidateSources();
            if (client) StorageServices.savedItems().invalidateDecodedItemCaches();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> invalidateConnectionCaches());
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> invalidateConnectionCaches());
    }

    private static void invalidateConnectionCaches() {
        RawAutocompleteUtil.invalidateSources();
        StorageServices.savedItems().invalidateDecodedItemCaches();
    }
}
