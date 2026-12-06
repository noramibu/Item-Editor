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
import org.jspecify.annotations.Nullable;

public final class ItemStackMigration {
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
}
