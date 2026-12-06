package me.noramibu.itemeditor.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.advancements.predicates.BlockPredicate;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.AdventureModePredicate;

public final class AdventurePredicateUtil {
    private AdventurePredicateUtil() {}

    public static List<CompoundTag> read(AdventureModePredicate predicate, RegistryAccess registries) {
        Tag encoded = AdventureModePredicate.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), predicate).getOrThrow();
        List<CompoundTag> entries = new ArrayList<>();
        if (encoded instanceof CompoundTag entry) {
            if (!entry.isEmpty()) entries.add(entry.copy());
        } else if (encoded instanceof ListTag list) {
            for (Tag tag : list) {
                if (tag instanceof CompoundTag entry && !entry.isEmpty()) entries.add(entry.copy());
            }
        }
        return entries;
    }

    public static String label(CompoundTag entry) {
        Tag blocks = entry.get("blocks");
        if (blocks instanceof StringTag string) {
            return string.value();
        }
        return blocks == null ? "*" : blocks.toString();
    }

    public static Map<String, List<String>> properties(CompoundTag entry, RegistryAccess registries) {
        var predicate = BlockPredicate.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), entry).result();
        Map<String, List<String>> common = new LinkedHashMap<>();
        if (predicate.isEmpty() || predicate.get().blocks().isEmpty()) return common;
        boolean first = true;
        for (var holder : predicate.get().blocks().get()) {
            Map<String, List<String>> current = new LinkedHashMap<>();
            for (BlockStateField field : BlockStateField.forBlock(holder.value())) {
                current.put(field.name(), field.values());
            }
            if (first) common.putAll(current);
            else {
                common.keySet().retainAll(current.keySet());
                common.replaceAll((key, values) -> values.stream().filter(current.get(key)::contains).toList());
            }
            if (common.isEmpty()) break;
            first = false;
        }
        common.values().removeIf(List::isEmpty);
        return common;
    }

    public static void setProperty(CompoundTag entry, String name, String value) {
        CompoundTag state = entry.getCompoundOrEmpty("state").copy();
        if (value.isEmpty()) state.remove(name);
        else state.putString(name, value);
        if (state.isEmpty()) entry.remove("state");
        else entry.put("state", state);
    }
}
