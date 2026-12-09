package dev.astralrecord.server.feature.challenge.boss;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.challenge.boss.selenea.SeleneaBedrockRetrack;
import java.util.function.Predicate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;

/** Paper/Geyserと共有するボス本体の印。表示変更するかはパック状態を知る既存Geyser拡張が決める。 */
public final class BedrockBossBody {
    private record Definition(EntityType carrier, long body, long motion) {}
    private static final class Registered {
        private final UUID uuid;
        private final Definition definition;
        private final ConcurrentHashMap<Player, Boolean> initialCarrier = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Player, Object> standardSpawn = new ConcurrentHashMap<>();
        private volatile Predicate<Player> ready;
        public Registered(UUID uuid,Definition definition) { this.uuid=uuid; this.definition=definition; }
        public UUID uuid() { return uuid; }
        public Definition definition() { return definition; }
    }
    private static final java.util.Map<String, Definition> MASTERS = java.util.Map.of(
            "morgras", new Definition(EntityType.ZOMBIE, 0x4153544D4F535331L, 0x4153544D4F534D31L),
            "midgard_savanna_sunbird", new Definition(EntityType.PARROT, 0x41535453554e4231L, 0x41535453554e4d31L),
            "selenea_eclipse_witch", new Definition(EntityType.WITCH, 0x41535453454c4231L, 0x41535453454c4d31L),
            "orrery_heart_nyxeron", new Definition(EntityType.IRON_GOLEM, 0x4153544e59584231L, 0x4153544e59584d31L));
    private static final ConcurrentHashMap<Integer, Registered> BODIES = new ConcurrentHashMap<>();
    private final int sourceId;
    private final Registered registration;

    private record Sent(long pose, boolean repeat, Object spawn) {}
    private final HashMap<Player, Sent> delivery = new HashMap<>();
    private final Entity motion = new Entity(EntityType.TEXT_DISPLAY);
    private final HashMap<Player, SeleneaBedrockRetrack> verifiedDelivery = new HashMap<>();

    /** Selenea only; the caller supplies readiness from the verified proxy route, never a static client type. */
    public void useVerifiedSeleneaReadiness(Predicate<Player> ready) {
        if (registration.definition().carrier() != EntityType.WITCH) throw new IllegalStateException("Not the Selenea carrier");
        if (registration.ready != null) throw new IllegalStateException("Readiness is already bound");
        registration.ready = java.util.Objects.requireNonNull(ready);
    }

    public void syncYaw(Entity source) { sync(source, 0, false); }

    public void sync(Entity source, int motionId, boolean invulnerable) {
        if (source.getEntityId() != sourceId || !source.getUuid().equals(registration.uuid())) return;
        var at = source.getPosition();
        if (!Float.isFinite(at.yaw())) return;
        long pose = motionState(motionId, invulnerable, at.yaw());
        var current = new HashSet<Player>();
        for (var viewer : source.getViewers()) {
            if (!viewer.isOnline() || viewer.getInstance() != source.getInstance()
                    || !BedrockInventoryBridge.isBedrock(viewer)) continue;
            current.add(viewer);
            var ready = registration.ready;
            if (ready != null) {
                var state = verifiedDelivery.computeIfAbsent(viewer, key -> {
                    var tracked = new SeleneaBedrockRetrack();
                    tracked.initial(Boolean.TRUE.equals(registration.initialCarrier.get(key)));
                    return tracked;
                });
                state.update(ready.test(viewer),pose,new SeleneaBedrockRetrack.Delivery() {
                    @Override public boolean replayCarrier(boolean packed) {
                        if (source.isRemoved() || !source.getViewers().contains(viewer)
                                || viewer.getInstance() != source.getInstance() || ready.test(viewer) != packed) return false;
                        // Re-emit the standard packets without editing auto/manual audience memberships.
                        source.updateOldViewer(viewer);
                        source.updateNewViewer(viewer);
                        return Boolean.valueOf(packed).equals(registration.initialCarrier.get(viewer));
                    }
                    @Override public boolean sendPose(long frame) { sendMotion(viewer,source,frame); return true; }
                });
                continue;
            }
            var spawn = registration.standardSpawn.get(viewer);
            var sent = delivery.get(viewer);
            boolean firstOfTracking = sent == null || sent.spawn() != spawn;
            if (!firstOfTracking && sent.pose() == pose && !sent.repeat()) continue;
            sendMotion(viewer,source,pose);
            // AIの更新間に本体を追跡し直した場合も、同じ姿勢のままで初期値を送り直す。
            delivery.put(viewer, new Sent(pose, firstOfTracking, spawn));
        }
        delivery.keySet().retainAll(current);
        verifiedDelivery.keySet().retainAll(current);
        registration.initialCarrier.keySet().retainAll(current);
        registration.standardSpawn.keySet().retainAll(current);
    }

    private void sendMotion(Player viewer,Entity source,long pose) {
        long payload = Integer.toUnsignedLong(source.getEntityId()) | (pose << 32);
        int id = motion.getEntityId();
        viewer.sendPackets(new SpawnEntityPacket(id, new UUID(registration.definition().motion(), payload), EntityType.TEXT_DISPLAY,
                source.getPosition().withView(0, 0), 0, 0, Vec.ZERO), new DestroyEntitiesPacket(id));
    }

    public static long motionState(int motionId, boolean invulnerable, float yaw) {
        int angle = Float.isFinite(yaw) ? Math.floorMod(Math.round((yaw % 360f) * 10f), 3600) + 1 : 0;
        return (motionId & 0xffL) | (invulnerable ? 0x100L : 0L) | ((long) angle << 9);
    }

    private BedrockBossBody(Entity source, Definition definition) {
        sourceId = source.getEntityId();
        registration = new Registered(source.getUuid(), definition);
        BODIES.put(sourceId, registration);
    }

    public static BedrockBossBody attach(String masterId, Entity source) {
        var definition = MASTERS.get(masterId);
        return definition != null && source.getEntityType() == definition.carrier()
                ? new BedrockBossBody(source, definition) : null;
    }

    public void close() {
        BODIES.remove(sourceId, registration);
        delivery.clear();
        verifiedDelivery.clear();
        registration.initialCarrier.clear();
        registration.standardSpawn.clear();
    }

    public static ServerPacket project(Player viewer, ServerPacket packet) {
        if (!(packet instanceof SpawnEntityPacket spawn) || !BedrockInventoryBridge.isBedrock(viewer)) return packet;
        var registered = BODIES.get(spawn.entityId());
        if (registered == null || spawn.type() != registered.definition().carrier()
                || !spawn.uuid().equals(registered.uuid())) return packet;
        var ready = registered.ready;
        if (ready != null) {
            boolean packed = ready.test(viewer);
            registered.initialCarrier.put(viewer, packed);
            if (!packed) return packet;
        } else {
            registered.standardSpawn.put(viewer, new Object());
        }
        return new SpawnEntityPacket(spawn.entityId(),
                new UUID(registered.definition().body(), registered.uuid().getLeastSignificantBits()),
                spawn.type(), spawn.position(), spawn.headRot(), spawn.data(), spawn.velocity());
    }
}
