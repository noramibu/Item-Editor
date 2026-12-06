package me.noramibu.itemeditor.util;

import java.util.BitSet;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.ItemContainerContents;
import org.jspecify.annotations.Nullable;

final class ItemStackNbt {
    private static final List<ChildPath> NBT_ORDER = List.of(ChildPath.REMAINDER, ChildPath.SULFUR_CUBE, ChildPath.BUNDLE, ChildPath.PROJECTILES,
            ChildPath.CONTAINER);
    private static final ChildPath[] PREVIEW_ORDER = ChildPath.values();

    private ItemStackNbt() {}

    static Stream<CompoundTag> componentPatches(Tag item) {
        if (!(item instanceof CompoundTag stack) || !(stack.get("components") instanceof CompoundTag components)) {
            return Stream.empty();
        }
        return Stream.concat(Stream.of(components), directChildren(components, true).flatMap(ItemStackNbt::componentPatches));
    }

    static Stream<Tag> directChildren(CompoundTag components, boolean allowUnqualified) {
        return NBT_ORDER.stream().flatMap(path -> path.rawChildren(components, allowUnqualified));
    }

    static void forEachChildStack(ItemInstance item, BiConsumer<ItemInstance, String> visitor) {
        for (ChildPath path : PREVIEW_ORDER) {
            path.visitStacks(item, child -> visitor.accept(child, path.previewSuffix));
        }
    }

    static int duplicateContainerSlot(CompoundTag components) {
        if (!(ChildPath.CONTAINER.read(components, true) instanceof ListTag slots) || slots.size() < 2) {
            return -1;
        }
        BitSet seen = new BitSet(256);
        for (Tag entry : slots) {
            if (!(entry instanceof CompoundTag slot) || !(slot.get("slot") instanceof NumericTag number)) continue;
            int index = number.box().intValue();
            if (index >= 0 && index < 256) {
                if (seen.get(index)) return index;
                seen.set(index);
            }
        }
        return -1;
    }

    private enum ChildPath {
        CONTAINER("container"), BUNDLE("bundle_contents"), PROJECTILES("charged_projectiles"), REMAINDER("use_remainder"), SULFUR_CUBE("sulfur_cube_content");

        private final String key;
        private final String qualifiedKey;
        private final String previewSuffix;

        ChildPath(String key) {
            this.key = key;
            this.qualifiedKey = "minecraft:" + key;
            this.previewSuffix = key + " / ";
        }

        private @Nullable Tag read(CompoundTag components, boolean allowUnqualified) {
            Tag value = components.get(this.qualifiedKey);
            return value == null && allowUnqualified ? components.get(this.key) : value;
        }

        private Stream<Tag> rawChildren(CompoundTag components, boolean allowUnqualified) {
            Tag value = this.read(components, allowUnqualified);
            return switch (this) {
                case REMAINDER, SULFUR_CUBE -> Stream.ofNullable(value);
                case BUNDLE, PROJECTILES -> value instanceof ListTag list ? list.stream() : Stream.empty();
                case CONTAINER ->
                    value instanceof ListTag list ? list.stream().flatMap(slot -> slot.asCompound().stream().map(entry -> entry.get("item"))) : Stream.empty();
            };
        }

        private void visitStacks(ItemInstance item, Consumer<ItemInstance> visitor) {
            switch (this) {
                case CONTAINER -> visit(item.get(DataComponents.CONTAINER), ItemContainerContents::nonEmptyItems, visitor);
                case BUNDLE -> visit(item.get(DataComponents.BUNDLE_CONTENTS), BundleContents::items, visitor);
                case PROJECTILES -> visit(item.get(DataComponents.CHARGED_PROJECTILES), ChargedProjectiles::items, visitor);
                case REMAINDER -> {
                    var remainder = item.get(DataComponents.USE_REMAINDER);
                    if (remainder != null) visitor.accept(remainder.convertInto());
                }
                case SULFUR_CUBE -> {
                    var content = item.get(DataComponents.SULFUR_CUBE_CONTENT);
                    if (content != null) visitor.accept(content.absorbedBlockItemStack());
                }
            }
        }

        private static <T> void visit(@Nullable T component, Function<T, ? extends Iterable<? extends ItemInstance>> children, Consumer<ItemInstance> visitor) {
            if (component != null) children.apply(component).forEach(visitor);
        }
    }
}
