package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.shared.entity.DisplayEntities;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** PaperのWorldDisplayModelとGeyser拡張の既存パケット契約を使う。 */
final class NpcBlockModel {
    private static final long MODEL_TAG = 0x415354574d4f444cL;
    private static final long FALLBACK_TAG = 0x4153545746414c4cL;

    private NpcBlockModel() {}

    static WireEntity marker(boolean storage) {
        var entity = DisplayEntities.configure(
                new WireEntity(EntityType.TEXT_DISPLAY, UUID.randomUUID(), storage ? 2 : 3, true),
                TextDisplayMeta.class, meta -> {
                    meta.setUseDefaultBackground(false);
                    meta.setBackgroundColor(0);
                });
        entity.updateViewableRule(BedrockInventoryBridge::isBedrock);
        return entity;
    }

    static WireEntity furnaceFallback() {
        var entity = DisplayEntities.configure(
                new WireEntity(EntityType.BLOCK_DISPLAY, UUID.randomUUID(), 3, false),
                BlockDisplayMeta.class, meta -> {
                    meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                    meta.setScale(new Vec(.75));
                    meta.setTranslation(new Vec(-.375, 0, -.375));
                    meta.setBlockState(Block.BLAST_FURNACE);
                    meta.setBrightness(15, 15);
                    meta.setViewRange(64);
                });
        entity.updateViewableRule(BedrockInventoryBridge::isBedrock);
        return entity;
    }

    static final class WireEntity extends Entity {
        private final int style;
        private final boolean model;

        WireEntity(EntityType type, UUID uuid, int style, boolean model) {
            super(type, uuid);
            this.style = style;
            this.model = model;
        }

        @Override protected SpawnEntityPacket getSpawnPacket() {
            var packet = super.getSpawnPacket();
            var uuid = new UUID(model ? MODEL_TAG : FALLBACK_TAG,
                    ((long) style << 32) | Integer.toUnsignedLong(packet.entityId()));
            return new SpawnEntityPacket(packet.entityId(), uuid, packet.type(), packet.position(),
                    packet.headRot(), packet.data(), packet.velocity());
        }

        SpawnEntityPacket markerPacket() { return getSpawnPacket(); }
    }
}
