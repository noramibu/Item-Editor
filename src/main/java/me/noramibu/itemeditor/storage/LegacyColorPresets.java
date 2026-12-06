package me.noramibu.itemeditor.storage;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.List;
import java.util.Set;
import me.noramibu.itemeditor.storage.model.ColorPresetEntry;
import me.noramibu.itemeditor.storage.model.ColorsFileModel;
import me.noramibu.itemeditor.util.ValidationUtil;

final class LegacyColorPresets {
    private static final Set<String> FIELDS = Set.of("id", "name", "type", "value", "start", "end", "createdAt", "updatedAt");

    private LegacyColorPresets() {}

    static void restore(ColorsFileModel model, Gson gson) {
        if (!(model.colors instanceof JsonArray legacy)) return;

        JsonArray remaining = new JsonArray();
        for (JsonElement element : legacy) {
            if (!(element instanceof JsonObject preset) || !FIELDS.containsAll(preset.keySet()) || !restorePreset(model, gson, preset)) {
                remaining.add(element);
            }
        }
        model.colors = remaining.isEmpty() ? null : remaining;
    }

    private static boolean restorePreset(ColorsFileModel model, Gson gson, JsonObject legacy) {
        ColorPresetEntry entry;
        try {
            entry = gson.fromJson(legacy, ColorPresetEntry.class);
        } catch (JsonParseException failure) {
            return false;
        }
        String type = legacy.has("type") ? string(legacy, "type") : "color";
        if ("color".equalsIgnoreCase(type) && validColor(entry.value) && blank(legacy, "start") && blank(legacy, "end")) {
            return append(model.color, entry);
        }
        if ("gradient".equalsIgnoreCase(type) && blank(legacy, "value")) {
            String start = string(legacy, "start");
            String end = string(legacy, "end");
            if (validColor(start) && validColor(end)) {
                entry.stops = List.of(start, end);
                return append(model.gradient, entry);
            }
        }
        return false;
    }

    private static boolean append(List<ColorPresetEntry> entries, ColorPresetEntry entry) {
        if (entry.id != null && !entry.id.isBlank() && entries.stream().anyMatch(existing -> existing != null && entry.id.equals(existing.id))) {
            return false;
        }
        entries.add(entry);
        return true;
    }

    private static boolean validColor(String value) {
        return value != null && ValidationUtil.tryParseHexColor(value) != null;
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    private static boolean blank(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() || (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && value.getAsString().isBlank());
    }
}
