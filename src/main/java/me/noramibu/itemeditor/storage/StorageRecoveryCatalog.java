package me.noramibu.itemeditor.storage;

import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class StorageRecoveryCatalog {
    private static final Logger LOGGER = LoggerFactory.getLogger(StorageRecoveryCatalog.class);

    private StorageRecoveryCatalog() {}

    static SavedItemStorageService.RecoveryBackup read(Path source) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(source, BasicFileAttributes.class);
        Path metadata = metadataPath(source);
        try {
            if (Files.isRegularFile(metadata) && Files.size(metadata) <= 65536L) {
                CompoundTag tag;
                try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(metadata)))) {
                    tag = NbtIo.read(input, NbtAccounter.create(1024L * 1024L));
                }
                if (tag == null) throw new IOException("Recovery metadata root is missing");
                if (tag.getIntOr("schemaVersion", 0) == 1 && tag.getStringOr("source", "").equals(source.getFileName().toString())
                        && tag.getLongOr("sourceBytes", -1L) == attributes.size()
                        && tag.getStringOr("sourceModified", "").equals(attributes.lastModifiedTime().toString())) {
                    int items = tag.getIntOr("items", -1);
                    String label = tag.getStringOr("label", "");
                    if (items >= 0 && items <= StorageConstants.PAGE_SIZE && label.length() <= 8192) {
                        return new SavedItemStorageService.RecoveryBackup(source.getFileName().toString(), label, tag.getLongOr("createdAt", 0L), items);
                    }
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.debug("[Item Editor] Rebuilding recovery metadata '{}'", metadata, failure);
        }
        CompoundTag backup = AtomicFileUtil.readNbtStrict(source);
        if (!backup.getStringOr("backupType", "").equals("storage_page")) return null;
        var result = describe(source, backup);
        write(source, backup);
        return result;
    }

    static void write(Path source, CompoundTag backup) {
        try {
            var result = describe(source, backup);
            BasicFileAttributes attributes = Files.readAttributes(source, BasicFileAttributes.class);
            CompoundTag tag = new CompoundTag();
            tag.putInt("schemaVersion", 1);
            tag.putString("source", result.id());
            tag.putLong("sourceBytes", attributes.size());
            tag.putString("sourceModified", attributes.lastModifiedTime().toString());
            tag.putString("label", result.label());
            tag.putLong("createdAt", result.createdAt());
            tag.putInt("items", result.items());
            AtomicFileUtil.writeNbt(metadataPath(source), tag, false);
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("[Item Editor] Could not cache recovery metadata '{}'", source, failure);
        }
    }

    static Path metadataPath(Path source) {
        return source.resolveSibling(source.getFileName() + ".meta.nbt");
    }

    private static SavedItemStorageService.RecoveryBackup describe(Path source, CompoundTag backup) {
        String label = backup.getStringOr("note", "Storage page");
        String name = backup.getCompoundOrEmpty("page").getStringOr("namePlain", "");
        if (!name.isBlank()) label += ": " + name;
        return new SavedItemStorageService.RecoveryBackup(source.getFileName().toString(), label, backup.getLongOr("backupAt", 0L),
                backup.getListOrEmpty("items").size());
    }
}
