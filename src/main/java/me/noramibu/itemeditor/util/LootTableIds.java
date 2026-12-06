package me.noramibu.itemeditor.util;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;

public final class LootTableIds {

    private LootTableIds() {}

    public static CompletableFuture<ReloadableRegistrySuggestions.Result> request(Minecraft minecraft, RegistryAccess access) {
        return ReloadableRegistrySuggestions.request(minecraft, access, Registries.LOOT_TABLE, "loot_table");
    }
}
