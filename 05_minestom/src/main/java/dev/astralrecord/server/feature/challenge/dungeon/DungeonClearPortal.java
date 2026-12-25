package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.shared.portal.PortalEntity;
import dev.astralrecord.server.shared.portal.PortalStepConfig;
import dev.astralrecord.server.shared.portal.PortalVisualSpec;
import dev.astralrecord.server.shared.portal.PortalVisualSpec.JavaFallback;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** ダンジョンクリア時にボス部屋へ生成する帰還ポータルの表示・演出・接触判定を管理する。 */
public final class DungeonClearPortal implements AutoCloseable {
    // Geyser Extension の DungeonReturnPortalEntity と共有する ASTDRPTL マーカー。
    private static final long PORTAL_TAG = 0x415354445250544CL;
    private static final String ITEM_MODEL = "astralrecord:dungeon_return_portal";
    private static final int TICK_INTERVAL = 5;
    private static final int OPEN_ANIMATION_TICKS = 12;
    private static final int OPEN_GRACE_TICKS = 20;
    private static final long RETURN_COOLDOWN_NANOS = 2_000_000_000L;
    private static final double VIEW_RADIUS_SQUARED = 48.0 * 48.0;
    private static final double STEP_IN_RADIUS = 1.2;
    private static final double STEP_IN_LEAVE_RADIUS = 1.9;
    private static final double SNEAK_RADIUS = 1.8;
    private static final double PROMPT_HEIGHT = 3.35;

    private static final PortalVisualSpec VISUAL_SPEC = new PortalVisualSpec(
            Material.PAPER,
            ITEM_MODEL,
            false,
            true,
            OPEN_ANIMATION_TICKS,
            new Vec(0.15, 0.15, 0.15),
            0,
            null,
            JavaFallback.floatingBillboard(Material.NETHER_STAR, 1.4, new Vec(1.1, 1.1, 1.1)),
            PORTAL_TAG,
            0L,
            true,
            0,
            Material.NETHER_STAR,
            1.25,
            PROMPT_HEIGHT,
            true,
            null,
            null,
            300,
            null,
            2.0f,
            2.8f,
            true,
            true);

    private static final PortalStepConfig STEP_CONFIG = PortalStepConfig.withSneak(
            STEP_IN_RADIUS,
            STEP_IN_LEAVE_RADIUS,
            SNEAK_RADIUS,
            -1.0,
            3.0,
            RETURN_COOLDOWN_NANOS);

    private final Predicate<Player> javaPackReady;
    private final Function<Player, Component> promptText;
    private final Map<UUID, RunEntry> portals = new HashMap<>();
    private final Set<Instance> activeInstances = ConcurrentHashMap.newKeySet();
    private final Set<Entity> interactionEntities = ConcurrentHashMap.newKeySet();
    private final Task ticker;
    private boolean closed;

    private static final class RunEntry {
        final UUID runId;
        final PortalEntity portal;
        int ageTicks;

        RunEntry(UUID runId, PortalEntity portal) {
            this.runId = runId;
            this.portal = portal;
        }
    }

    public DungeonClearPortal(Predicate<Player> javaPackReady, Function<Player, Component> promptText) {
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        this.promptText = Objects.requireNonNull(promptText);
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        ticker = MinecraftServer.getSchedulerManager().buildTask(this::tickAll)
                .delay(interval).repeat(interval).schedule();
    }

    /** 指定ワールドに帰還ポータルが存在するかをロックなしで判定する。 */
    public boolean hasActiveIn(Instance instance) {
        return instance != null && activeInstances.contains(instance);
    }

    /** ActionRing / AttackActions の優先対象判定向けに、帰還ポータルの操作エンティティか判定する。 */
    public boolean isInteraction(Entity entity) {
        return entity != null && interactionEntities.contains(entity) && !entity.isRemoved();
    }

    /** クリアしたダンジョンのボス部屋に帰還ポータルを配置する。 */
    public synchronized void show(UUID runId, Instance instance, Pos origin, Collection<Player> members) {
        if (closed || runId == null || instance == null || origin == null) return;
        closeRun(runId);
        var portal = new PortalEntity(
                instance,
                origin,
                VISUAL_SPEC,
                STEP_CONFIG,
                javaPackReady,
                promptText,
                "DungeonClearPortal:" + runId);
        if (members != null) {
            for (var member : members) {
                portal.markInitiallyInsideIfWithinLeaveRadius(member);
            }
        }
        var entry = new RunEntry(runId, portal);
        portals.put(runId, entry);
        activeInstances.add(instance);
        boolean loadedNow = instance.isChunkLoaded(origin);
        portal.mountInteractionAsyncIfNeeded(
                interactionEntities::add,
                interactionEntities::remove,
                () -> {
                    synchronized (DungeonClearPortal.this) {
                        if (!closed && portals.get(runId) == entry) {
                            syncPortal(entry, true);
                        }
                    }
                });
        if (loadedNow) {
            syncPortal(entry, true);
        }
    }

    /** ポータルへ歩み込んで帰還すべきタイミングかを判定する。 */
    public synchronized boolean shouldStepInReturn(UUID runId, Player player) {
        if (closed || runId == null || player == null) return false;
        RunEntry entry = portals.get(runId);
        if (entry == null) return false;
        return entry.portal.shouldStepIn(player, entry.ageTicks >= OPEN_GRACE_TICKS);
    }

    /** 右クリックされた対象が、このダンジョンの帰還ポータルか判定する。 */
    public synchronized boolean matchesInteraction(UUID runId, Entity target) {
        RunEntry entry = runId == null || target == null ? null : portals.get(runId);
        return entry != null && entry.portal.matchesInteraction(target);
    }

    /** ポータル付近でのスニーク帰還対象か判定する。 */
    public synchronized boolean isInSneakRange(UUID runId, Player player) {
        if (closed || runId == null || player == null) return false;
        RunEntry entry = portals.get(runId);
        if (entry == null) return false;
        return entry.portal.isInSneakRange(player, entry.ageTicks >= OPEN_GRACE_TICKS);
    }

    /** ポータル帰還を1接続につき重複発火させないクールダウンを確保する。 */
    public synchronized boolean tryClaimReturn(UUID runId, Player player) {
        if (closed || runId == null || player == null || !player.isOnline() || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        RunEntry entry = portals.get(runId);
        if (entry == null || player.getInstance() != entry.portal.instance()) return false;
        return entry.portal.tryClaimCooldown(player.getUuid());
    }

    /** 帰還処理が受理されなかった場合に確保済みクールダウンを戻す。 */
    public synchronized void releaseReturnClaim(UUID runId, Player player) {
        RunEntry entry = runId == null || player == null ? null : portals.get(runId);
        if (entry != null) {
            entry.portal.releaseCooldown(player.getUuid());
        }
    }

    /** 帰還処理の受理後に効果音と粒子演出を再生する。 */
    public synchronized void playReturnEffect(UUID runId, Player player) {
        RunEntry entry = runId == null || player == null ? null : portals.get(runId);
        if (entry == null) return;
        Pos origin = entry.portal.origin();
        Instance instance = entry.portal.instance();
        Pos center = origin.add(0, 1.35, 0);
        try {
            player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                    Sound.Source.PLAYER, 0.72f, 1.18f), Sound.Emitter.self());
            player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                    Sound.Source.PLAYER, 0.65f, 1.25f), Sound.Emitter.self());
            if (instance.isChunkLoaded(origin)) {
                var burst = new ParticlePacket(Particle.END_ROD, center, new Vec(0.45, 0.75, 0.45), 0.08f, 18);
                var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.85, 0.55), 0.14f, 20);
                for (var viewer : instance.getPlayers()) {
                    if (viewer.isOnline() && viewer.getPosition().distanceSquared(origin) <= VIEW_RADIUS_SQUARED) {
                        viewer.sendPackets(burst, swirl);
                    }
                }
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("DungeonClearPortal#playReturnEffect:" + entry.runId, failure);
        }
    }

    public synchronized void forget(Player player, boolean sendDestroy) {
        if (player == null) return;
        for (var entry : portals.values()) {
            entry.portal.forgetPlayer(player, sendDestroy);
        }
    }

    public synchronized void closeRun(UUID runId) {
        RunEntry entry = portals.remove(runId);
        if (entry != null) {
            entry.portal.destroy();
            Instance inst = entry.portal.instance();
            boolean stillUsed = portals.values().stream().anyMatch(other -> other.portal.instance() == inst);
            if (!stillUsed) {
                activeInstances.remove(inst);
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (var entry : portals.values()) {
            entry.portal.destroy();
        }
        portals.clear();
        activeInstances.clear();
        interactionEntities.clear();
    }

    private synchronized void tickAll() {
        if (closed || portals.isEmpty()) return;
        for (var entry : List.copyOf(portals.values())) {
            try {
                entry.ageTicks += TICK_INTERVAL;
                syncPortal(entry, false);
                emitAmbientParticles(entry);
            } catch (RuntimeException failure) {
                ServerExceptions.report("DungeonClearPortal#tick:" + entry.runId, failure);
            }
        }
    }

    private static void syncPortal(RunEntry entry, boolean openingBurst) {
        Instance instance = entry.portal.instance();
        Pos origin = entry.portal.origin();
        if (!instance.isChunkLoaded(origin)) return;
        Set<Player> nextViewers = new HashSet<>();
        for (Player player : instance.getPlayers()) {
            if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
            if (player.getPosition().distanceSquared(origin) <= VIEW_RADIUS_SQUARED) {
                nextViewers.add(player);
            }
        }
        entry.portal.syncViewers(nextViewers, openingBurst, openingBurst);
        if (openingBurst && !nextViewers.isEmpty()) {
            emitOpeningEffects(origin, nextViewers);
        }
    }

    private static void emitOpeningEffects(Pos origin, Collection<Player> viewers) {
        Pos center = origin.add(0, 1.45, 0);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.05, 0.75), 0.08f, 24);
        var enchant = new ParticlePacket(Particle.ENCHANT, center.add(0, 0.2, 0), new Vec(0.95, 1.1, 0.95), 0.6f, 28);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.95, 0.55), 0.14f, 20);
        var openFrame = Sound.sound(Key.key("minecraft:block.end_portal_frame.fill"), Sound.Source.BLOCK, 0.85f, 1.15f);
        var openChime = Sound.sound(Key.key("minecraft:block.beacon.power_select"), Sound.Source.BLOCK, 0.60f, 1.25f);
        for (Player viewer : viewers) {
            viewer.sendPackets(rods, enchant, swirl);
            viewer.playSound(openFrame, origin.x(), origin.y() + 1.4, origin.z());
            viewer.playSound(openChime, origin.x(), origin.y() + 1.4, origin.z());
        }
    }

    private static void emitAmbientParticles(RunEntry entry) {
        PortalEntity portal = entry.portal;
        Instance instance = portal.instance();
        Pos origin = portal.origin();
        if (!portal.hasViewers() || !instance.isChunkLoaded(origin)) return;
        double yawRad = Math.toRadians(portal.yawTenths() / 10.0);
        // ポータル左右の柱軸（yaw=0 で X 方向）に沿って星粒を上昇させる。
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);
        double phase = (entry.ageTicks % 80) / 80.0 * (Math.PI * 2.0);
        double height = 0.45 + 2.15 * ((entry.ageTicks % 40) / 40.0);
        double side = 0.88 + 0.12 * Math.sin(phase);

        Pos leftPillar = origin.add(-rightX * side, height, -rightZ * side);
        Pos rightPillar = origin.add(rightX * side, 2.6 - (height - 0.45), rightZ * side);
        Pos core = origin.add(0, 1.35, 0);

        var packets = new ArrayList<ServerPacket>(4);
        packets.add(new ParticlePacket(Particle.END_ROD, leftPillar, new Vec(0.06, 0.08, 0.06), 0.012f, 1));
        packets.add(new ParticlePacket(Particle.END_ROD, rightPillar, new Vec(0.06, 0.08, 0.06), 0.012f, 1));
        packets.add(new ParticlePacket(Particle.ENCHANT, core, new Vec(0.65, 0.9, 0.65), 0.35f, 4));
        if ((entry.ageTicks / TICK_INTERVAL) % 2 == 0) {
            packets.add(new ParticlePacket(Particle.PORTAL, core, new Vec(0.50, 0.85, 0.50), 0.08f, 4));
        }
        for (Player viewer : portal.currentViewers()) {
            if (viewer.isOnline() && viewer.getInstance() == instance) {
                viewer.sendPackets(packets);
            }
        }
    }
}
