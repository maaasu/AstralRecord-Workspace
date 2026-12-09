package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.util.Base64;
import java.util.UUID;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;

/** Paperの補助スロット配列から、今回取り外す管理個体だけを消し、バニラNBTはバイト単位で保つ。 */
final class InventoryStorePaperMetadata {
    private InventoryStorePaperMetadata() {}

    static String remove(String metadata, int position, UUID removed) throws IOException {
        if (metadata == null || metadata.isBlank()) return metadata;
        try {
            JsonObject json = JsonParser.parseString(metadata).getAsJsonObject();
            if (!json.has("contents")) return metadata;
            if (!"bukkit_inventory_nbt_v1".equals(InventoryStore.text(json, "format")))
                throw new IOException("旧装備の補助データを安全に更新できません");
            byte[] bytes = Base64.getDecoder().decode(json.get("contents").getAsString());
            if (bytes.length > 4 * 1024 * 1024) throw new IOException("装備補助データが大きすぎます");
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            var outBytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(outBytes);
            int version = in.readUnsignedByte(), count = in.readInt();
            if (version != 1 || count < 0 || count > 256) throw new IOException("装備補助データの版が不明です");
            out.writeByte(version);
            out.writeInt(count);
            boolean changed = false;
            for (int i = 0; i < count; i++) {
                int n = in.readInt();
                if (n < 0 || n > in.available()) throw new IOException("装備補助データが破損しています");
                byte[] item = in.readNBytes(n);
                if (i == position && n > 0) {
                    var compressed = new ByteArrayInputStream(item);
                    CompoundBinaryTag stack =
                            BinaryTagIO.reader(4L * 1024 * 1024)
                                    .read(compressed, BinaryTagIO.Compression.GZIP);
                    var custom =
                            stack.getCompound("components")
                                    .getCompound("minecraft:custom_data")
                                    .getCompound("PublicBukkitValues");
                    String key = "astralrecord:equipment_instance_id";
                    String id =
                            custom.getString(
                                    key,
                                    stack.getCompound("tag")
                                            .getCompound("PublicBukkitValues")
                                            .getString(key, ""));
                    if (!id.isEmpty()) {
                        if (removed == null || !removed.toString().equalsIgnoreCase(id))
                            throw new IOException("旧装備の補助データと個体IDが一致しません");
                        out.writeInt(0);
                        changed = true;
                        continue;
                    }
                }
                out.writeInt(n);
                out.write(item);
            }
            if (in.available() != 0) throw new IOException("装備補助データの末尾が不正です");
            if (!changed) return metadata;
            json.addProperty(
                    "contents", Base64.getEncoder().encodeToString(outBytes.toByteArray()));
            return json.toString();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException("装備補助データを解釈できません", e);
        }
    }
}
