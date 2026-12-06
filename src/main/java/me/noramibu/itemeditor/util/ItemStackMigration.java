package me.noramibu.itemeditor.util;

import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.entity.EquipmentSlot;
import org.jspecify.annotations.Nullable;

public final class ItemStackMigration {
    private static final int OPTIONAL_SOUND_DATA_VERSION = 5125;

    private ItemStackMigration() {}

    public static @Nullable String futureVersionError(int source, int current) {
        return isFutureVersion(source, current) ? ItemEditorText.str("import.future_data_version", source, current) : null;
    }

    public static Result migrate(CompoundTag item, int from, int to) {
        return migrate(null, item, from, to, Mode.VANILLA_STACK);
    }

    public static Result migrate(@Nullable DataFixer fixer, CompoundTag item, int from, int to) {
        return migrate(fixer, item, from, to, Mode.STACK);
    }

    public static Result migrateHotbarItem(@Nullable DataFixer fixer, CompoundTag item, int from, int to) {
        return migrate(fixer, item, from, to, Mode.HOTBAR);
    }

    private static Result migrate(@Nullable DataFixer fixer, CompoundTag item, int from, int to, Mode mode) {
        if (isFutureVersion(from, to)) return new Result(Status.FUTURE, item, from, from, null, null);
        if (from <= 0 || from >= to) return new Result(Status.UNCHANGED, item, from, from, null, null);
        try {
            DataFixer activeFixer = mode == Mode.VANILLA_STACK ? DataFixers.getDataFixer() : fixer;
            if (activeFixer == null) return new Result(Status.NO_FIXER, item, from, from, null, null);
            CompoundTag copy = item.copy();
            Tag upgraded = mode == Mode.HOTBAR
                    ? fixHotbarItem(activeFixer, copy, from, to)
                    : activeFixer.update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, copy), from, to).getValue();
            if (upgraded instanceof CompoundTag stack) {
                if (stack.contains("DataVersion") && stack.contains("id")) {
                    stack.putInt("DataVersion", to);
                }
                if (from < OPTIONAL_SOUND_DATA_VERSION && to >= OPTIONAL_SOUND_DATA_VERSION) {
                    removeLegacySilentSounds(stack);
                }
                return new Result(Status.UPGRADED, item, from, to, stack, null);
            }
            return new Result(Status.INVALID, item, from, from, null, null);
        } catch (RuntimeException failure) {
            return new Result(Status.FAILED, item, from, from, null, failure);
        }
    }

    private enum Mode {
        STACK, VANILLA_STACK, HOTBAR
    }

    private static boolean isFutureVersion(int source, int current) {
        return current > 0 && source > current;
    }

    private static @Nullable CompoundTag fixHotbarItem(DataFixer fixer, CompoundTag item, int from, int to) {
        ListTag row = new ListTag();
        row.add(item);
        CompoundTag hotbar = new CompoundTag();
        hotbar.put("0", row);
        return DataFixTypes.HOTBAR.update(fixer, hotbar, from, to).getListOrEmpty("0").getCompound(0).orElse(null);
    }

    public enum Status {
        UNCHANGED, FUTURE, NO_FIXER, INVALID, FAILED, UPGRADED
    }

    public record Result(Status status, CompoundTag original, int sourceVersion, int effectiveVersion, @Nullable CompoundTag upgraded,
            @Nullable RuntimeException failure) {}

    private static void removeLegacySilentSounds(Tag item) {
        if (!(item instanceof CompoundTag stack)) {
            return;
        }
        stack.getCompound("components").ifPresent(components -> {
            components.getCompound("minecraft:consumable").ifPresent(value -> removeSilentReference(value, "sound"));
            components.getCompound("minecraft:equippable").ifPresent(value -> {
                removeSilentReference(value, "equip_sound");
                removeSilentReference(value, "shearing_sound");
            });
            ItemStackNbt.directChildren(components, false).forEach(ItemStackMigration::removeLegacySilentSounds);
            removeLegacyEntityEquipmentSounds(components.get("minecraft:entity_data"));
            components.getCompound("minecraft:block_entity_data").ifPresent(data -> {
                String id = data.getStringOr("id", "");
                if (id.equals("minecraft:jukebox") || id.equals("jukebox")) {
                    removeLegacySilentSounds(data.get("RecordItem"));
                }
            });
            for (Tag entry : components.getListOrEmpty("minecraft:bees")) {
                if (entry instanceof CompoundTag bee) {
                    removeLegacyEntityEquipmentSounds(bee.get("entity_data"));
                }
            }
        });
    }

    private static void removeLegacyEntityEquipmentSounds(Tag tag) {
        if (!(tag instanceof CompoundTag entity)) {
            return;
        }
        entity.getCompound("equipment").ifPresent(equipment -> {
            for (EquipmentSlot slot : EquipmentSlot.VALUES) {
                removeLegacySilentSounds(equipment.get(slot.getSerializedName()));
            }
        });
        entity.getListOrEmpty("Passengers").forEach(ItemStackMigration::removeLegacyEntityEquipmentSounds);
    }

    private static void removeSilentReference(CompoundTag component, String field) {
        String id = component.getStringOr(field, "");
        if (id.equals("minecraft:intentionally_empty") || id.equals("intentionally_empty")) {
            component.remove(field);
        }
    }
}
