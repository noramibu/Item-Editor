package me.noramibu.itemeditor.service;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.DataResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.UnaryOperator;
import me.noramibu.itemeditor.storage.StorageMetadataUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.ItemStackMigration;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

public final class ItemImportService {
    private static final int HOTBAR_SLOT_COUNT = 9;
    private static final int DEFAULT_HOTBAR_DATA_VERSION = 1343;

    public RawItemDataUtil.ParseResult parseText(String input, RegistryAccess registryAccess) {
        CompoundTag tag;
        try {
            tag = RawItemDataUtil.parseImportCompound(input);
        } catch (CommandSyntaxException | RuntimeException exception) {
            return RawItemDataUtil.parseFlexible(input, registryAccess);
        }
        CompoundTag item = tag.getCompound("item").orElse(tag);
        int current = StorageMetadataUtil.currentDataVersion();
        int source = NbtUtils.getDataVersion(item, NbtUtils.getDataVersion(tag, current));
        var migration = ItemStackMigration.migrate(item, source, current);
        if (migration.status() == ItemStackMigration.Status.FUTURE) {
            return new RawItemDataUtil.ParseResult(null, ItemStackMigration.futureVersionError(source, current), -1, -1);
        }
        if (migration.status() == ItemStackMigration.Status.UNCHANGED) {
            var parsed = RawItemDataUtil.parseTagFlexible(tag, registryAccess);
            if (parsed.success()) return parsed;
            var fallback = RawItemDataUtil.parseFlexible(input, registryAccess);
            return fallback.success() ? fallback : parsed;
        }
        try {
            return RawItemDataUtil.parseTagFlexible(requireMigratedItem(migration, current, "Could not upgrade item data"), registryAccess);
        } catch (RuntimeException exception) {
            return new RawItemDataUtil.ParseResult(null, ItemEditorText.str("import.parse_failed", exception.getMessage()), -1, -1);
        }
    }

    ImportResult resultFromTag(CompoundTag tag, RegistryAccess registryAccess, DataFixer fixerUpper) {
        if (tag != null && tag.getStringOr("backupType", "").equals("storage_page")) {
            return ImportResult.failure(ItemEditorText.str("import.storage_page"));
        }
        try {
            List<ItemStack> stacks = this.extractHotbarStacks(tag, registryAccess, fixerUpper);
            if (stacks.isEmpty()) {
                stacks = this.extractItemsList(tag, registryAccess, fixerUpper);
            }
            if (!stacks.isEmpty()) {
                return ImportResult.successMany(stacks);
            }
            CompoundTag item = tag.getCompound("item").orElse(tag);
            int currentVersion = StorageMetadataUtil.currentDataVersion();
            int sourceVersion = NbtUtils.getDataVersion(item, NbtUtils.getDataVersion(tag, currentVersion));
            var migration = ItemStackMigration.migrate(fixerUpper, item, sourceVersion, currentVersion);
            CompoundTag upgraded = requireMigratedItem(migration, currentVersion, "Could not upgrade item data");
            return this.resultFromParse(
                    RawItemDataUtil.parseTagFlexible(migration.status() == ItemStackMigration.Status.UNCHANGED ? tag : upgraded, registryAccess));
        } catch (RuntimeException exception) {
            return ImportResult.failure(ItemEditorText.str("import.parse_failed", exception.getMessage()));
        }
    }

    ImportResult resultFromParse(RawItemDataUtil.ParseResult parseResult) {
        if (parseResult == null || !parseResult.success()) {
            String error = parseResult == null ? ItemEditorText.str("raw.unknown_error") : parseResult.error();
            return ImportResult.failure(ItemEditorText.str("import.parse_failed", error));
        }
        ItemStack stack = parseResult.stack();
        if (stack.isEmpty()) {
            return ImportResult.failure(ItemEditorText.str("import.empty_item"));
        }
        return ImportResult.success(stack);
    }

    private List<ItemStack> extractHotbarStacks(CompoundTag tag, RegistryAccess registryAccess, DataFixer fixerUpper) {
        int current = StorageMetadataUtil.currentDataVersion();
        int fileVersion = NbtUtils.getDataVersion(tag, 0);
        List<ItemStack> stacks = new ArrayList<>();
        for (int index = 0; index < HOTBAR_SLOT_COUNT; index++) {
            Tag hotbarEntry = tag.get(Integer.toString(index));
            if (hotbarEntry instanceof ListTag list) {
                requireSupportedVersion(fileVersion, current);
                stacks.addAll(this.parseItemList(list, registryAccess,
                        item -> requireMigratedItem(
                                ItemStackMigration.migrateHotbarItem(fixerUpper, item, hotbarItemDataVersion(item, fileVersion, current), current), current,
                                "Could not upgrade hotbar item data")));
            }
        }
        return stacks;
    }

    static int hotbarItemDataVersion(CompoundTag item, int fileVersion, int currentVersion) {
        int entryVersion = NbtUtils.getDataVersion(item, fileVersion);
        if (entryVersion > 0) return entryVersion;
        if (fileVersion > 0) return fileVersion;
        return RawItemDataUtil.isLegacyItem(item) ? DEFAULT_HOTBAR_DATA_VERSION : currentVersion;
    }

    private List<ItemStack> extractItemsList(CompoundTag tag, RegistryAccess registryAccess, DataFixer fixerUpper) {
        int currentVersion = StorageMetadataUtil.currentDataVersion();
        int sourceVersion = NbtUtils.getDataVersion(tag, currentVersion);
        return tag.getList("Items").map(list -> {
            requireSupportedVersion(sourceVersion, currentVersion);
            return this.parseItemList(list, registryAccess,
                    item -> requireMigratedItem(ItemStackMigration.migrate(fixerUpper, item, NbtUtils.getDataVersion(item, sourceVersion), currentVersion),
                            currentVersion, "Could not upgrade item data"));
        }).orElseGet(List::of);
    }

    private List<ItemStack> parseItemList(ListTag list, RegistryAccess registryAccess, UnaryOperator<CompoundTag> upgrade) {
        List<SlottedStack> slottedStacks = new ArrayList<>();
        for (int index = 0; index < list.size(); index++) {
            Tag entry = list.get(index);
            if (!(entry instanceof CompoundTag itemTag)) {
                throw new IllegalArgumentException("Item " + (index + 1) + " is not an item compound");
            }
            if (itemTag.isEmpty()) {
                continue;
            }
            int slot = itemTag.getByte("Slot").map(Byte::toUnsignedInt).orElse(index);
            CompoundTag upgraded = upgrade.apply(itemTag);
            ItemStack stack = decodeItemStack(upgraded, registryAccess).getOrThrow();
            if (!stack.isEmpty()) {
                slottedStacks.add(new SlottedStack(slot, stack));
            }
        }
        slottedStacks.sort(Comparator.comparingInt(SlottedStack::slot));
        return slottedStacks.stream().map(SlottedStack::stack).toList();
    }

    private static void requireSupportedVersion(int sourceVersion, int currentVersion) {
        String versionError = ItemStackMigration.futureVersionError(sourceVersion, currentVersion);
        if (versionError != null) throw new IllegalArgumentException(versionError);
    }

    private static CompoundTag requireMigratedItem(ItemStackMigration.Result result, int current, String invalidItemMessage) {
        return switch (result.status()) {
            case UNCHANGED -> result.original();
            case UPGRADED -> result.upgraded();
            case FUTURE -> throw new IllegalArgumentException(ItemStackMigration.futureVersionError(result.sourceVersion(), current));
            case NO_FIXER -> throw new IllegalArgumentException("Item requires a data version upgrade before import");
            case INVALID -> throw new IllegalArgumentException(invalidItemMessage);
            case FAILED -> throw result.failure();
        };
    }

    static ItemStack parseItemStack(CompoundTag itemTag, RegistryAccess registryAccess) {
        return decodeItemStack(itemTag, registryAccess).result().orElse(ItemStack.EMPTY);
    }

    private static DataResult<ItemStack> decodeItemStack(CompoundTag itemTag, RegistryAccess registryAccess) {
        if (itemTag.isEmpty()) return DataResult.success(ItemStack.EMPTY);
        var decoded = RawItemDataUtil.parseTagFlexible(itemTag, registryAccess);
        return decoded.success() ? DataResult.success(decoded.stack()) : DataResult.error(decoded::error);
    }

    private record SlottedStack(int slot, ItemStack stack) {}

    public record ImportResult(boolean success, ItemStack stack, List<ItemStack> stacks, String message) {
        public static ImportResult success(ItemStack stack) {
            return new ImportResult(true, stack.copy(), List.of(stack.copy()), "");
        }

        public static ImportResult successMany(List<ItemStack> stacks) {
            List<ItemStack> copies = stacks.stream().filter(stack -> stack != null && !stack.isEmpty()).map(ItemStack::copy).toList();
            ItemStack single = copies.size() == 1 ? copies.getFirst().copy() : ItemStack.EMPTY;
            return new ImportResult(true, single, copies, "");
        }

        public static ImportResult failure(String message) {
            return new ImportResult(false, ItemStack.EMPTY, List.of(), message);
        }

        public boolean hasManyStacks() {
            return this.stacks.size() > 1;
        }
    }
}
