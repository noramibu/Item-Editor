package me.noramibu.itemeditor.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import me.noramibu.itemeditor.storage.model.ColorPresetEntry;
import me.noramibu.itemeditor.storage.model.ColorStylePresetEntry;
import me.noramibu.itemeditor.storage.model.ColorsFileModel;
import me.noramibu.itemeditor.util.TextColorPresets;
import me.noramibu.itemeditor.util.StorageSaveFeedback;
import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import me.noramibu.itemeditor.util.ValidationUtil;

public final class ColorPresetService {

    private static final ColorPresetService INSTANCE = new ColorPresetService();

    private ColorPresetService() {}

    public static ColorPresetService instance() {
        return INSTANCE;
    }

    public synchronized List<TextColorPresets.CustomColorPreset> customColorPresets() {
        return this.readPresets(PresetBucket.COLOR::entries, ColorPresetService::projectColor);
    }

    public synchronized List<TextColorPresets.CustomGradientPreset> customGradientPresets() {
        return this.readPresets(PresetBucket.GRADIENT::entries, ColorPresetService::projectGradient);
    }

    public synchronized List<TextColorPresets.CustomShadowPreset> customShadowPresets() {
        return this.readPresets(PresetBucket.SHADOW::entries, ColorPresetService::projectShadow);
    }

    public synchronized List<TextColorPresets.CustomStylePreset> customStylePresets() {
        return this.readPresets(model -> model.style, ColorPresetService::projectStyle);
    }

    private <E, P> List<P> readPresets(Function<ColorsFileModel, List<E>> entries, Function<E, P> project) {
        try {
            List<P> presets = new ArrayList<>();
            for (E entry : entries.apply(this.loadColorsWithStableIds())) {
                P preset = project.apply(entry);
                if (preset != null) presets.add(preset);
            }
            return presets;
        } catch (AtomicFileUtil.JsonSaveException failure) {
            StorageSaveFeedback.report(failure);
            return List.of();
        }
    }

    private static TextColorPresets.CustomColorPreset projectColor(ColorPresetEntry entry) {
        Integer rgb = parseColor(entry);
        if (rgb == null) return null;
        return new TextColorPresets.CustomColorPreset(entry.id, presetName(entry.name, () -> ValidationUtil.toHex(rgb)), rgb);
    }

    private static TextColorPresets.CustomGradientPreset projectGradient(ColorPresetEntry entry) {
        List<Integer> stops = parseGradientStops(entry);
        if (stops.size() < 2) return null;
        return new TextColorPresets.CustomGradientPreset(entry.id, presetName(entry.name, () -> TextColorPresets.gradientSummary(stops)), stops);
    }

    private static TextColorPresets.CustomShadowPreset projectShadow(ColorPresetEntry entry) {
        List<Integer> stops = parseShadowStops(entry);
        if (stops.isEmpty()) return null;
        return new TextColorPresets.CustomShadowPreset(entry.id, presetName(entry.name, () -> TextColorPresets.shadowSummary(stops)), stops);
    }

    private static TextColorPresets.CustomStylePreset projectStyle(ColorStylePresetEntry entry) {
        if (entry == null) return null;
        List<Integer> text = parseStops(entry.text);
        List<Integer> shadow = parseStops(entry.shadow);
        if (text.isEmpty() || shadow.isEmpty()) return null;
        String name = presetName(entry.name, () -> styleName(text, shadow, entry.shadowEnabled));
        return new TextColorPresets.CustomStylePreset(entry.id, name, text, shadow, entry.shadowEnabled);
    }

    private static String presetName(String name, Supplier<String> fallback) {
        return name == null || name.isBlank() ? fallback.get() : name;
    }

    public synchronized void saveStylePreset(List<Integer> text, List<Integer> shadow, boolean shadowEnabled) {
        ColorsFileModel model = loadColorsWithStableIds();
        List<String> textStops = hexRawStops(text);
        List<String> shadowStops = hexRawStops(shadow);
        if (textStops.isEmpty() || shadowStops.isEmpty()) return;
        for (ColorStylePresetEntry entry : model.style) {
            if (entry != null && entry.shadowEnabled == shadowEnabled && textStops.equals(entry.text) && shadowStops.equals(entry.shadow)) return;
        }
        ColorStylePresetEntry entry = new ColorStylePresetEntry();
        entry.id = UUID.randomUUID().toString();
        entry.name = styleName(text, shadow, shadowEnabled);
        entry.text = textStops;
        entry.shadow = shadowStops;
        entry.shadowEnabled = shadowEnabled;
        entry.createdAt = System.currentTimeMillis();
        entry.updatedAt = entry.createdAt;
        model.style.add(entry);
        StorageServices.foundation().saveColors(model);
    }

    public synchronized boolean updateStylePreset(String id, List<Integer> text, List<Integer> shadow, boolean shadowEnabled) {
        ColorsFileModel model = loadColorsWithStableIds();
        List<String> textStops = hexRawStops(text);
        List<String> shadowStops = hexRawStops(shadow);
        if (id == null || id.isBlank() || textStops.isEmpty() || shadowStops.isEmpty()) return false;
        for (ColorStylePresetEntry entry : model.style) {
            if (entry == null || !id.equals(entry.id)) continue;
            entry.name = styleName(text, shadow, shadowEnabled);
            entry.text = textStops;
            entry.shadow = shadowStops;
            entry.shadowEnabled = shadowEnabled;
            entry.updatedAt = System.currentTimeMillis();
            StorageServices.foundation().saveColors(model);
            return true;
        }
        return false;
    }

    public synchronized void removeStylePreset(String id) {
        if (id == null || id.isBlank()) return;
        ColorsFileModel model = loadColorsWithStableIds();
        if (model.style.removeIf(entry -> entry != null && id.equals(entry.id))) {
            StorageServices.foundation().saveColors(model);
        }
    }

    public synchronized void moveStylePreset(String id, int direction) {
        if (id == null || id.isBlank() || direction == 0) return;
        ColorsFileModel model = loadColorsWithStableIds();
        List<ColorStylePresetEntry> entries = model.style;
        for (int index = 0; index < entries.size(); index++) {
            ColorStylePresetEntry entry = entries.get(index);
            if (entry == null || !id.equals(entry.id)) continue;
            int step = Integer.signum(direction);
            int target = index + step;
            while (target >= 0 && target < entries.size()) {
                ColorStylePresetEntry candidate = entries.get(target);
                if (candidate != null && !parseStops(candidate.text).isEmpty() && !parseStops(candidate.shadow).isEmpty()) break;
                target += step;
            }
            if (target < 0 || target >= entries.size()) return;
            Collections.swap(entries, index, target);
            StorageServices.foundation().saveColors(model);
            return;
        }
    }

    public synchronized void saveColorPreset(String name, int rgb) {
        ColorsFileModel model = StorageServices.foundation().loadColors();
        long now = System.currentTimeMillis();
        String hex = ValidationUtil.toHex(rgb);
        String normalizedName = normalizeName(name, hex);

        ColorPresetEntry existing = null;
        for (ColorPresetEntry candidate : model.color) {
            Integer candidateRgb = parseColor(candidate);
            if (candidateRgb == null) {
                continue;
            }
            boolean sameName = candidate.name != null && candidate.name.equalsIgnoreCase(normalizedName);
            if (sameName || candidateRgb == (rgb & 0xFFFFFF)) {
                existing = candidate;
                break;
            }
        }

        if (existing == null) {
            existing = new ColorPresetEntry();
            existing.id = UUID.randomUUID().toString();
            model.color.add(existing);
        }
        existing.name = normalizedName;
        existing.value = hex;
        existing.updatedAt = now;
        if (existing.createdAt <= 0L) {
            existing.createdAt = now;
        }
        StorageServices.foundation().saveColors(model);
    }

    public synchronized void saveGradientPreset(List<Integer> colors) {
        List<Integer> normalizedStops = TextColorPresets.normalizeGradientStops(colors);
        saveStopsPreset(PresetBucket.GRADIENT, normalizedStops, TextColorPresets.gradientSummary(normalizedStops));
    }

    public synchronized void saveShadowPreset(List<Integer> colors) {
        List<Integer> normalizedStops = TextColorPresets.normalizeShadowStops(colors);
        if (!normalizedStops.isEmpty()) {
            saveStopsPreset(PresetBucket.SHADOW, normalizedStops, TextColorPresets.shadowSummary(normalizedStops));
        }
    }

    public synchronized boolean updateGradientPreset(String id, List<Integer> colors) {
        List<Integer> normalizedStops = TextColorPresets.normalizeGradientStops(colors);
        return updateStopsPreset(loadColorsWithStableIds(), PresetBucket.GRADIENT, id, normalizedStops, TextColorPresets.gradientSummary(normalizedStops));
    }

    public synchronized boolean updateShadowPreset(String id, String name, List<Integer> colors) {
        List<Integer> normalizedStops = TextColorPresets.normalizeShadowStops(colors);
        if (normalizedStops.isEmpty()) {
            return false;
        }
        return updateStopsPreset(loadColorsWithStableIds(), PresetBucket.SHADOW, id, normalizedStops,
                normalizeName(name, TextColorPresets.shadowSummary(normalizedStops)));
    }

    public synchronized void removeColorPreset(String id) {
        removeById(id, PresetBucket.COLOR);
    }

    public synchronized void removeGradientPreset(String id) {
        removeById(id, PresetBucket.GRADIENT);
    }

    public synchronized void removeShadowPreset(String id) {
        removeById(id, PresetBucket.SHADOW);
    }

    public synchronized void moveColorPreset(String id, int direction) {
        moveById(id, PresetBucket.COLOR, direction);
    }

    public synchronized void moveGradientPreset(String id, int direction) {
        moveById(id, PresetBucket.GRADIENT, direction);
    }

    public synchronized void moveShadowPreset(String id, int direction) {
        moveById(id, PresetBucket.SHADOW, direction);
    }

    private boolean updateStopsPreset(ColorsFileModel model, PresetBucket bucket, String id, List<Integer> colors, String name) {
        String normalizedId = id == null ? "" : id.trim();
        if (normalizedId.isEmpty()) {
            return false;
        }

        long now = System.currentTimeMillis();

        for (ColorPresetEntry entry : bucket.entries(model)) {
            if (entry == null || !normalizedId.equals(entry.id)) {
                continue;
            }
            writeStopsEntry(entry, name, colors, now);
            StorageServices.foundation().saveColors(model);
            return true;
        }
        return false;
    }

    private static void saveStopsPreset(PresetBucket bucket, List<Integer> colors, String name) {
        ColorsFileModel model = StorageServices.foundation().loadColors();
        long now = System.currentTimeMillis();
        List<ColorPresetEntry> entries = bucket.entries(model);
        ColorPresetEntry entry = matchingStopsEntry(entries, bucket, name, colors);
        if (entry == null) {
            entry = new ColorPresetEntry();
            entry.id = UUID.randomUUID().toString();
            entries.add(entry);
        }
        writeStopsEntry(entry, name, colors, now);
        StorageServices.foundation().saveColors(model);
    }

    private static void writeStopsEntry(ColorPresetEntry entry, String name, List<Integer> colors, long now) {
        entry.name = name;
        entry.stops = hexRawStops(colors);
        entry.updatedAt = now;
        if (entry.createdAt <= 0L) {
            entry.createdAt = now;
        }
    }

    private static ColorPresetEntry matchingStopsEntry(List<ColorPresetEntry> entries, PresetBucket bucket, String name, List<Integer> colors) {
        for (ColorPresetEntry candidate : entries) {
            if (candidate == null) {
                continue;
            }
            if (name.equalsIgnoreCase(candidate.name)) {
                return candidate;
            }
            List<Integer> candidateStops = bucket == PresetBucket.SHADOW ? parseShadowStops(candidate) : parseGradientStops(candidate);
            if (candidateStops.equals(colors)) {
                return candidate;
            }
        }
        return null;
    }

    private static Integer parseColor(ColorPresetEntry entry) {
        return entry == null || entry.value == null ? null : ValidationUtil.tryParseHexColor(entry.value);
    }

    private static List<Integer> parseGradientStops(ColorPresetEntry entry) {
        List<Integer> parsedStops = parseRawStops(entry);
        return parsedStops.size() >= 2 ? List.copyOf(parsedStops) : List.of();
    }

    private static List<Integer> parseShadowStops(ColorPresetEntry entry) {
        return List.copyOf(parseRawStops(entry));
    }

    private static List<Integer> parseRawStops(ColorPresetEntry entry) {
        return entry == null ? List.of() : parseStops(entry.stops);
    }

    private static List<Integer> parseStops(List<String> stops) {
        List<Integer> parsedStops = new ArrayList<>();
        if (stops == null) {
            return parsedStops;
        }
        for (String stop : stops) {
            Integer color = stop == null ? null : ValidationUtil.tryParseHexColor(stop);
            if (color != null) {
                parsedStops.add(color);
            }
        }
        return parsedStops;
    }

    private static String styleName(List<Integer> text, List<Integer> shadow, boolean enabled) {
        String name = ValidationUtil.toHex(text.getFirst());
        if (text.size() > 1) name += " +" + (text.size() - 1);
        if (enabled) {
            name += " / " + ValidationUtil.toHex(shadow.getFirst());
            if (shadow.size() > 1) name += " +" + (shadow.size() - 1);
        }
        return name;
    }

    private static List<String> hexRawStops(List<Integer> colors) {
        List<String> hexStops = new ArrayList<>();
        if (colors == null) {
            return hexStops;
        }
        for (Integer color : colors) {
            if (color != null) {
                hexStops.add(ValidationUtil.toHex(color));
            }
        }
        return hexStops;
    }

    private void removeById(String id, PresetBucket bucket) {
        String normalizedId = id == null ? "" : id.trim();
        if (normalizedId.isEmpty()) {
            return;
        }
        ColorsFileModel model = StorageServices.foundation().loadColors();
        if (bucket.entries(model).removeIf(entry -> entry != null && normalizedId.equals(entry.id))) {
            StorageServices.foundation().saveColors(model);
        }
    }

    private void moveById(String id, PresetBucket bucket, int direction) {
        String normalizedId = id == null ? "" : id.trim();
        if (normalizedId.isEmpty() || direction == 0) {
            return;
        }

        ColorsFileModel model = loadColorsWithStableIds();
        List<ColorPresetEntry> entries = bucket.entries(model);
        Predicate<ColorPresetEntry> visible = visiblePredicate(bucket);
        int currentIndex = visibleEntryIndex(entries, normalizedId, visible);
        if (currentIndex < 0) {
            return;
        }

        int step = direction < 0 ? -1 : 1;
        for (int index = currentIndex + step; index >= 0 && index < entries.size(); index += step) {
            if (!visible.test(entries.get(index))) {
                continue;
            }
            Collections.swap(entries, currentIndex, index);
            StorageServices.foundation().saveColors(model);
            return;
        }
    }

    private static int visibleEntryIndex(List<ColorPresetEntry> entries, String id, Predicate<ColorPresetEntry> visible) {
        for (int index = 0; index < entries.size(); index++) {
            ColorPresetEntry entry = entries.get(index);
            if (entry != null && id.equals(entry.id) && visible.test(entry)) {
                return index;
            }
        }
        return -1;
    }

    private static Predicate<ColorPresetEntry> visiblePredicate(PresetBucket bucket) {
        return switch (bucket) {
            case COLOR -> entry -> parseColor(entry) != null;
            case GRADIENT -> entry -> parseGradientStops(entry).size() >= 2;
            case SHADOW -> entry -> !parseShadowStops(entry).isEmpty();
        };
    }

    private static String normalizeName(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    private ColorsFileModel loadColorsWithStableIds() {
        ColorsFileModel model = StorageServices.foundation().loadColors();
        boolean changed = false;
        for (PresetBucket bucket : PresetBucket.values()) {
            for (ColorPresetEntry entry : bucket.entries(model)) {
                if (entry == null) {
                    continue;
                }
                if (entry.id == null || entry.id.isBlank()) {
                    entry.id = UUID.randomUUID().toString();
                    changed = true;
                }
            }
        }
        for (ColorStylePresetEntry entry : model.style) {
            if (entry != null && (entry.id == null || entry.id.isBlank())) {
                entry.id = UUID.randomUUID().toString();
                changed = true;
            }
        }
        if (changed) {
            StorageServices.foundation().saveColors(model);
        }
        return model;
    }

    private enum PresetBucket {
        COLOR(model -> model.color), GRADIENT(model -> model.gradient), SHADOW(model -> model.shadow);

        private final Function<ColorsFileModel, List<ColorPresetEntry>> entries;

        PresetBucket(Function<ColorsFileModel, List<ColorPresetEntry>> entries) {
            this.entries = entries;
        }

        List<ColorPresetEntry> entries(ColorsFileModel model) {
            return this.entries.apply(model);
        }
    }
}
