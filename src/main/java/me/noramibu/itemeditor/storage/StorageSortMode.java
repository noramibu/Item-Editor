package me.noramibu.itemeditor.storage;

import java.util.List;
import java.util.Locale;

public enum StorageSortMode {
    REGULAR("regular", "regular", "slot", "slot", "regular", "regular", false, "slots"), SAVED_AT_DESC("saved", "saved", "new_old", "old_new", "saved_desc",
            "saved_asc", true, "time", "saved_at"), NAME_ASC("name", "name", "a_z", "z_a", "name_asc", "name_desc", true), AMOUNT_DESC("amount", "amount",
                    "high_low", "low_high", "amount_desc", "amount_asc", true, "count",
                    "stack"), NBT_SIZE_DESC("size", "size_bytes", "big_small", "small_big", "size_desc", "size_asc", true, "bytes", "nbt", "nbt_size");

    private static final List<StorageSortMode> MODES = List.of(values());
    private static final List<String> SUGGESTIONS = MODES.stream().map(mode -> mode.commandToken).toList();

    private final String commandToken;
    private final String label;
    private final String direction;
    private final String reverseDirection;
    private final String tooltip;
    private final String reverseTooltip;
    private final boolean reversible;
    private final List<String> aliases;

    StorageSortMode(String commandToken, String label, String direction, String reverseDirection, String tooltip, String reverseTooltip, boolean reversible,
            String... aliases) {
        this.commandToken = commandToken;
        this.label = label;
        this.direction = direction;
        this.reverseDirection = reverseDirection;
        this.tooltip = tooltip;
        this.reverseTooltip = reverseTooltip;
        this.reversible = reversible;
        this.aliases = List.of(aliases);
    }

    public StorageSortMode next() {
        return MODES.get((this.ordinal() + 1) % MODES.size());
    }

    public boolean supportsReverse() {
        return this.reversible;
    }

    public String labelKey() {
        return "storage.sort_" + this.label;
    }

    public String directionKey(boolean reverse) {
        return "storage.sort.direction." + (reverse ? this.reverseDirection : this.direction);
    }

    public String tooltipKey(boolean reverse) {
        return "storage.sort.tooltip." + (reverse ? this.reverseTooltip : this.tooltip);
    }

    public static List<String> commandSuggestions() {
        return SUGGESTIONS;
    }

    public static StorageSortMode fromCommandToken(String token) {
        if (token == null) {
            return null;
        }
        String normalized = token.trim().toLowerCase(Locale.ROOT);
        for (StorageSortMode mode : MODES) {
            if (mode.commandToken.equals(normalized) || mode.aliases.contains(normalized)) {
                return mode;
            }
        }
        return null;
    }
}
