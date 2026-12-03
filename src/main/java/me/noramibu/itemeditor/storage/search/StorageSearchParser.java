package me.noramibu.itemeditor.storage.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery.Mode;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery.NumericFilter;

public final class StorageSearchParser {

    private StorageSearchParser() {}

    public static StorageSearchQuery parse(String rawQuery) {
        StorageSearchQuery query = new StorageSearchQuery();
        if (rawQuery == null || rawQuery.isBlank()) {
            return query;
        }

        for (String token : tokenize(rawQuery)) {
            if (token.isBlank()) {
                continue;
            }
            int separator = token.indexOf(':');
            String prefix = separator < 0 ? "" : token.substring(0, separator).toLowerCase(Locale.ROOT);
            String value = separator < 0 ? token : token.substring(separator + 1);
            switch (prefix) {
                case "item" -> addTextFilter(value, query.itemTokens);
                case "name" -> addTextFilter(value, query.nameTokens);
                case "lore" -> addTextFilter(value, query.loreTokens);
                case "before" -> addDurationFilter(value, query.beforeDurationsMs);
                case "after" -> addDurationFilter(value, query.afterDurationsMs);
                case "amount", "a" -> addNumericFilter(value, query.amountFilters);
                case "size", "bytes" -> addNumericFilter(value, query.nbtSizeFilters);
                default -> {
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

    private static List<String> tokenize(String query) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        char quote = '\0';

        for (int index = 0; index < query.length(); index++) {
            char value = query.charAt(index);
            if (inQuotes) {
                if (value == quote) {
                    inQuotes = false;
                    quote = '\0';
                } else {
                    current.append(value);
                }
                continue;
            }

            if (Character.isWhitespace(value)) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }

            if (value == '"' || value == '\'') {
                inQuotes = true;
                quote = value;
                continue;
            }
            current.append(value);
        }

        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private static Long parseDurationMillis(String raw) {
        String value = cleanValue(raw).trim().toLowerCase(Locale.ROOT);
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
        String value = cleanValue(raw).trim().toLowerCase(Locale.ROOT);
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
        String value = cleanValue(raw).trim();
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
        if (value == null || value.isBlank()) {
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
        if (value == null || value.isBlank()) {
            return false;
        }
        int separator = value.indexOf(':');
        if (separator <= 0 || separator == value.length() - 1) {
            return false;
        }
        return value.chars().allMatch(
                ch -> Character.isLowerCase(ch) || Character.isDigit(ch) || ch == ':' || ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == '*');
    }
}
