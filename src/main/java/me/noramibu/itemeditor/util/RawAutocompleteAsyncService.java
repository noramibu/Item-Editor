package me.noramibu.itemeditor.util;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.core.RegistryAccess;

public final class RawAutocompleteAsyncService {

    private static final ExecutorService EXECUTOR = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-raw-autocomplete");

    private final AtomicLong requestVersion = new AtomicLong();
    private final Object cacheLock = new Object();
    private RawAutocompleteIndex cachedIndex;
    private String cachedText = "";

    public void request(String text, int caret, RegistryAccess registryAccess, String fallbackItemId, List<String> lootTableIds, List<String> dimensionIds,
            EditDelta editDelta, Consumer<RawAutocompleteUtil.AutocompleteResult> onResult) {
        String safeText = text == null ? "" : text;
        String safeFallbackItemId = fallbackItemId == null ? "" : fallbackItemId;
        List<String> safeLootTableIds = lootTableIds == null ? null : List.copyOf(lootTableIds);
        List<String> safeDimensionIds = dimensionIds == null ? List.of() : List.copyOf(dimensionIds);
        long generation = RawAutocompleteUtil.sourceGeneration();
        Consumer<RawAutocompleteUtil.AutocompleteResult> resultConsumer = AsyncDispatchUtil.nullSafeConsumer(onResult);
        AsyncDispatchUtil.requestLatest(this.requestVersion, EXECUTOR, () -> {
            if (generation != RawAutocompleteUtil.sourceGeneration()) {
                return RawAutocompleteUtil.AutocompleteResult.empty(caret);
            }
            RawAutocompleteIndex index = this.ensureIndex(safeText, editDelta);
            return RawAutocompleteUtil.suggest(safeText, caret, registryAccess, index, safeFallbackItemId, safeLootTableIds, safeDimensionIds, generation);
        }, result -> {
            if (generation == RawAutocompleteUtil.sourceGeneration()) {
                resultConsumer.accept(result);
            }
        });
    }

    private RawAutocompleteIndex ensureIndex(String text, EditDelta editDelta) {
        synchronized (this.cacheLock) {
            if (this.cachedIndex == null || !this.cachedText.equals(text)) {
                boolean forceStructural = this.shouldForceStructuralReindex(editDelta);
                this.cachedIndex = RawAutocompleteIndex.update(this.cachedIndex, text, editDelta == null ? 0 : editDelta.start(),
                        editDelta == null ? 0 : editDelta.end(), editDelta == null ? "" : editDelta.replacement(), forceStructural);
                this.cachedText = text;
            }
            return this.cachedIndex;
        }
    }

    private boolean shouldForceStructuralReindex(EditDelta editDelta) {
        if (editDelta == null || editDelta.structural() || this.cachedIndex == null || this.cachedText.isEmpty()) {
            return true;
        }

        int safeStart = Math.clamp(editDelta.start(), 0, this.cachedText.length());
        int safeEnd = Math.clamp(editDelta.end(), safeStart, this.cachedText.length());
        if (this.editTouchesQuotedObjectKey(this.cachedText, safeStart, safeEnd)) {
            return true;
        }
        return this.editTouchesUnquotedObjectKey(this.cachedText, safeStart, safeEnd);
    }

    private boolean editTouchesQuotedObjectKey(String text, int start, int end) {
        int probe = start;
        if (!this.insideStringAt(probe)) {
            if (probe == 0 || !this.insideStringAt(probe - 1)) {
                return false;
            }
            probe--;
        }

        int quoteStart = this.findStringStart(text, probe);
        if (quoteStart < 0) {
            return false;
        }
        int quoteEnd = RawTextScan.quotedEnd(text, quoteStart + 1, '"');
        if (quoteEnd < 0) {
            return true;
        }
        if (end <= quoteStart || start > quoteEnd) {
            return false;
        }
        return RawTextScan.hasFollowingColon(text, quoteEnd + 1);
    }

    private boolean editTouchesUnquotedObjectKey(String text, int start, int end) {
        int tokenStart = this.findIdentifierStart(text, start);
        int tokenEnd = RawTextScan.tokenEnd(text, end, RawAutocompleteAsyncService::isIdentifierChar);
        if (tokenStart < 0 || tokenEnd <= tokenStart) {
            return false;
        }
        return RawTextScan.hasFollowingColon(text, tokenEnd);
    }

    private boolean insideStringAt(int index) {
        return index > 0 && this.cachedIndex.insideStringAt(index);
    }

    private int findStringStart(String text, int index) {
        for (int position = Math.min(index, text.length() - 1); position >= 0; position--) {
            if (text.charAt(position) != '"') {
                continue;
            }
            int backslashCount = 0;
            for (int probe = position - 1; probe >= 0 && text.charAt(probe) == '\\'; probe--) {
                backslashCount++;
            }
            if ((backslashCount & 1) == 0) {
                return position;
            }
        }
        return -1;
    }

    private int findIdentifierStart(String text, int index) {
        int cursor = Math.min(index, text.length() - 1);
        if (!isIdentifierChar(text.charAt(cursor))) {
            if (cursor > 0 && isIdentifierChar(text.charAt(cursor - 1))) {
                cursor--;
            } else {
                return -1;
            }
        }
        return RawTextScan.tokenStart(text, cursor, RawAutocompleteAsyncService::isIdentifierChar);
    }

    private static boolean isIdentifierChar(int value) {
        return Character.isLetterOrDigit(value) || value == '_' || value == '-' || value == '.' || value == ':';
    }

    public record EditDelta(int start, int end, String replacement, boolean structural) {
        public EditDelta {
            replacement = replacement == null ? "" : replacement;
        }
    }
}
