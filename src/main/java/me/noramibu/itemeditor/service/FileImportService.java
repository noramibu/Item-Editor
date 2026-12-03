package me.noramibu.itemeditor.service;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.datafixers.DataFixer;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import me.noramibu.itemeditor.storage.SavedItemStorageService.ExternalPageImport;
import me.noramibu.itemeditor.util.ItemEditorText;
import me.noramibu.itemeditor.util.RawItemDataUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

public final class FileImportService {
    private FileImportService() {}

    public static Preview read(Path path, RegistryAccess access, DataFixer fixer, BooleanSupplier cancelled, Consumer<Component> progress) throws IOException {
        checkCancelled(cancelled);
        progress.accept(ItemEditorText.tr("import.reading"));
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".nbt") && !name.endsWith(".snbt") && !name.endsWith(".json") && !name.endsWith(".txt")) {
            throw new IOException("Choose an NBT, SNBT, JSON, or TXT file.");
        }
        StoragePageImportService.checkSourceSize(path);
        CompoundTag root = readRoot(path, name.endsWith(".nbt"), cancelled);
        checkCancelled(cancelled);
        if (root.getStringOr("backupType", "").equals("storage_page")) {
            var page = StoragePageImportService.decode(root, access, fixer, cancelled,
                    count -> progress.accept(ItemEditorText.tr("import.decoding_items", count)));
            checkCancelled(cancelled);
            return new Preview(page, null);
        }
        progress.accept(ItemEditorText.tr("import.decoding"));
        var items = new ItemImportService().resultFromTag(root, access, fixer);
        checkCancelled(cancelled);
        if (!items.success()) {
            LoggerFactory.getLogger(FileImportService.class).warn("Item import rejected: {}", bounded(items.message(), 16000));
            throw new IOException("Cannot decode this item file. Check the format and Minecraft version. Details are in the log.");
        }
        return new Preview(null, items);
    }

    private static CompoundTag readRoot(Path path, boolean binaryAllowed, BooleanSupplier cancelled) throws IOException {
        if (binaryAllowed && isBinaryNbt(path)) {
            try {
                return StoragePageImportService.readTag(path);
            } catch (IOException | RuntimeException failure) {
                try {
                    return readTextRoot(path, cancelled);
                } catch (IOException textFailure) {
                    failure.addSuppressed(textFailure);
                    throw failure;
                }
            }
        }
        return readTextRoot(path, cancelled);
    }

    private static CompoundTag readTextRoot(Path path, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        String text = readText(path);
        checkCancelled(cancelled);
        try {
            return RawItemDataUtil.parseImportCompound(text);
        } catch (CommandSyntaxException | RuntimeException failure) {
            throw new IOException("Cannot parse this item file as SNBT or JSON.", failure);
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new CancellationException();
    }

    private static String readText(Path path) throws IOException {
        StoragePageImportService.checkSourceSize(path);
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(StoragePageImportService.MAX_IMPORT_BYTES + 1);
            if (bytes.length > StoragePageImportService.MAX_IMPORT_BYTES) throw new IOException("Import file is too large (maximum 64 MiB).");
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        }
    }

    private static boolean isBinaryNbt(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            int first = input.read();
            return first == 10 || first == 0x1f;
        }
    }

    public static String errorMessage(Throwable failure) {
        while (failure instanceof CompletionException && failure.getCause() != null) {
            failure = failure.getCause();
        }
        LoggerFactory.getLogger(FileImportService.class).warn("File import failed: {}: {}", failure.getClass().getSimpleName(),
                bounded(failure.getMessage(), 16000));
        return failure instanceof IOException ? bounded(failure.getMessage(), 240) : "Unable to import this file. Details are in the log.";
    }

    private static String bounded(String text, int length) {
        if (text == null || text.isBlank()) return "Unable to read the file.";
        String clean = text.replace('\n', ' ').replace('\r', ' ');
        return clean.length() <= length ? clean : clean.substring(0, length) + "...";
    }

    public record Preview(ExternalPageImport page, ItemImportService.ImportResult items) {}
}
