package me.noramibu.itemeditor.storage;

import net.minecraft.client.Minecraft;

public final class StorageServices {

    private static State state;

    private StorageServices() {}

    public static synchronized void initialize(Minecraft minecraft) {
        if (state != null) {
            return;
        }
        StorageDataFoundation foundation = StorageDataFoundation.create(minecraft);
        foundation.initialize();
        state = new State(foundation, new SavedItemStorageService(foundation));
    }

    public static synchronized StorageDataFoundation foundation() {
        return initializedState().foundation();
    }

    public static synchronized SavedItemStorageService savedItems() {
        return initializedState().savedItems();
    }

    private static State initializedState() {
        if (state == null) {
            initialize(Minecraft.getInstance());
        }
        return state;
    }

    private record State(StorageDataFoundation foundation, SavedItemStorageService savedItems) {}
}
