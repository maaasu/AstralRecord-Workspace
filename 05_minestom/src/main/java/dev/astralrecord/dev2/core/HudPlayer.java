package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.HashMap;
import java.util.List;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntityAttributesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.UpdateHealthPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

/** Java版の本人向けパケットで、RPGの実HPをバニラHUDのハート1列に換算する。 */
final class HudPlayer extends Player {
    private static final double MAXIMUM_HEART_HUD_HEALTH = 20d;
    private static final EntityAttributesPacket.Property HEART_HUD_MAXIMUM =
            new EntityAttributesPacket.Property(Attribute.MAX_HEALTH, MAXIMUM_HEART_HUD_HEALTH, List.of());

    HudPlayer(PlayerConnection connection, GameProfile profile) {
        super(connection, profile);
    }

    @Override
    public void sendPacket(SendablePacket packet) {
        // Minestom 26.3の初期化・属性更新・HP同期はいずれも本人へこの経路で送る。
        if (packet instanceof UpdateHealthPacket health && !BedrockInventoryBridge.isBedrock(this)) {
            packet = new UpdateHealthPacket(heartHudHealth(health.health()), health.food(), health.foodSaturation());
        } else if (packet instanceof EntityAttributesPacket attributes && attributes.entityId() == getEntityId()
                && !BedrockInventoryBridge.isBedrock(this)) {
            packet = heartHudAttributes(attributes);
        } else if (packet instanceof EntityMetaDataPacket metadata && metadata.entityId() == getEntityId()
                && !BedrockInventoryBridge.isBedrock(this)) {
            // 同じプレイヤーの同期メタデータでも、クライアントの現在HPが更新される。
            packet = heartHudMetadata(metadata);
        }
        super.sendPacket(packet);
    }

    private static EntityAttributesPacket heartHudAttributes(EntityAttributesPacket attributes) {
        var properties = attributes.properties();
        if (properties.stream().noneMatch(property -> property.attribute() == Attribute.MAX_HEALTH)) return attributes;
        return new EntityAttributesPacket(attributes.entityId(), properties.stream()
                .map(property -> property.attribute() == Attribute.MAX_HEALTH ? HEART_HUD_MAXIMUM : property).toList());
    }

    private EntityMetaDataPacket heartHudMetadata(EntityMetaDataPacket metadata) {
        int index = MetadataDef.LivingEntity.HEALTH.index();
        var entry = metadata.entries().get(index);
        if (entry == null || !(entry.value() instanceof Float health)) return metadata;
        var entries = new HashMap<>(metadata.entries());
        entries.put(index, Metadata.Float(heartHudHealth(health)));
        return new EntityMetaDataPacket(metadata.entityId(), entries);
    }

    private float heartHudHealth(float health) {
        return (float) (Math.clamp(health / getAttributeValue(Attribute.MAX_HEALTH), 0d, 1d) * MAXIMUM_HEART_HUD_HEALTH);
    }
}
