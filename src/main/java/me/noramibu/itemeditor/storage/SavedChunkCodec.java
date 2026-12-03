package me.noramibu.itemeditor.storage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import me.noramibu.itemeditor.storage.model.SavedIndexItemEntry;
import net.minecraft.nbt.CompoundTag;

final class SavedChunkCodec {

    private SavedChunkCodec() {}

    static SavedChunkData fromTag(CompoundTag root, String fallbackChunkId) {
        int version = root.getIntOr("schemaVersion", root.contains("schemaVersion") ? 0 : 1);
        if (version < 1 || version > StorageConstants.SAVED_CHUNK_SCHEMA_VERSION) {
            throw new IllegalStateException("Unsupported saved chunk schema: " + version);
        }
        String chunkId = root.getStringOr("chunkId", root.contains("chunkId") ? "" : fallbackChunkId);
        if (!chunkId.equals(fallbackChunkId)) throw new IllegalStateException("Saved chunk identifier does not match its file");
        for (String key : root.keySet()) {
            if (key.startsWith("slot_") && !key.matches("slot_([0-9]|[1-4][0-9]|5[0-3])")) {
                throw new IllegalStateException("Invalid saved chunk slot: " + key);
            }
        }
        Map<Integer, SavedChunkEntry> entries = new HashMap<>();
        var ids = new HashSet<String>();
        for (int slot = 0; slot < StorageConstants.CHUNK_SIZE; slot++) {
            var value = root.get("slot_" + slot);
            if (value == null) continue;
            if (!(value instanceof CompoundTag entryTag)) throw new IllegalStateException("Invalid saved chunk slot: " + slot);
            String id = entryTag.getStringOr("id", "");
            if (id.isBlank() || !ids.add(id) || !(entryTag.get("item") instanceof CompoundTag item)) {
                throw new IllegalStateException("Invalid saved chunk entry: " + slot);
            }
            entries.put(slot, new SavedChunkEntry(id, entryTag.getLongOr("savedAt", 0L), entryTag.getLongOr("updatedAt", 0L), item));
        }
        return new SavedChunkData(chunkId, entries);
    }

    static CompoundTag toTag(SavedChunkData chunk) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", StorageConstants.SAVED_CHUNK_SCHEMA_VERSION);
        root.putString("chunkId", chunk.chunkId());
        for (int slot = 0; slot < StorageConstants.CHUNK_SIZE; slot++) {
            SavedChunkEntry entry = chunk.entries().get(slot);
            if (entry == null) {
                continue;
            }
            CompoundTag entryTag = new CompoundTag();
            entryTag.putString("id", entry.id());
            entryTag.putLong("savedAt", entry.savedAt());
            entryTag.putLong("updatedAt", entry.updatedAt());
            entryTag.put("item", entry.itemTag().copy());
            root.put("slot_" + slot, entryTag);
        }
        return root;
    }

    static long entriesSignature(List<SavedIndexItemEntry> entries) {
        long signature = 1125899906842597L;
        if (entries == null) {
            return signature;
        }
        for (SavedIndexItemEntry entry : entries) {
            if (entry == null) {
                continue;
            }
            signature = (signature * 31L) + (entry.id == null ? 0L : entry.id.hashCode());
            signature = (signature * 31L) + entry.updatedAt;
            signature = (signature * 31L) + entry.slotInPage;
        }
        return signature;
    }

    record DecodeKey(CompoundTag itemTag, int dataVersion) {}

    record SavedChunkData(String chunkId, Map<Integer, SavedChunkEntry> entries) {}

    record SavedChunkEntry(String id, long savedAt, long updatedAt, CompoundTag itemTag) {}
}
