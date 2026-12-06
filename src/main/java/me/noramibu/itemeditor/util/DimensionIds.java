package me.noramibu.itemeditor.util;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;

public final class DimensionIds {
    private DimensionIds() {}

    public static List<String> active(Minecraft minecraft) {
        var connection = minecraft == null ? null : minecraft.getConnection();
        var levels = connection == null ? null : connection.levels();
        if (levels == null) {
            return List.of();
        }
        return levels.stream().map(ResourceKey::identifier).map(Object::toString).sorted().toList();
    }
}
