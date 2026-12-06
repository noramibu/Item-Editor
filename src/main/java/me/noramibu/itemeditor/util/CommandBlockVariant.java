package me.noramibu.itemeditor.util;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntityType;

public enum CommandBlockVariant {
    IMPULSE(Items.COMMAND_BLOCK, "normal", "impulse"), CHAIN(Items.CHAIN_COMMAND_BLOCK, "chain", "chain"), REPEATING(Items.REPEATING_COMMAND_BLOCK, "repeating",
            "repeating");

    private static final CommandBlockVariant[] VARIANTS = values();

    private final Item item;
    private final String itemId;
    private final String labelKey;
    private final String modeKey;

    CommandBlockVariant(Item item, String label, String mode) {
        this.item = item;
        this.itemId = BuiltInRegistries.ITEM.getKey(item).toString();
        this.labelKey = "special.command_block.type." + label;
        this.modeKey = "special.command_block.mode." + mode;
    }

    public Item item() {
        return this.item;
    }

    public String itemId() {
        return this.itemId;
    }

    public String labelKey() {
        return this.labelKey;
    }

    public String modeKey() {
        return this.modeKey;
    }

    public static CommandBlockVariant fromItemId(String itemId) {
        for (CommandBlockVariant variant : VARIANTS) {
            if (variant.itemId.equals(itemId)) return variant;
        }
        return null;
    }

    public static CommandBlockVariant fromStack(ItemStack stack) {
        for (CommandBlockVariant variant : VARIANTS) {
            if (stack.is(variant.item)) return variant;
        }
        return null;
    }

    public static CommandBlockVariant forEditor(ItemStack stack) {
        CommandBlockVariant variant = fromStack(stack);
        if (variant != null) return variant;

        var blockEntityData = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return blockEntityData != null && blockEntityData.type() == BlockEntityType.COMMAND_BLOCK ? IMPULSE : null;
    }
}
