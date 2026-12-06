package me.noramibu.itemeditor.storage;

import com.mojang.serialization.Lifecycle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;

public final class VanillaStorageRegistries {

    private static CompletableFuture<RegistryAccess.Frozen> cached;

    private VanillaStorageRegistries() {}

    public static synchronized CompletableFuture<RegistryAccess.Frozen> load() {
        if (cached == null || cached.isCompletedExceptionally()) {
            cached = CompletableFuture.supplyAsync(VanillaStorageRegistries::create, Util.backgroundExecutor());
        }
        return cached;
    }

    public static void bindUninitializedItemComponents(RegistryAccess registries) {
        var items = registries.lookupOrThrow(Registries.ITEM);
        BuiltInRegistries.ITEM.listElements().filter(item -> !item.areComponentsBound())
                .forEach(item -> item.bindComponents(items.getOrThrow(item.key()).components()));
    }

    public static ItemStack preview(ItemStack stack, RegistryAccess registries) {
        return new ItemStack(registries.lookupOrThrow(Registries.ITEM).getOrThrow(stack.typeHolder().unwrapKey().orElseThrow()), stack.getCount(),
                stack.getComponentsPatch());
    }

    private static RegistryAccess.Frozen create() {
        RegistryAccess.Frozen base = new RegistryAccess.ImmutableRegistryAccess(
                BuiltInRegistries.REGISTRY.stream().map(VanillaStorageRegistries::copy).toList()).freeze();
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            TagLoader.loadTagsForExistingRegistries(resources, base).forEach(Registry.PendingTags::apply);
            var entries = new ArrayList<>(RegistryDataLoader.WORLD_REGISTRIES);
            entries.addAll(RegistryDataLoader.DIMENSION_REGISTRIES);
            RegistryAccess.Frozen dynamic = RegistryDataLoader.load(resources, base.listRegistries().toList(), entries, Util.backgroundExecutor()).join();
            RegistryAccess.Frozen combined = new RegistryAccess.ImmutableRegistryAccess(Stream.concat(base.registries(), dynamic.registries())).freeze();
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(combined).forEach(DataComponentInitializers.PendingComponents::apply);
            return combined;
        }
    }

    private static <T> Registry<T> copy(Registry<T> source) {
        var registry = new MappedRegistry<T>(source.key(), Lifecycle.stable(), false);
        source.listElements().forEach(entry -> registry.register(entry.key(), entry.value(), RegistrationInfo.BUILT_IN));
        return registry.freeze();
    }
}
