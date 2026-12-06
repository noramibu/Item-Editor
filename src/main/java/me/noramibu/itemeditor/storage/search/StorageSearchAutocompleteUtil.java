package me.noramibu.itemeditor.storage.search;

import java.util.List;
import java.util.Locale;

public final class StorageSearchAutocompleteUtil {

    private StorageSearchAutocompleteUtil() {}

    public static Completion complete(String rawQuery, int caret) {
        String query = rawQuery == null ? "" : rawQuery;
        int cursor = Math.clamp(caret, 0, query.length());
        for (var token : StorageSearchParser.tokenize(query)) {
            if (cursor >= token.start() && cursor <= token.end()) {
                String prefix = query.substring(token.start(), cursor);
                String normalized = prefix.toLowerCase(Locale.ROOT);
                var suggestions = StorageSearchParser.Filter.SUGGESTIONS.stream().filter(example -> example.startsWith(normalized)).toList();
                return new Completion(token.start(), token.end(), prefix, suggestions);
            }
        }
        return new Completion(cursor, cursor, "", StorageSearchParser.Filter.SUGGESTIONS);
    }

    public record Completion(int start, int end, String prefix, List<String> suggestions) {
        public String replace(String query, String suggestion) {
            return query.substring(0, this.start) + suggestion + query.substring(this.end);
        }
    }
}
