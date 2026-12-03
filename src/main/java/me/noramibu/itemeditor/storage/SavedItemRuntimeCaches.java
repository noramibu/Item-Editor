package me.noramibu.itemeditor.storage;

import java.util.HashMap;
import java.util.Map;

final class SavedItemRuntimeCaches {

    private final StorageMemoryCache<SavedChunkCodec.DecodeKey, StoredItem> decodedTagMemoCache;
    private final StorageMemoryCache<Object, CachedPage> hotPageCache;

    SavedItemRuntimeCaches(int decodeMemoSize, int hotPageSize) {
        this.decodedTagMemoCache = new StorageMemoryCache<>(decodeMemoSize, StorageMemoryCache.budget(16));
        this.hotPageCache = new StorageMemoryCache<>(hotPageSize, StorageMemoryCache.budget(16));
    }

    synchronized StoredItem memoizedItem(SavedChunkCodec.DecodeKey key) {
        StoredItem item = this.decodedTagMemoCache.get(key);
        return item == null ? null : item.copy();
    }

    synchronized void storeMemoizedItem(SavedChunkCodec.DecodeKey key, StoredItem item) {
        this.decodedTagMemoCache.put(key, item.copy(), StorageMemoryCache.itemBytes(key.itemTag().sizeInBytes()));
    }

    synchronized Map<String, StoredItem> hotPageItems(Object key, long signature) {
        CachedPage cached = this.hotPageCache.get(key);
        return cached == null || cached.entriesSignature() != signature ? null : copyItems(cached.items());
    }

    synchronized void putHotPage(Object key, long signature, Map<String, StoredItem> items, long estimatedBytes) {
        this.hotPageCache.put(key, new CachedPage(signature, copyItems(items)), estimatedBytes);
    }

    synchronized void invalidateHotPageCache() {
        this.hotPageCache.clear();
    }

    synchronized void invalidateDecodedItems() {
        this.decodedTagMemoCache.clear();
        this.hotPageCache.clear();
    }

    private static Map<String, StoredItem> copyItems(Map<String, StoredItem> source) {
        Map<String, StoredItem> copy = new HashMap<>();
        source.forEach((id, item) -> copy.put(id, item.copy()));
        return copy;
    }

    private record CachedPage(long entriesSignature, Map<String, StoredItem> items) {}
}
