package me.noramibu.itemeditor.storage.model;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;
import me.noramibu.itemeditor.storage.StorageConstants;

public final class ColorsFileModel {

    public int schemaVersion = StorageConstants.COLOR_SCHEMA_VERSION;
    public List<ColorPresetEntry> color = new ArrayList<>();
    public List<ColorPresetEntry> gradient = new ArrayList<>();
    public List<ColorPresetEntry> shadow = new ArrayList<>();
    public List<ColorStylePresetEntry> style = new ArrayList<>();
    public JsonElement colors;
}
