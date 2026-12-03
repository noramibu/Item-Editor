package me.noramibu.itemeditor.storage;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public record StoredItem(ItemStack preview, String error) {

    public static StoredItem available(ItemStack stack) {
        return new StoredItem(stack.copy(), "");
    }

    public static StoredItem unavailable(ItemStack preview, String error) {
        return new StoredItem(preview.isEmpty() ? new ItemStack(Items.BARRIER) : preview.copy(),
                error == null || error.isBlank() ? "Saved item is unavailable" : error);
    }

    public static StoredItem unavailable(String itemId, String error) {
        Identifier id = itemId == null ? null : Identifier.tryParse(itemId);
        ItemStack preview = id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
        return unavailable(preview, error);
    }

    public boolean available() {
        return this.error.isEmpty() && !this.preview.isEmpty();
    }

    public StoredItem copy() {
        return new StoredItem(this.preview.copy(), this.error);
    }
}
