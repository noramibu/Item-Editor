package me.noramibu.itemeditor.service;

import com.google.common.io.ByteStreams;
import com.mojang.datafixers.DataFixer;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalItemImport;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalPageImport;
import me.noramibu.itemeditor.storage.StorageConstants;
import me.noramibu.itemeditor.storage.StorageMetadataUtil;
import me.noramibu.itemeditor.util.ItemStackMigration;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StoragePageImportService {
    private static final Logger LOGGER = LoggerFactory.getLogger(StoragePageImportService.class);
    static final int MAX_IMPORT_BYTES = 64 * 1024 * 1024;

    private StoragePageImportService() {}

    static CompoundTag readTag(Path path) throws IOException {
        checkSourceSize(path);
        try (var input = new BufferedInputStream(ByteStreams.limit(Files.newInputStream(path), MAX_IMPORT_BYTES))) {
            input.mark(2);
            boolean compressed = input.read() == 0x1f && input.read() == 0x8b;
            input.reset();
            NbtAccounter accounter = NbtAccounter.create(MAX_IMPORT_BYTES);
            return compressed ? NbtIo.readCompressed(input, accounter) : NbtIo.read(new DataInputStream(input), accounter);
        }
    }

    static void checkSourceSize(Path path) throws IOException {
        if (Files.size(path) > MAX_IMPORT_BYTES) throw new IOException("Import file is too large (maximum 64 MiB).");
    }

    static ExternalPageImport decode(CompoundTag root, RegistryAccess registries, DataFixer fixer, BooleanSupplier cancelled, IntConsumer progress)
            throws IOException {
        if (root == null || !root.getStringOr("backupType", "").equals("storage_page") || root.getIntOr("schemaVersion", 0) != 1) {
            throw new IOException("Not a supported Item Editor storage-page backup.");
        }
        CompoundTag page = root.getCompound("page").orElseThrow(() -> new IOException("Missing page metadata."));
        var entries = root.getList("items").orElseThrow(() -> new IOException("Missing page items."));
        if (entries.size() > StorageConstants.PAGE_SIZE) throw new IOException("Too many items in the page backup.");
        int current = StorageMetadataUtil.currentDataVersion();
        int sourceVersion = root.getIntOr("dataVersion", 0);
        if (sourceVersion <= 0 || sourceVersion > current) {
            throw new IOException("Unsupported backup data version: " + sourceVersion);
        }
        RegistryAccess access = registries == null ? RegistryAccess.EMPTY : registries;
        var slots = new HashSet<Integer>();
        var items = new ArrayList<ExternalItemImport>();
        for (var tag : entries) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            if (!(tag instanceof CompoundTag entry)) throw new IOException("Invalid page item entry.");
            int slot = entry.getIntOr("slotInPage", -1);
            if (slot < 0 || slot >= StorageConstants.PAGE_SIZE || !slots.add(slot)) {
                throw new IOException("Invalid or duplicate page slot: " + slot);
            }
            int version = entry.getIntOr("dataVersion", sourceVersion);
            if (version <= 0) throw new IOException("Unsupported data version in slot " + (slot + 1));
            CompoundTag item = entry.getCompound("item").orElseThrow(() -> new IOException("Missing item in slot " + (slot + 1)));
            ExternalItemImport original = new ExternalItemImport(slot, ItemStack.EMPTY, item.copy(), version);
            if (!original.isPresent()) throw new IOException("Invalid item in slot " + (slot + 1));
            items.add(restoreItem(original, current, fixer, access));
            progress.accept(items.size());
        }
        return new ExternalPageImport(page.getStringOr("name", ""), items);
    }

    private static ExternalItemImport restoreItem(ExternalItemImport original, int current, DataFixer fixer, RegistryAccess access) throws IOException {
        int slot = original.slotInPage();
        var migration = ItemStackMigration.migrate(fixer, original.itemTag(), original.dataVersion(), current);
        CompoundTag item;
        switch (migration.status()) {
            case FUTURE, NO_FIXER -> {
                return original;
            }
            case INVALID -> {
                reportUnavailable(slot, "Data conversion did not return an item compound");
                return original;
            }
            case FAILED -> {
                if (migration.failure() instanceof CancellationException cancelled) throw cancelled;
                reportUnavailable(slot, migration.failure().toString());
                return original;
            }
            case UNCHANGED -> item = migration.original().copy();
            case UPGRADED -> item = migration.upgraded();
            default -> throw new IllegalStateException("Unexpected item migration result: " + migration.status());
        }
        if (RawItemDataUtil.isLegacyItem(item)) throw new IOException("Legacy item data requires conversion in slot " + (slot + 1));
        try {
            var decoded = RawItemDataUtil.decodeItemTag(item, access);
            decoded.error().ifPresent(error -> reportUnavailable(slot, error.message()));
            ItemStack stack = decoded.result().orElse(ItemStack.EMPTY);
            return stack.isEmpty() ? original : new ExternalItemImport(slot, stack, item, migration.effectiveVersion());
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            reportUnavailable(slot, failure.toString());
            return original;
        }
    }

    private static void reportUnavailable(int slot, String message) {
        LOGGER.warn("Storage page import kept unavailable item at slot {}: {}", slot + 1, message.substring(0, Math.min(message.length(), 16000)));
    }
}
