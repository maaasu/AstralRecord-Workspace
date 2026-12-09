package dev.astralrecord.server.feature.player.hud;

import dev.astralrecord.server.feature.challenge.boss.BedrockBossBody;
import dev.astralrecord.server.feature.mob.MobOverhead;
import dev.astralrecord.server.feature.skill.gui.SkillInventoryOverlay;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.skill.input.HotbarProjection;
import net.minestom.server.network.ConnectionState;
import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdJavaBody;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
import dev.astralrecord.server.feature.challenge.dungeon.CartographHeldDisplay;
import dev.astralrecord.server.feature.player.setting.PlayerSettingPresentation;

/** Java版の本人向けパケットで、RPGの実HPをバニラHUDのハート1列に換算する。 */
public final class HudPlayer extends Player {
    private static final double MAXIMUM_HEART_HUD_HEALTH = 20d;
    private static final EntityAttributesPacket.Property HEART_HUD_MAXIMUM =
            new EntityAttributesPacket.Property(Attribute.MAX_HEALTH, MAXIMUM_HEART_HUD_HEALTH, List.of());
    private volatile boolean latencyMeasured;

    public HudPlayer(PlayerConnection connection, GameProfile profile) {
        super(connection, profile);
    }

    @Override
    public void refreshLatency(int latency) {
        super.refreshLatency(latency);
        latencyMeasured = true;
    }

    /** KeepAlive 応答前の既定値 0 と、実測の 0 ms を区別する。 */
    public int measuredLatency() {
        return latencyMeasured ? getLatency() : -1;
    }

    @Override
    public void sendPacket(SendablePacket packet) {
        var rendered = render(packet);
        if (rendered != null) super.sendPacket(rendered);
    }

    /** 統合版の表示上限は、プレイヤーの表示密度を適用した後にかける。 */
    public void sendCappedParticles(ParticlePacket packet, int maximum) {
        var rendered = PlayerSettingPresentation.particles(this, packet);
        if (rendered != null) super.sendPacket(PlayerSettingPresentation.particleCap(rendered, maximum));
    }

    /** 送信側で地点全体に密度を適用済みのため、点ごとの間引きは行わない。 */
    public void sendSampledParticle(ParticlePacket packet) {
        super.sendPacket(packet);
    }

    private SendablePacket render(SendablePacket packet) {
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
        if (getPlayerConnection().getServerState() == ConnectionState.PLAY) {
            var original = SendablePacket.extractServerPacket(ConnectionState.PLAY, packet);
            if (original instanceof ParticlePacket particles) {
                var rendered = PlayerSettingPresentation.particles(this, particles);
                if (rendered == null) return null;
                if (rendered != original) packet = rendered;
            } else if (original != null) {
                var rendered = MobOverhead.project(this, SunbirdJavaBody.project(this, BedrockBossBody.project(this, PlayerSettingPresentation.render(this,
                        SkillInventoryOverlay.project(this, HotbarProjection.project(this,
                                CartographHeldDisplay.project(this, original)))))));
                if (rendered != original) packet = rendered;
            }
        }
        return packet;
    }

    @Override
    public void sendPackets(SendablePacket... packets) {
        sendPackets(Arrays.asList(packets));
    }

    @Override
    public void sendPackets(Collection<? extends SendablePacket> packets) {
        var rendered = new ArrayList<SendablePacket>(packets.size());
        for (var packet : packets) {
            var next = render(packet);
            if (next != null) rendered.add(next);
        }
        super.sendPackets(rendered);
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
