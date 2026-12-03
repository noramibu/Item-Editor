package me.noramibu.itemeditor.storage;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import io.netty.buffer.Unpooled;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;

final class StorageItemDecoder {

    private StorageItemDecoder() {}

    static StoredItem decode(CompoundTag original, int dataVersion, RegistryAccess access, boolean previewFallback) {
        String id = original.getStringOr("id", "minecraft:barrier");
        try {
            int current = StorageMetadataUtil.currentDataVersion();
            if (dataVersion > current && current > 0) {
                return StoredItem.unavailable(id, "Saved data version " + dataVersion + " is newer than " + current);
            }
            CompoundTag tag = original.copy();
            if (dataVersion > 0 && current > dataVersion) {
                Tag updated = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, tag), dataVersion, current).getValue();
                if (!(updated instanceof CompoundTag compound)) {
                    return StoredItem.unavailable(id, "Data migration did not return an item compound");
                }
                tag = compound;
            }
            DataResult<ItemStack> decoded = parse(tag, access).flatMap(stack -> validateNetwork(stack, access));
            ItemStack stack = decoded.result().orElse(ItemStack.EMPTY);
            if (!stack.isEmpty()) {
                return StoredItem.available(stack);
            }
            String error = decoded.error().map(DataResult.Error::message).orElse("Item decoded as empty");
            if (previewFallback) {
                try {
                    RegistryAccess vanilla = VanillaStorageRegistries.load().join();
                    DataResult<ItemStack> fallback = parse(tag, vanilla);
                    ItemStack preview = fallback.result().orElse(ItemStack.EMPTY);
                    if (!preview.isEmpty()) {
                        return StoredItem.unavailable(VanillaStorageRegistries.preview(preview, vanilla), error);
                    }
                    error += "\n\n" + fallback.error().map(DataResult.Error::message).orElse("Vanilla preview decoded as empty");
                } catch (RuntimeException exception) {
                    error += "\n\n" + message(exception);
                }
            }
            return StoredItem.unavailable(id, error);
        } catch (RuntimeException exception) {
            return StoredItem.unavailable(id, message(exception));
        }
    }

    private static DataResult<ItemStack> parse(CompoundTag tag, RegistryAccess access) {
        if (RawItemDataUtil.isLegacyItem(tag)) {
            return DataResult.error(() -> "Legacy item data requires migration before decoding");
        }
        try {
            return ItemStack.CODEC.parse(access.createSerializationContext(NbtOps.INSTANCE), tag);
        } catch (RuntimeException exception) {
            return DataResult.error(() -> message(exception));
        }
    }

    private static DataResult<ItemStack> validateNetwork(ItemStack stack, RegistryAccess access) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), access);
        try {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, stack);
            ItemStack.OPTIONAL_STREAM_CODEC.decode(buffer);
            return DataResult.success(stack);
        } catch (RuntimeException exception) {
            return DataResult.error(() -> message(exception));
        } finally {
            buffer.release();
        }
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
