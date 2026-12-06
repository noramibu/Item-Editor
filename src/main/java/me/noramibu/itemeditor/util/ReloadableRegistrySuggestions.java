package me.noramibu.itemeditor.util;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.util.Util;

public final class ReloadableRegistrySuggestions {
    private static final Map<String, List<String>> VANILLA_IDS = new ConcurrentHashMap<>();

    private ReloadableRegistrySuggestions() {}

    public static <T> CompletableFuture<Result> request(Minecraft minecraft, HolderLookup.Provider access, ResourceKey<Registry<T>> key, String directory) {
        var server = minecraft.getSingleplayerServer();
        if (server == null) {
            return exposedOrVanilla(access, key, directory);
        }

        return server.submit(() -> fromLookup(server.reloadableRegistries().lookup(), key, Source.INTEGRATED_SERVER)).exceptionally(error -> Optional.empty())
                .thenComposeAsync(result -> result.isPresent() ? CompletableFuture.completedFuture(result.get()) : exposedOrVanilla(access, key, directory),
                        minecraft);
    }

    static <T> Optional<Result> fromLookup(HolderLookup.Provider access, ResourceKey<Registry<T>> key, Source source) {
        return access.lookup(key).map(registry -> new Result(registry.listElementIds().map(id -> id.identifier().toString()).sorted().toList(), source));
    }

    static List<String> vanillaIds(String directory) {
        return VANILLA_IDS.computeIfAbsent(directory, ReloadableRegistrySuggestions::readVanillaIds);
    }

    private static <T> CompletableFuture<Result> exposedOrVanilla(HolderLookup.Provider access, ResourceKey<Registry<T>> key, String directory) {
        return fromLookup(access, key, Source.SESSION_REGISTRY).map(CompletableFuture::completedFuture)
                .orElseGet(() -> CompletableFuture.supplyAsync(() -> new Result(vanillaIds(directory), Source.VANILLA), Util.backgroundExecutor()));
    }

    private static List<String> readVanillaIds(String directory) {
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            String prefix = directory + "/";
            return resources.listResources(directory, id -> id.getPath().endsWith(".json")).keySet().stream()
                    .map(id -> RegistryUtil.resourceId(id, prefix, ".json")).filter(Objects::nonNull).sorted().toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    public enum Source {
        INTEGRATED_SERVER("common.registry_hints.integrated"), SESSION_REGISTRY("common.registry_hints.session"), VANILLA("common.registry_hints.vanilla");

        private final String hintKey;

        Source(String hintKey) {
            this.hintKey = hintKey;
        }

        public String hint() {
            return ItemEditorText.str(this.hintKey);
        }
    }

    public record Result(List<String> ids, Source source) {}
}
