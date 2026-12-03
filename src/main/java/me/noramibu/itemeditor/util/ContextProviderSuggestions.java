package me.noramibu.itemeditor.util;

import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;

public final class ContextProviderSuggestions {
    private ContextProviderSuggestions() {}

    private static final class Vanilla {
        private static final List<String> INTS = load("context_int_provider");
        private static final List<String> FLOATS = load("context_float_provider");
    }

    public static List<String> ids(RegistryAccess access, boolean floating) {
        var registry = access.lookup(floating ? Registries.CONTEXT_FLOAT_PROVIDER : Registries.CONTEXT_INT_PROVIDER);
        Stream<String> synced = registry.stream().flatMap(value -> value.keySet().stream()).map(Object::toString);
        return Stream.concat(synced, (floating ? Vanilla.FLOATS : Vanilla.INTS).stream()).distinct().sorted().toList();
    }

    private static List<String> load(String directory) {
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            return resources.listResources(directory, id -> id.getPath().endsWith(".json")).keySet().stream()
                    .map(id -> RegistryUtil.resourceId(id, directory + "/", ".json")).sorted().toList();
        }
    }
}
