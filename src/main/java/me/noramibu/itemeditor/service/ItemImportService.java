package me.noramibu.itemeditor.service;

import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import me.noramibu.itemeditor.storage.StorageMetadataUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;

public final class ItemImportService {
    private static final int HOTBAR_SLOT_COUNT = 9;
    private static final int DEFAULT_HOTBAR_DATA_VERSION = 1343;

    public RawItemDataUtil.ParseResult parseText(String input, RegistryAccess registryAccess) {
        return RawItemDataUtil.parseFlexible(input, registryAccess);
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
            if (stacks.size() > 1) {
                return ImportResult.successMany(stacks, ItemEditorText.str("import.multi_success", stacks.size()));
            }
            if (stacks.size() == 1) {
                return ImportResult.success(stacks.getFirst(), ItemEditorText.str("import.success"));
            }
            CompoundTag item = tag.getCompound("item").orElse(tag);
            int currentVersion = StorageMetadataUtil.currentDataVersion();
            int sourceVersion = NbtUtils.getDataVersion(item, NbtUtils.getDataVersion(tag, currentVersion));
            CompoundTag upgraded = upgradeItem(item, fixerUpper, sourceVersion, currentVersion);
            return this.resultFromParse(RawItemDataUtil.parseTagFlexible(upgraded == item ? tag : upgraded, registryAccess));
        } catch (RuntimeException exception) {
            return ImportResult.failure(ItemEditorText.str("import.parse_failed", exception.getMessage()));
        }
    }

    ImportResult resultFromParse(RawItemDataUtil.ParseResult parseResult) {
        if (parseResult == null || !parseResult.success()) {
            String error = parseResult == null ? ItemEditorText.str("raw.unknown_error") : parseResult.error();
            return ImportResult.failure(ItemEditorText.str("import.parse_failed", error));
        }
        ItemStack stack = parseResult.stack().copy();
        if (stack.isEmpty()) {
            return ImportResult.failure(ItemEditorText.str("import.empty_item"));
        }
        return ImportResult.success(stack, ItemEditorText.str("import.success"));
    }

    private List<ItemStack> extractHotbarStacks(CompoundTag tag, RegistryAccess registryAccess, DataFixer fixerUpper) {
        if (!this.hasHotbarList(tag)) {
            return List.of();
        }

        int current = StorageMetadataUtil.currentDataVersion();
        int version = hotbarDataVersion(tag);
        if (fixerUpper != null && version < current) {
            tag = DataFixTypes.HOTBAR.updateToCurrentVersion(fixerUpper, tag.copy(), version);
        }
        List<ItemStack> stacks = new ArrayList<>();
        for (int index = 0; index < HOTBAR_SLOT_COUNT; index++) {
            Tag hotbarEntry = tag.get(Integer.toString(index));
            if (hotbarEntry instanceof ListTag list) {
                stacks.addAll(this.parseItemList(list, registryAccess, null, current));
            }
        }
        return stacks;
    }

    private boolean hasHotbarList(CompoundTag tag) {
        for (int index = 0; index < HOTBAR_SLOT_COUNT; index++) {
            if (tag.get(Integer.toString(index)) instanceof ListTag) {
                return true;
            }
        }
        return false;
    }

    static int hotbarDataVersion(CompoundTag tag) {
        int fallback = StorageMetadataUtil.currentDataVersion();
        for (String key : tag.keySet()) {
            if (tag.get(key) instanceof ListTag items
                    && items.stream().anyMatch(item -> item instanceof CompoundTag compound && RawItemDataUtil.isLegacyItem(compound))) {
                fallback = DEFAULT_HOTBAR_DATA_VERSION;
                break;
            }
        }
        return NbtUtils.getDataVersion(tag, fallback);
    }

    private List<ItemStack> extractItemsList(CompoundTag tag, RegistryAccess registryAccess, DataFixer fixerUpper) {
        int currentVersion = StorageMetadataUtil.currentDataVersion();
        int sourceVersion = NbtUtils.getDataVersion(tag, currentVersion);
        return tag.getList("Items").map(list -> this.parseItemList(list, registryAccess, fixerUpper, sourceVersion)).orElseGet(List::of);
    }

    private List<ItemStack> parseItemList(ListTag list, RegistryAccess registryAccess, DataFixer fixerUpper, int sourceVersion) {
        int currentVersion = StorageMetadataUtil.currentDataVersion();
        List<SlottedStack> slottedStacks = new ArrayList<>();
        for (int index = 0; index < list.size(); index++) {
            Tag entry = list.get(index);
            if (!(entry instanceof CompoundTag itemTag)) {
                throw new IllegalArgumentException("Item " + (index + 1) + " is not an item compound");
            }
            if (itemTag.isEmpty()) {
                continue;
            }
            int slot = itemTag.getByte("Slot").map(Byte::intValue).orElse(index);
            CompoundTag upgraded = upgradeItem(itemTag, fixerUpper, sourceVersion, currentVersion);
            ItemStack stack = decodeItemStack(upgraded, registryAccess).getOrThrow();
            if (!stack.isEmpty()) {
                slottedStacks.add(new SlottedStack(slot, stack));
            }
        }
        slottedStacks.sort(Comparator.comparingInt(SlottedStack::slot));
        return slottedStacks.stream().map(SlottedStack::stack).toList();
    }

    private static CompoundTag upgradeItem(CompoundTag item, DataFixer fixer, int sourceVersion, int currentVersion) {
        if (sourceVersion <= 0 || sourceVersion >= currentVersion) {
            return item;
        }
        if (fixer == null) {
            throw new IllegalArgumentException("Item requires a data version upgrade before import");
        }
        Tag upgraded = fixer.update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, item.copy()), sourceVersion, currentVersion).getValue();
        if (upgraded instanceof CompoundTag compound) {
            return compound;
        }
        throw new IllegalArgumentException("Could not upgrade item data");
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
        public static ImportResult success(ItemStack stack, String message) {
            return new ImportResult(true, stack.copy(), List.of(stack.copy()), message);
        }

        public static ImportResult successMany(List<ItemStack> stacks, String message) {
            List<ItemStack> copies = stacks.stream().filter(stack -> stack != null && !stack.isEmpty()).map(ItemStack::copy).toList();
            return new ImportResult(true, ItemStack.EMPTY, copies, message);
        }

        public static ImportResult failure(String message) {
            return new ImportResult(false, ItemStack.EMPTY, List.of(), message);
        }

        public boolean hasManyStacks() {
            return this.stacks.size() > 1;
        }
    }
}
