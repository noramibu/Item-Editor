package me.noramibu.itemeditor.util;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;

public final class ContextProviderSuggestions {
    private ContextProviderSuggestions() {}

    public static CompletableFuture<ReloadableRegistrySuggestions.Result> request(Minecraft minecraft, RegistryAccess access, boolean floating) {
        return floating
                ? ReloadableRegistrySuggestions.request(minecraft, access, Registries.CONTEXT_FLOAT_PROVIDER, "context_float_provider")
                : ReloadableRegistrySuggestions.request(minecraft, access, Registries.CONTEXT_INT_PROVIDER, "context_int_provider");
    }
}
