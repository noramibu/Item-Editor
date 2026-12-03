package me.noramibu.itemeditor.util;

import java.util.LinkedHashMap;
import java.util.Map;

public final class LruCacheUtil {
    private LruCacheUtil() {}

    public static <K, V> Map<K, V> create(int initialCapacity, int maxSize) {
        int limit = Math.max(1, maxSize);
        return new LinkedHashMap<>(initialCapacity, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return this.size() > limit;
            }
        };
    }
}
