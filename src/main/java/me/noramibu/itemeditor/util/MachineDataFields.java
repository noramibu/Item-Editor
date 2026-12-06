package me.noramibu.itemeditor.util;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import me.noramibu.itemeditor.editor.ItemEditorState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NumericTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class MachineDataFields {
    public record Field(String tag, String labelKey, boolean floating) {
        public String read(ItemEditorState.SpecialData state) {
            return state.machineValues.getOrDefault(tag, "");
        }
        public void write(ItemEditorState.SpecialData state, String value) {
            state.machineValues.put(tag, value);
        }
    }

    public record Machine(BlockEntityType<?> type, String titleKey, List<Field> fields) {}

    private static final Set<String> COOKING_PATHS = Set.of("furnace", "smoker", "blast_furnace");
    private static final List<Field> COOKING = List.of(field("cooking_time_spent", false), field("cooking_total_time", false),
            field("lit_time_remaining", false), field("lit_total_time", false), field("speed_multiplier", true));
    private static final List<Field> BREWING = List.of(field("BrewTime", false), field("Fuel", false), field("total_brew_time", false),
            field("total_fuel", false), field("speed_multiplier", true));

    private static final List<Field> ALL_FIELDS = Stream.concat(COOKING.stream(), BREWING.stream()).distinct().toList();

    private MachineDataFields() {}

    private static Field field(String tag, boolean floating) {
        return new Field(tag, "special.machine." + tag, floating);
    }

    public static List<Field> all() {
        return ALL_FIELDS;
    }

    public static Machine machine(ItemStack stack) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        Identifier id = data == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(data.type());
        if (data == null) {
            String path = stack.is(Items.FURNACE)
                    ? "furnace"
                    : stack.is(Items.SMOKER)
                            ? "smoker"
                            : stack.is(Items.BLAST_FURNACE) ? "blast_furnace" : stack.is(Items.BREWING_STAND) ? "brewing_stand" : "";
            if (!path.isEmpty()) id = Identifier.withDefaultNamespace(path);
        }
        if (id == null || !id.getNamespace().equals("minecraft")) return null;
        boolean brewing = id.getPath().equals("brewing_stand");
        if (!brewing && !COOKING_PATHS.contains(id.getPath())) return null;
        return new Machine(BuiltInRegistries.BLOCK_ENTITY_TYPE.getValue(id), brewing ? "special.machine.brewing_title" : "special.machine.cooking_title",
                brewing ? BREWING : COOKING);
    }

    public static void read(ItemStack stack, ItemEditorState.SpecialData state) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) return;
        Machine machine = machine(stack);
        if (machine == null) return;
        var tag = data.copyTagWithoutId();
        for (Field field : machine.fields()) {
            var value = tag.get(field.tag());
            if (value instanceof NumericTag number)
                field.write(state, field.floating() ? ValidationUtil.trimTrailingZeros(number.floatValue()) : Integer.toString(number.intValue()));
        }
    }
}
