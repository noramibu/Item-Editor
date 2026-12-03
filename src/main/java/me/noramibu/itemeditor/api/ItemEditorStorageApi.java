package me.noramibu.itemeditor.api;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import me.noramibu.itemeditor.storage.SavedItemStorageService;
import me.noramibu.itemeditor.storage.StorageServices;
import me.noramibu.itemeditor.storage.StorageSortMode;
import me.noramibu.itemeditor.ui.screen.StorageScreen;
import me.noramibu.itemeditor.ui.screen.StorageScreenMode;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;

@Environment(EnvType.CLIENT)
public final class ItemEditorStorageApi {

    private ItemEditorStorageApi() {}

    public static CompletableFuture<Boolean> openStorageItem(String itemId) {
        return openStorage(() -> storage().findItemLocationAsync(itemId));
    }

    public static CompletableFuture<Boolean> openStorageSlot(String pageId, int slot) {
        return openStorage(() -> storage().findSlotLocationAsync(pageId, slot));
    }

    private static CompletableFuture<Boolean> openStorage(Supplier<CompletableFuture<Optional<SavedItemStorageService.ItemLocation>>> lookup) {
        Minecraft minecraft = Minecraft.getInstance();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        minecraft.execute(() -> {
            if (minecraft.player == null || minecraft.level == null) {
                result.complete(false);
                return;
            }
            var previous = minecraft.gui.screen();
            var level = minecraft.level;
            try {
                lookup.get().whenComplete((location, failure) -> minecraft.execute(() -> {
                    if (failure != null) {
                        result.completeExceptionally(failure);
                    } else if (location.isEmpty() || minecraft.player == null || minecraft.level != level || minecraft.gui.screen() != previous) {
                        result.complete(false);
                    } else {
                        try {
                            var target = location.get();
                            minecraft.setScreenAndShow(
                                    new StorageScreen(target.pageNumber(), "", StorageSortMode.REGULAR, StorageScreenMode.COPY_IMPORT, previous, null)
                                            .highlightItem(target.itemId()));
                            result.complete(true);
                        } catch (RuntimeException exception) {
                            result.completeExceptionally(exception);
                        }
                    }
                }));
            } catch (RuntimeException exception) {
                result.completeExceptionally(exception);
            }
        });
        return result;
    }

    public static CompletableFuture<List<StoragePage>> listPages() {
        return searchPages("");
    }

    public static CompletableFuture<StoragePage> createPage(String name) {
        return storage().enqueueCreatePage(name).thenApply(ItemEditorStorageApi::page);
    }

    public static CompletableFuture<ItemStack> getItem(String pageId, int slot) {
        return storage().loadItemAtAsync(pageId, slot, registryAccess());
    }

    public static CompletableFuture<Boolean> addItem(String pageId, int slot, ItemStack stack) {
        return storage().enqueueAddItem(pageId, slot, stack, registryAccess());
    }

    public static CompletableFuture<StoreResult> addToFirstEmptySlot(String pageId, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return CompletableFuture.completedFuture(new StoreResult(Status.INVALID_ITEM, -1));
        }
        return storage().enqueueAddToFirstEmptySlot(pageId, stack, registryAccess()).thenApply(result -> {
            if (result.isEmpty()) {
                return new StoreResult(Status.PAGE_NOT_FOUND, -1);
            }
            int slot = result.getAsInt();
            return slot < 0 ? new StoreResult(Status.PAGE_FULL, -1) : new StoreResult(Status.SAVED, slot);
        });
    }

    public static CompletableFuture<Boolean> deletePage(String pageId) {
        return storage().enqueueDeletePage(pageId);
    }

    public static CompletableFuture<Integer> firstEmptySlot(String pageId) {
        return storage().firstEmptySlotAsync(pageId);
    }

    public static CompletableFuture<Optional<StoragePage>> findPageByNumber(int pageNumber) {
        return storage().findPageByNumberAsync(pageNumber).thenApply(page -> page.map(ItemEditorStorageApi::summary));
    }

    public static CompletableFuture<Optional<StoragePage>> findPageById(String pageId) {
        return storage().findPageByIdAsync(pageId).thenApply(page -> page.map(ItemEditorStorageApi::summary));
    }

    public static CompletableFuture<List<StoragePage>> searchPages(String query) {
        return storage().searchPagesAsync(query).thenApply(pages -> pages.stream().map(ItemEditorStorageApi::summary).toList());
    }

    private static SavedItemStorageService storage() {
        return StorageServices.savedItems();
    }

    public static CompletableFuture<Optional<DuplicateMatch>> findDuplicate(ItemStack stack) {
        return storage().findDuplicateItemAsync(stack, registryAccess()).thenApply(match -> match.map(ItemEditorStorageApi::duplicate));
    }

    public static CompletableFuture<UniqueStoreResult> addIfAbsent(String pageId, ItemStack stack) {
        return storage().enqueueAddIfAbsent(pageId, stack, registryAccess())
                .thenApply(result -> new UniqueStoreResult(UniqueStoreStatus.valueOf(result.status().name()), result.slot(),
                        Optional.ofNullable(result.duplicate()).map(ItemEditorStorageApi::duplicate)));
    }

    private static DuplicateMatch duplicate(SavedItemStorageService.DuplicateItem match) {
        return new DuplicateMatch(match.pageId(), match.pageNumber(), match.slot(), match.itemId());
    }

    public record DuplicateMatch(String pageId, int pageNumber, int slot, String itemId) {}

    public enum UniqueStoreStatus {
        SAVED, DUPLICATE, PAGE_NOT_FOUND, PAGE_FULL, INVALID_ITEM
    }

    public record UniqueStoreResult(UniqueStoreStatus status, int slot, Optional<DuplicateMatch> duplicate) {}

    private static RegistryAccess registryAccess() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? RegistryAccess.EMPTY : minecraft.level.registryAccess();
    }

    private static StoragePage page(SavedItemStorageService.PageInfo page) {
        return new StoragePage(page.id(), page.pageNumber(), page.name(), page.namePlain(), page.itemCount());
    }

    private static StoragePage summary(SavedItemStorageService.PageSummary page) {
        return new StoragePage(page.id(), page.pageNumber(), page.name(), page.namePlain(), page.itemCount());
    }

    public record StoragePage(String id, int number, String name, String plainName, int itemCount) {}

    public record StoreResult(Status status, int slot) {}

    public enum Status {
        SAVED, PAGE_NOT_FOUND, PAGE_FULL, INVALID_ITEM
    }
}
