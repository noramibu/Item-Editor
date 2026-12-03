package me.noramibu.itemeditor.storage;

import java.util.LinkedHashMap;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

final class StorageMemoryCache<K, V> extends AbstractMap<K, V> {
    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(32, 0.75F, true);
    private final int maxEntries;
    private final long maxBytes;
    private long retainedBytes;
    private final ToLongFunction<V> weigher;

    StorageMemoryCache(int maxEntries, long maxBytes) {
        this(maxEntries, maxBytes, value -> 512L);
    }

    StorageMemoryCache(int maxEntries, long maxBytes, ToLongFunction<V> weigher) {
        this.weigher = weigher;
        this.maxEntries = Math.max(1, maxEntries);
        this.maxBytes = Math.max(1L, maxBytes);
    }

    @Override
    public V get(Object key) {
        Entry<V> entry = this.entries.get(key);
        return entry == null ? null : entry.value();
    }

    @Override
    public V put(K key, V value) {
        V previous = this.get(key);
        this.put(key, value, this.weigher.applyAsLong(value));
        return previous;
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        Map<K, V> values = new LinkedHashMap<>();
        this.entries.forEach((key, entry) -> values.put(key, entry.value()));
        return Collections.unmodifiableMap(values).entrySet();
    }

    @Override
    public int size() {
        return this.entries.size();
    }

    void put(K key, V value, long estimatedBytes) {
        this.remove(key);
        long bytes = Math.max(1L, estimatedBytes);
        if (bytes > this.maxBytes) return;
        while (!this.entries.isEmpty() && (this.entries.size() >= this.maxEntries || bytes > this.maxBytes - this.retainedBytes)) {
            K eldest = this.entries.firstEntry().getKey();
            this.remove(eldest);
        }
        this.entries.put(key, new Entry<>(value, bytes));
        this.retainedBytes += bytes;
    }

    @Override
    public V remove(Object key) {
        Entry<V> removed = this.entries.remove(key);
        if (removed == null) return null;
        this.retainedBytes -= removed.bytes();
        return removed.value();
    }

    @Override
    public void clear() {
        this.entries.clear();
        this.retainedBytes = 0L;
    }

    static long budget(int maximumMiB) {
        return Math.max(1024L * 1024L, Math.min(maximumMiB * 1024L * 1024L, Runtime.getRuntime().maxMemory() / 128L));
    }

    static long itemBytes(long nbtBytes) {
        return 512L + Math.max(0L, nbtBytes) * 8L;
    }

    private record Entry<V>(V value, long bytes) {}
}
