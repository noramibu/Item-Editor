package me.noramibu.itemeditor.util;

import java.util.List;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jspecify.annotations.Nullable;

public record BlockStateField(String name, List<String> values, String defaultValue) {
    public static List<String> namesForBlock(@Nullable Block block) {
        if (block == null) return List.of();
        return block.getStateDefinition().getProperties().stream().map(Property::getName).toList();
    }

    public static List<BlockStateField> forBlock(@Nullable Block block) {
        if (block == null) return List.of();
        BlockState defaults = block.defaultBlockState();
        return block.getStateDefinition().getProperties().stream().map(property -> describe(defaults, property)).toList();
    }

    private static <T extends Comparable<T>> BlockStateField describe(BlockState defaults, Property<T> property) {
        return new BlockStateField(property.getName(), property.getPossibleValues().stream().map(property::getName).toList(),
                property.getName(defaults.getValue(property)));
    }

    public List<String> sortedValues() {
        return this.values.stream().sorted().toList();
    }
}
