package me.noramibu.itemeditor.storage;

import com.mojang.serialization.DataResult;
import io.netty.buffer.Unpooled;
import me.noramibu.itemeditor.util.ItemStackMigration;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

final class StorageItemDecoder {

    private StorageItemDecoder() {}

    static StoredItem decode(CompoundTag original, int dataVersion, RegistryAccess access, boolean previewFallback) {
        String id = original.getStringOr("id", "minecraft:barrier");
        try {
            int current = StorageMetadataUtil.currentDataVersion();
            var migration = ItemStackMigration.migrate(original, dataVersion, current);
            if (migration.status() == ItemStackMigration.Status.FUTURE) {
                return StoredItem.unavailable(id, "Saved data version " + migration.sourceVersion() + " is newer than " + current);
            }
            if (migration.failure() != null) throw migration.failure();
            CompoundTag tag = migration.status() == ItemStackMigration.Status.UNCHANGED ? migration.original().copy() : migration.upgraded();
            if (tag == null) return StoredItem.unavailable(id, "Data migration did not return an item compound");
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
        return RawItemDataUtil.decodeItemTag(tag, access);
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
