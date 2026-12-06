package me.noramibu.itemeditor.storage.search;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery.Mode;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery.NumericFilter;

public final class StorageSearchParser {

    public enum Filter {
        ITEM(1, "\"minecraft:*_shulker_*\"", "\"minecraft:stone\""), NAME(0, "\"\""), LORE(0, "\"\""), AMOUNT(new Alias("a", ">=16"), "64",
                "1-32"), SIZE(new Alias("bytes", ">=128"), ">=128", "256-2048"), BEFORE(2, "30m", "24h", "7d"), AFTER(0, "30m", "24h", "7d");

        private record Alias(String prefix, String example) {}

        private static final Map<String, Filter> BY_PREFIX = prefixes();
        static final List<String> SUGGESTIONS = suggestions();

        private final String prefix;
        private final String example;
        private final List<String> examples;
        private final Alias alias;

        Filter(int exampleIndex, String... values) {
            this(exampleIndex, null, values);
        }

        Filter(Alias alias, String... values) {
            this(0, alias, values);
        }

        Filter(int exampleIndex, Alias alias, String... values) {
            this.prefix = name().toLowerCase(Locale.ROOT);
            this.example = this.prefix + ":" + values[exampleIndex];
            this.examples = List.of(values);
            this.alias = alias;
        }

        public String example() {
            return this.example;
        }

        private static Map<String, Filter> prefixes() {
            Map<String, Filter> prefixes = new HashMap<>();
            for (Filter filter : values()) {
                prefixes.put(filter.prefix, filter);
                if (filter.alias != null) {
                    prefixes.put(filter.alias.prefix(), filter);
                }
            }
            return Map.copyOf(prefixes);
        }

        private static List<String> suggestions() {
            List<String> suggestions = new ArrayList<>();
            for (Filter filter : values()) {
                int start = suggestions.size();
                for (String value : filter.examples) {
                    suggestions.add(filter.prefix + ":" + value);
                }
                if (filter.alias != null) {
                    suggestions.add(start + 1, filter.alias.prefix() + ":" + filter.alias.example());
                }
            }
            return List.copyOf(suggestions);
        }
    }

    private StorageSearchParser() {}

    public static StorageSearchQuery parse(String rawQuery) {
        StorageSearchQuery query = new StorageSearchQuery();
        if (rawQuery == null || rawQuery.isBlank()) {
            return query;
        }

        for (Token span : tokenize(rawQuery)) {
            String token = span.value();
            if (token.isBlank()) {
                continue;
            }
            int separator = token.indexOf(':');
            String prefix = separator < 0 ? "" : token.substring(0, separator).toLowerCase(Locale.ROOT);
            String value = separator < 0 ? token : token.substring(separator + 1);
            switch (Filter.BY_PREFIX.get(prefix)) {
                case ITEM -> addTextFilter(value, query.itemTokens);
                case NAME -> addTextFilter(value, query.nameTokens);
                case LORE -> addTextFilter(value, query.loreTokens);
                case BEFORE -> addDurationFilter(value, query.beforeDurationsMs);
                case AFTER -> addDurationFilter(value, query.afterDurationsMs);
                case AMOUNT -> addNumericFilter(value, query.amountFilters);
                case SIZE -> addNumericFilter(value, query.nbtSizeFilters);
                case null -> {
                    String cleaned = cleanValue(token).toLowerCase(Locale.ROOT);
                    if (looksLikeItemKey(cleaned)) {
                        query.itemTokens.add(cleaned);
                    } else if (!cleaned.isBlank()) {
                        query.freeTokens.add(cleaned);
                    }
                }
            }
        }
        return query;
    }

    private static void addTextFilter(String raw, List<String> target) {
        String value = cleanValue(raw);
        if (!value.isBlank()) {
            target.add(value.toLowerCase(Locale.ROOT));
        }
    }

    private static void addDurationFilter(String raw, List<Long> target) {
        Long duration = parseDurationMillis(raw);
        if (duration != null) {
            target.add(duration);
        }
    }

    private static void addNumericFilter(String raw, List<NumericFilter> target) {
        NumericFilter filter = parseNumericFilter(raw);
        if (filter != null) {
            target.add(filter);
        }
    }

    record Token(int start, int end, String value) {}

    static List<Token> tokenize(String query) {
        List<Token> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int start = -1;
        char quote = 0;

        for (int index = 0; index < query.length(); index++) {
            char value = query.charAt(index);
            if (quote != 0) {
                if (value == quote) {
                    quote = 0;
                } else {
                    current.append(value);
                }
                continue;
            }

            if (Character.isWhitespace(value)) {
                if (start >= 0) {
                    tokens.add(new Token(start, index, current.toString()));
                    start = -1;
                    current.setLength(0);
                }
                continue;
            }

            if (start < 0) {
                start = index;
            }
            if (value == '"' || value == '\'') {
                quote = value;
            } else {
                current.append(value);
            }
        }

        if (start >= 0) {
            tokens.add(new Token(start, query.length(), current.toString()));
        }
        return tokens;
    }

    private static Long parseDurationMillis(String raw) {
        String value = cleanValue(raw).toLowerCase(Locale.ROOT);
        if (value.length() < 2) {
            return null;
        }
        char unit = value.charAt(value.length() - 1);
        String numeric = value.substring(0, value.length() - 1).trim();
        long count;
        try {
            count = Long.parseLong(numeric);
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (count <= 0L) {
            return null;
        }
        long multiplier = switch (unit) {
            case 'm' -> 60_000L;
            case 'h' -> 3_600_000L;
            case 'd' -> 86_400_000L;
            default -> 0L;
        };
        if (multiplier == 0L) return null;
        try {
            return Math.multiplyExact(count, multiplier);
        } catch (ArithmeticException ignored) {
            return null;
        }
    }

    private static NumericFilter parseNumericFilter(String raw) {
        String value = cleanValue(raw).toLowerCase(Locale.ROOT);
        if (value.isBlank()) {
            return null;
        }

        if (value.startsWith(">=")) {
            return singleValueFilter(Mode.GTE, value.substring(2));
        }
        if (value.startsWith("<=")) {
            return singleValueFilter(Mode.LTE, value.substring(2));
        }
        if (value.startsWith(">")) {
            return singleValueFilter(Mode.GT, value.substring(1));
        }
        if (value.startsWith("<")) {
            return singleValueFilter(Mode.LT, value.substring(1));
        }

        int dash = value.indexOf('-');
        if (dash > 0 && dash < value.length() - 1) {
            Integer min = parsePositiveInt(value.substring(0, dash));
            Integer max = parsePositiveInt(value.substring(dash + 1));
            if (min == null || max == null) {
                return null;
            }
            return new NumericFilter(Mode.RANGE, Math.min(min, max), Math.max(min, max));
        }

        return singleValueFilter(Mode.EQ, value);
    }

    private static NumericFilter singleValueFilter(Mode mode, String raw) {
        Integer value = parsePositiveInt(raw);
        return value == null ? null : new NumericFilter(mode, value, value);
    }

    private static Integer parsePositiveInt(String raw) {
        String value = cleanValue(raw);
        if (value.isBlank()) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(value);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String cleanValue(String value) {
        if (value.isBlank()) {
            return "";
        }
        String cleaned = value.trim();
        if (cleaned.length() >= 2) {
            char first = cleaned.charAt(0);
            char last = cleaned.charAt(cleaned.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
            }
        }
        return cleaned;
    }

    private static boolean looksLikeItemKey(String value) {
        int separator = value.indexOf(':');
        if (separator <= 0 || separator == value.length() - 1) {
            return false;
        }
        return value.chars().allMatch(
                ch -> Character.isLowerCase(ch) || Character.isDigit(ch) || ch == ':' || ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == '*');
    }
}
