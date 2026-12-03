package me.noramibu.itemeditor.storage;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

public final class StorageNbtSizeUtil {

    private StorageNbtSizeUtil() {}

    public static int nbtByteSize(CompoundTag tag) {
        if (tag == null) return 0;
        try {
            return (int) Math.max(1L, countedSize(tag, Integer.MAX_VALUE));
        } catch (IOException exception) {
            return Integer.MAX_VALUE;
        }
    }

    private static long countedSize(CompoundTag tag, long limit) throws IOException {
        CountingOutput output = new CountingOutput(limit);
        try (DataOutputStream dataOutput = new DataOutputStream(output)) {
            NbtIo.write(tag, dataOutput);
        }
        return output.count;
    }

    private static final class CountingOutput extends OutputStream {
        private final long limit;
        private long count;

        private CountingOutput(long limit) {
            this.limit = limit;
        }

        @Override
        public void write(int value) throws IOException {
            this.add(1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            this.add(length);
        }

        private void add(int length) throws IOException {
            if (length < 0 || length > this.limit - this.count) throw new IOException("NBT exceeds size budget");
            this.count += length;
        }
    }

    public static final class ImportBudget {
        public static final int MAX_FILES = 4096;
        public static final int MAX_PAGES = 1024;
        public static final int MAX_ITEMS = MAX_PAGES * StorageConstants.PAGE_SIZE;
        public static final long MAX_ENCODED_BYTES = 16L * 1024 * 1024;
        public static final long MAX_ESTIMATED_HEAP_BYTES = 64L * 1024 * 1024;
        private long encodedBytes;
        private long estimatedHeapBytes;
        private int files;
        private int pages;
        private int items;

        public void addFile() {
            if (this.files >= MAX_FILES) throw limit("more than " + MAX_FILES + " source files");
            this.files++;
        }

        public void addPage() {
            if (this.pages >= MAX_PAGES) throw limit("more than " + MAX_PAGES + " pages");
            this.pages++;
        }

        public void addItem() {
            if (this.items >= MAX_ITEMS) throw limit("more than " + MAX_ITEMS + " items");
            this.items++;
        }

        public void addNbt(CompoundTag tag) {
            if (tag == null) return;
            try {
                long encoded = countedSize(tag, MAX_ENCODED_BYTES - this.encodedBytes);
                long estimate = tag.sizeInBytes();
                if (estimate < 0) throw limit("invalid NBT memory estimate");
                this.addBytes(encoded, Math.multiplyExact(estimate, 4L));
            } catch (IOException | ArithmeticException exception) {
                throw limit("more than 16 MiB of NBT data");
            }
        }

        public void addMetadataBytes(long bytes) {
            if (bytes < 0 || bytes > 1024L * 1024) throw limit("page metadata exceeds 1 MiB");
            this.addBytes(bytes, bytes * 4L);
        }

        private void addBytes(long encoded, long heap) {
            if (encoded < 0 || encoded > MAX_ENCODED_BYTES - this.encodedBytes) throw limit("more than 16 MiB of NBT and metadata");
            if (heap < 0 || heap > MAX_ESTIMATED_HEAP_BYTES - this.estimatedHeapBytes) throw limit("more than 64 MiB of estimated NBT memory");
            this.encodedBytes += encoded;
            this.estimatedHeapBytes += heap;
        }

        private static ImportLimitException limit(String detail) {
            return new ImportLimitException(
                    "Import too large; split into smaller batches (" + detail + "). No pages from this import were saved. Source files are unchanged.");
        }
    }

    public static final class ImportLimitException extends IllegalArgumentException {
        public ImportLimitException(String message) {
            super(message);
        }
    }
}
