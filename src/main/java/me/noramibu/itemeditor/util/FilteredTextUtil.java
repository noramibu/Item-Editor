package me.noramibu.itemeditor.util;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.server.network.Filterable;

public final class FilteredTextUtil {
    private FilteredTextUtil() {}

    public static <T> Filterable<T> encode(String raw, String filtered, String baselineRaw, String baselineFiltered, Filterable<T> original,
            Function<String, T> parse) {
        T value = original != null && Objects.equals(raw, baselineRaw) ? original.raw() : parse.apply(raw);
        Optional<T> alternative = filtered == null
                ? Optional.empty()
                : original != null && Objects.equals(filtered, baselineFiltered) && original.filtered().isPresent()
                        ? original.filtered()
                        : Optional.of(parse.apply(filtered));
        return new Filterable<>(value, alternative);
    }
}
