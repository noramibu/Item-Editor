package me.noramibu.itemeditor.util;

import static me.noramibu.itemeditor.util.ItemEditorTypes.HANGING_SIGN;
import static me.noramibu.itemeditor.util.ItemEditorTypes.SIGN;

import java.util.Optional;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.SignText;

public final class SignDataUtil {
    private SignDataUtil() {}

    public static CompoundTag legacyTag(ItemStack stack) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return data != null && (data.type() == SIGN || data.type() == HANGING_SIGN) ? data.copyTagWithoutId() : new CompoundTag();
    }

    public static Optional<SignText> text(ItemStack stack, DataComponentType<SignText> type, String legacyKey, RegistryAccess registryAccess) {
        SignText text = stack.get(type);
        if (text != null) {
            return Optional.of(text);
        }
        Tag legacy = legacyTag(stack).get(legacyKey);
        return legacy == null ? Optional.empty() : SignText.CODEC.parse(registryAccess.createSerializationContext(NbtOps.INSTANCE), legacy).result();
    }

    public static boolean waxed(ItemStack stack) {
        return stack.has(DataComponents.WAXED) || legacyTag(stack).getBooleanOr("is_waxed", false);
    }
}
