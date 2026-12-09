package dev.astralrecord.server.feature.challenge.boss;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.tag.Tag;

/** Per-viewer suppression of a native body while its replacement is actually visible. */
public final class BossVisualCarrierMask {
    private BossVisualCarrierMask() {}
    private static final Tag<Set<Integer>> HIDDEN = Tag.Transient("astralrecord:java_boss_hidden_entities");
    private static final int FLAGS = MetadataDef.ENTITY_FLAGS.index();

    public static void clearMask(Player viewer, Entity source) {
        var hidden = viewer.getTag(HIDDEN);
        if (hidden != null) hidden.remove(source.getEntityId());
    }

    public static void setHidden(Player viewer, Entity source, boolean hide) {
        if (hide) {
            var hidden = viewer.getTag(HIDDEN);
            if (hidden == null) {
                hidden = ConcurrentHashMap.newKeySet();
                viewer.setTag(HIDDEN, hidden);
            }
            hidden.add(source.getEntityId());
        }
        var metadata = source.getMetadataPacket().entries().get(FLAGS);
        byte flags = metadata != null && metadata.value() instanceof Byte value ? value : 0;
        viewer.sendPacket(new EntityMetaDataPacket(source.getEntityId(),
                Map.of(FLAGS, Metadata.Byte(hide ? masked(flags) : flags))));
    }

    private static byte masked(byte flags) { return (byte) ((flags | 0x20) & ~0x40); }

    public static ServerPacket project(Player viewer, ServerPacket original) {
        if (!(original instanceof EntityMetaDataPacket meta)) return original;
        var hidden = viewer.getTag(HIDDEN);
        if (hidden == null || !hidden.contains(meta.entityId())) return original;
        var flags = meta.entries().get(FLAGS);
        if (flags == null || !(flags.value() instanceof Byte value) || masked(value) == value) return original;
        var entries = new HashMap<>(meta.entries());
        entries.put(FLAGS, Metadata.Byte(masked(value)));
        return new EntityMetaDataPacket(meta.entityId(), entries);
    }
}
