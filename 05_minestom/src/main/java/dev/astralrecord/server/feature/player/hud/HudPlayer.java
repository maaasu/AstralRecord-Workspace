package dev.astralrecord.server.feature.player.hud;

import com.github.benmanes.caffeine.cache.Caffeine;
import dev.astralrecord.server.feature.mob.MobOverhead;
import dev.astralrecord.server.feature.mob.scripting.AnimatedEntityModels;
import dev.astralrecord.server.feature.player.DeathSpectate;
import dev.astralrecord.server.feature.skill.gui.SkillInventoryOverlay;
import dev.astralrecord.server.feature.skill.input.HotbarProjection;
import dev.astralrecord.server.feature.world.WorldChunkRecovery;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.ChangeGameStatePacket;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import net.minestom.server.network.packet.server.play.EntityAttributesPacket;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityStatusPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.PlayerAbilitiesPacket;
import net.minestom.server.network.packet.server.play.SetCursorItemPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.UpdateHealthPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentMap;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.instance.InstanceChunkLoadEvent;
import net.minestom.server.event.instance.InstanceChunkUnloadEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.DynamicChunk;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import dev.astralrecord.server.feature.challenge.dungeon.CartographHeldDisplay;
import dev.astralrecord.server.feature.world.stellaseed.StellaCartography;
import dev.astralrecord.server.feature.player.setting.PlayerSettingPresentation;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;

/** 本人向けパケットで、RPGの実HPをバニラHUDのハート1列に換算する（Java版・統合版共通）。 */
public final class HudPlayer extends Player {
    // 読み取りは全パケット送信のホットパスのため、同期ロックのない弱キーマップでチャンクキャッシュを識別する。
    private static final ConcurrentMap<CachedPacket, Boolean> CHUNK_PACKETS =
            Caffeine.newBuilder().weakKeys().<CachedPacket, Boolean>build().asMap();
    private static final double MAXIMUM_HEART_HUD_HEALTH = 20d;
    private static final EntityAttributesPacket.Property HEART_HUD_MAXIMUM =
            new EntityAttributesPacket.Property(Attribute.MAX_HEALTH, MAXIMUM_HEART_HUD_HEALTH, List.of());
    private volatile boolean latencyMeasured;

    public HudPlayer(PlayerConnection connection, GameProfile profile) {
        super(connection, profile);
    }

    @Override
    public void sendChunk(Chunk chunk) {
        // キュー投入から記録までの間に、復旧処理が同じ送信を追加しないよう先に知らせる。
        WorldChunkRecovery.noteSending(this, chunk);
        super.sendChunk(chunk);
    }

    public static void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(InstanceChunkLoadEvent.class, event -> trackChunk(event.getChunk(), true));
        events.addListener(InstanceChunkUnloadEvent.class, event -> trackChunk(event.getChunk(), false));
        MinecraftServer.getConnectionManager().setPlayerProvider(HudPlayer::new);
    }

    private static void trackChunk(Chunk chunk, boolean loaded) {
        // この2実装は生成処理を実行せず固定のキャッシュを返す。独自チャンクの取得処理は呼ばない。
        if (chunk.getClass() != DynamicChunk.class && chunk.getClass() != LightingChunk.class) return;
        if (chunk.getFullDataPacket() instanceof CachedPacket packet) {
            if (loaded) CHUNK_PACKETS.put(packet, Boolean.TRUE);
            else CHUNK_PACKETS.remove(packet);
        }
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
        if (packet instanceof UpdateHealthPacket health) {
            return new UpdateHealthPacket(heartHudHealth(health.health()), health.food(), health.foodSaturation());
        } else if (packet instanceof EntityAttributesPacket attributes) {
            return attributes.entityId() == getEntityId() ? heartHudAttributes(attributes) : packet;
        } else if (packet instanceof EntityMetaDataPacket metadata && metadata.entityId() == getEntityId()) {
            // 同じプレイヤーの同期メタデータでも、クライアントの現在HPが更新される。
            packet = heartHudMetadata(metadata);
        }
        if (getPlayerConnection().getServerState() != ConnectionState.PLAY) {
            return packet;
        }
        // 地形の初回パケット生成は送信スレッドに任せる。
        if (packet instanceof CachedPacket cached && CHUNK_PACKETS.containsKey(cached)) return packet;
        ServerPacket original = packet instanceof ServerPacket direct
                ? direct : SendablePacket.extractServerPacket(ConnectionState.PLAY, packet);
        if (original == null) return packet;

        // 投影・抑止対象になり得るパケット型だけを分岐し、頻出の移動・チャンク・時刻パケット等は即座に素通しする。
        if (original instanceof EntityMetaDataPacket) {
            var rendered = AnimatedEntityModels.project(this, MobOverhead.project(this, original));
            return rendered != original ? rendered : packet;
        }
        if (original instanceof ParticlePacket particles) {
            var rendered = PlayerSettingPresentation.particles(this, particles);
            if (rendered == null) return null;
            return rendered != original ? rendered : packet;
        }
        if (original instanceof WindowItemsPacket
                || original instanceof SetSlotPacket
                || original instanceof SetPlayerInventorySlotPacket) {
            var rendered = PlayerSettingPresentation.render(this,
                    DeathSpectate.project(this,
                            SkillInventoryOverlay.project(this,
                                    HotbarProjection.project(this,
                                            CartographHeldDisplay.project(this,
                                                    StellaCartography.project(this, original))))));
            return rendered != original ? rendered : packet;
        }
        if (original instanceof EntityEquipmentPacket || original instanceof SetCursorItemPacket) {
            var rendered = PlayerSettingPresentation.render(this, original);
            return rendered != original ? rendered : packet;
        }
        if (original instanceof SoundEffectPacket
                || original instanceof DamageEventPacket
                || original instanceof EntityStatusPacket) {
            return BedrockInventoryBridge.isBedrock(this) && suppressBedrockMobHurt(original) ? null : packet;
        }
        if (original instanceof ChangeGameStatePacket || original instanceof PlayerAbilitiesPacket) {
            var rendered = DeathSpectate.project(this, original);
            return rendered != original ? rendered : packet;
        }
        if (original instanceof CloseWindowPacket
                && Boolean.TRUE.equals(getTag(DialogMenus.SUPPRESS_CLOSE_WINDOW_PACKET))) {
            return null;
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
        boolean hasMaxHealth = false;
        for (int i = 0; i < properties.size(); i++) {
            if (properties.get(i).attribute() == Attribute.MAX_HEALTH) {
                hasMaxHealth = true;
                break;
            }
        }
        if (!hasMaxHealth) return attributes;
        var updated = new ArrayList<EntityAttributesPacket.Property>(properties.size());
        for (int i = 0; i < properties.size(); i++) {
            var property = properties.get(i);
            updated.add(property.attribute() == Attribute.MAX_HEALTH ? HEART_HUD_MAXIMUM : property);
        }
        return new EntityAttributesPacket(attributes.entityId(), updated);
    }

    private EntityMetaDataPacket heartHudMetadata(EntityMetaDataPacket metadata) {
        int index = MetadataDef.LivingEntity.HEALTH.index();
        var entry = metadata.entries().get(index);
        if (entry == null || !(entry.value() instanceof Float health)) return metadata;
        var entries = new HashMap<>(metadata.entries());
        entries.put(index, Metadata.Float(heartHudHealth(health)));
        return new EntityMetaDataPacket(metadata.entityId(), entries);
    }

    /**
     * 統合版では非プレイヤーの被弾通知で二重再生や意図しない被弾音が起きないよう抑止する。
     * Geyser で旧スティーブ被弾音（random.hurt）へ変換される entity.generic.hurt もここで遮断する。
     */
    private boolean suppressBedrockMobHurt(ServerPacket packet) {
        if (packet instanceof SoundEffectPacket sound) {
            return sound.soundEvent() != null
                    && SoundEvent.ENTITY_GENERIC_HURT.key().equals(sound.soundEvent().key());
        }
        int entityId;
        if (packet instanceof DamageEventPacket damage) {
            entityId = damage.targetEntityId();
        } else if (packet instanceof EntityStatusPacket status && status.status() == 2) {
            entityId = status.entityId();
        } else {
            return false;
        }
        if (entityId == getEntityId()) return false;
        var instance = getInstance();
        var target = instance == null ? null : instance.getEntityById(entityId);
        return !(target instanceof Player);
    }

    private float heartHudHealth(float health) {
        return (float) (Math.clamp(health / getAttributeValue(Attribute.MAX_HEALTH), 0d, 1d) * MAXIMUM_HEART_HUD_HEALTH);
    }
}
