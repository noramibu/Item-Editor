package me.noramibu.itemeditor.storage.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;
import me.noramibu.itemeditor.storage.StorageSortMode;
import me.noramibu.itemeditor.storage.model.SavedIndexItemEntry;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery.NumericFilter;

public final class StorageSearchEngine {

    private StorageSearchEngine() {}

    public static List<SavedIndexItemEntry> filterAndSortReferences(List<SavedIndexItemEntry> source, StorageSearchQuery query, StorageSortMode sortMode,
            boolean reverseSort, long now) {
        List<SavedIndexItemEntry> matches = new ArrayList<>();
        for (SavedIndexItemEntry entry : source) {
            if (entry != null && matchesQuery(entry, query, now)) {
                matches.add(entry);
            }
        }
        matches.sort(bySortMode(sortMode, reverseSort));
        return matches;
    }

    public static Comparator<SavedIndexItemEntry> bySortMode(StorageSortMode mode, boolean reverseSort) {
        StorageSortMode sortMode = mode == null ? StorageSortMode.SAVED_AT_DESC : mode;
        Comparator<SavedIndexItemEntry> comparator = switch (sortMode) {
            case REGULAR ->
                Comparator.comparingInt((SavedIndexItemEntry entry) -> Math.max(1, entry.page)).thenComparingInt(entry -> Math.max(0, entry.slotInPage));
            case NAME_ASC -> Comparator.comparing((SavedIndexItemEntry entry) -> safeLower(entry.customNamePlain)).thenComparingLong(entry -> -entry.savedAt);
            case AMOUNT_DESC -> byDescendingNumber(entry -> Math.max(1, entry == null ? 1 : entry.stackCount));
            case NBT_SIZE_DESC -> byDescendingNumber(entry -> Math.max(1, entry == null ? 1 : entry.nbtBytes));
            case SAVED_AT_DESC ->
                Comparator.comparingLong((SavedIndexItemEntry entry) -> -entry.savedAt).thenComparing(entry -> safeLower(entry.customNamePlain));
        };
        return reverseSort && sortMode.supportsReverse() ? comparator.reversed() : comparator;
    }

    public static boolean matchesQuery(SavedIndexItemEntry entry, StorageSearchQuery query, long now) {
        for (long duration : query.beforeDurationsMs) {
            if (entry.savedAt < now - duration) {
                return false;
            }
        }
        for (long duration : query.afterDurationsMs) {
            if (entry.savedAt >= now - duration) {
                return false;
            }
        }
        int stackCount = entry.stackCount;
        for (NumericFilter amountFilter : query.amountFilters) {
            if (amountFilter != null && !amountFilter.matches(stackCount)) {
                return false;
            }
        }
        int nbtBytes = entry.nbtBytes;
        for (NumericFilter sizeFilter : query.nbtSizeFilters) {
            if (sizeFilter != null && !sizeFilter.matches(nbtBytes)) {
                return false;
            }
        }
        String itemKey = query.itemTokens.isEmpty() && query.freeTokens.isEmpty() ? "" : safeLower(entry.itemRegistryKey);
        int separator = itemKey.indexOf(':');
        int pathStart = separator == itemKey.length() - 1 ? 0 : separator + 1;
        for (String itemToken : query.itemTokens) {
            if (!matchesItemToken(itemKey, pathStart, itemToken)) {
                return false;
            }
        }
        String name = query.nameTokens.isEmpty() ? null : safeLower(entry.customNamePlain);
        for (String nameToken : query.nameTokens) {
            if (!name.contains(nameToken)) {
                return false;
            }
        }
        String lore = query.loreTokens.isEmpty() ? null : lowerLore(entry);
        for (String loreToken : query.loreTokens) {
            if (!lore.contains(loreToken)) {
                return false;
            }
        }
        for (String free : query.freeTokens) {
            if (matchesItemToken(itemKey, pathStart, free)) {
                continue;
            }
            if (name == null) {
                name = safeLower(entry.customNamePlain);
            }
            if (name.contains(free)) {
                continue;
            }
            if (lore == null) {
                lore = lowerLore(entry);
            }
            if (!lore.contains(free)) {
                return false;
            }
        }
        return true;
    }

    private static String lowerLore(SavedIndexItemEntry entry) {
        return String.join("\n", entry.lorePlain).toLowerCase(Locale.ROOT);
    }

    private static boolean matchesItemToken(String itemKey, int pathStart, String token) {
        if (token == null || token.isBlank()) {
            return true;
        }
        if (token.indexOf('*') >= 0) {
            return wildcardMatch(itemKey, 0, token) || (pathStart != 0 && wildcardMatch(itemKey, pathStart, token));
        }
        return itemKey.startsWith(token) || (pathStart != 0 && itemKey.startsWith(token, pathStart));
    }

    private static boolean wildcardMatch(String value, int start, String pattern) {
        int valueIndex = start;
        int patternIndex = 0;
        int starIndex = -1;
        int resumeValueIndex = -1;

        while (valueIndex < value.length()) {
            if (patternIndex < pattern.length() && pattern.charAt(patternIndex) == value.charAt(valueIndex)) {
                valueIndex++;
                patternIndex++;
                continue;
            }
            if (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
                starIndex = patternIndex++;
                resumeValueIndex = valueIndex;
                continue;
            }
            if (starIndex >= 0) {
                patternIndex = starIndex + 1;
                valueIndex = ++resumeValueIndex;
                continue;
            }
            return false;
        }

        while (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
            patternIndex++;
        }
        return patternIndex == pattern.length();
    }

    private static Comparator<SavedIndexItemEntry> byDescendingNumber(ToIntFunction<SavedIndexItemEntry> value) {
        return Comparator.comparingInt((SavedIndexItemEntry entry) -> -value.applyAsInt(entry)).thenComparingLong(entry -> -entry.savedAt)
                .thenComparing(entry -> safeLower(entry.customNamePlain));
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
