package me.noramibu.itemeditor.storage;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

public final class SavedItemContentHash {

    private SavedItemContentHash() {}

    public static String hash(CompoundTag item, int dataVersion, boolean includeCount) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(dataVersion).array());
            CompoundTag value = item;
            if (!includeCount) {
                value = item.copy();
                value.remove("count");
                value.remove("Count");
            }
            append(digest, value);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void append(MessageDigest digest, Tag tag) {
        digest.update(tag.getId());
        if (tag instanceof CompoundTag compound) {
            for (String key : compound.keySet().stream().sorted().toList()) {
                appendText(digest, key);
                append(digest, compound.get(key));
            }
            digest.update((byte) 0);
        } else if (tag instanceof ListTag list) {
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(list.size()).array());
            for (Tag child : list)
                append(digest, child);
        } else {
            appendText(digest, tag.toString());
        }
    }

    private static void appendText(MessageDigest digest, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }
}
