package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.portal.PortalEntity;
import dev.astralrecord.server.shared.portal.PortalStepConfig;
import dev.astralrecord.server.shared.portal.PortalVisualSpec;
import dev.astralrecord.server.shared.portal.PortalVisualSpec.JavaFallback;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * 拠点スポーン周囲へ 6 等分（60 度刻み）で展開するステラシード・ゲートを管理する。
 * ソロ・リーダーは常に正面（slot 0）、パーティメンバーは正面から 1 枠ずつずらして展開し、
 * パーティメンバー以外の閲覧・操作・入場を遮断する。
 */
public final class StellaSeedPortals implements AutoCloseable {
    public static final int MAX_SLOTS = 6;
    public static final double RING_RADIUS = 4.5;
    public static final int LIFETIME_TICKS = 30 * 20;

    private static final long BEDROCK_MARKER = StellaSeedWorlds.BEDROCK_PORTAL_MARKER;
    private static final long BEDROCK_UPDATE_MARKER = 0x415354535350554CL;
    private static final String ITEM_MODEL = StellaSeedWorlds.PORTAL_ITEM_MODEL;
    private static final int TICK_INTERVAL = 5;
    private static final int OPEN_ANIMATION_TICKS = 14;
    private static final int CLOSE_ANIMATION_TICKS = 12;
    private static final double VIEW_RADIUS_SQUARED = 48.0 * 48.0;
    private static final double STEP_IN_RADIUS = 1.25;
    private static final double STEP_IN_LEAVE_RADIUS = 2.0;
    private static final double LABEL_HEIGHT = 3.45;
    private static final long ENTRY_COOLDOWN_NANOS = 2_000_000_000L;

    private static final PortalVisualSpec VISUAL_SPEC = new PortalVisualSpec(
            Material.LIGHT_BLUE_STAINED_GLASS,
            ITEM_MODEL,
            true,
            true,
            OPEN_ANIMATION_TICKS,
            new Vec(0.08, 0.08, 0.08),
            CLOSE_ANIMATION_TICKS,
            new Vec(0.05, 0.05, 0.05),
            JavaFallback.floatingBillboard(Material.NETHER_STAR, 1.4, new Vec(1.1, 1.1, 1.1)),
            BEDROCK_MARKER,
            BEDROCK_UPDATE_MARKER,
            true,
            15,
            Material.NETHER_STAR,
            1.25,
            LABEL_HEIGHT,
            true,
            null,
            null,
            320,
            null,
            2.0f,
            2.8f,
            false,
            false);

    private static final PortalStepConfig STEP_CONFIG = PortalStepConfig.standard(
            STEP_IN_RADIUS,
            STEP_IN_LEAVE_RADIUS,
            ENTRY_COOLDOWN_NANOS);

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final PartyFeature party;
    private final StellaSeedWorlds stellaWorlds;
    private final MessageCatalog messages;
    private final Predicate<Player> javaPackReady;
    private final Map<UUID, OwnerGate> portalsByOwner = new HashMap<>();
    private final Map<Entity, OwnerGate> portalsByInteraction = new ConcurrentHashMap<>();
    private final Task ticker;
    private boolean closed;

    private final class OwnerGate {
        final UUID ownerUserId;
        final String ownerName;
        final PortalEntity portal;
        int ageTicks;
        boolean closing;
        int closeElapsedTicks;

        OwnerGate(UUID ownerUserId, String ownerName, Instance instance, Pos origin) {
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.portal = new PortalEntity(
                    instance,
                    origin,
                    VISUAL_SPEC,
                    STEP_CONFIG,
                    javaPackReady,
                    this::buildLabel,
                    "StellaSeedPortals:" + ownerUserId);
        }

        Component buildLabel(Player viewer) {
            int remainingSeconds = Math.max(0, (int) Math.ceil((LIFETIME_TICKS - ageTicks) / 20.0));
            NamedTextColor timerColor = remainingSeconds <= 5
                    ? NamedTextColor.RED
                    : remainingSeconds <= 10 ? NamedTextColor.YELLOW : NamedTextColor.GREEN;
            Component timer = remainingSeconds <= 5
                    ? Component.text("残り " + remainingSeconds + "秒", timerColor, TextDecoration.BOLD)
                    : Component.text("残り " + remainingSeconds + "秒", timerColor);
            String actionHint = viewer.getUuid().equals(ownerUserId)
                    ? "  [触れて入場 / クリックで閉じる]"
                    : "  [触れて入場]";
            return Component.text(ownerName + " のステラシード", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(timer)
                    .append(Component.text(actionHint, NamedTextColor.GRAY));
        }
    }

    public StellaSeedPortals(
            Worlds worlds, PlayerSessions sessions, PartyFeature party,
            StellaSeedWorlds stellaWorlds, MessageCatalog messages, Predicate<Player> javaPackReady) {
        this.worlds = Objects.requireNonNull(worlds);
        this.sessions = Objects.requireNonNull(sessions);
        this.party = Objects.requireNonNull(party);
        this.stellaWorlds = Objects.requireNonNull(stellaWorlds);
        this.messages = Objects.requireNonNull(messages);
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        this.ticker = MinecraftServer.getSchedulerManager().buildTask(this::tickAll)
                .delay(interval).repeat(interval).schedule();
        registerListeners();
    }

    private void sendSystem(Player player, Component body) {
        if (player == null) return;
        messages.sendSystemBody(player, sessions.language(player), body);
    }

    /** 6 等分（60 度刻み）におけるオーナーのスロット番号（0..5）を算出する。ソロおよびリーダーは常に 0（正面）。 */
    public static int slotIndexForOwner(UUID ownerId, PartyFeature.Membership membership) {
        if (ownerId == null || membership == null || ownerId.equals(membership.leader())) {
            return 0;
        }
        int slot = 1;
        for (UUID member : membership.members()) {
            if (member.equals(membership.leader())) continue;
            if (member.equals(ownerId)) return Math.min(slot, MAX_SLOTS - 1);
            slot++;
        }
        return 0;
    }

    /** スポーン座標とスロット番号（0..5）から、6 等分配置のゲート座標と中央向きの yaw を計算する。 */
    public static Pos slotPosition(Pos spawn, int slotIndex, double radius) {
        int clampedSlot = Math.floorMod(slotIndex, MAX_SLOTS);
        double angleDeg = spawn.yaw() + clampedSlot * (360.0 / MAX_SLOTS);
        double rad = Math.toRadians(angleDeg);
        // Minecraft yaw=0 は +Z、yaw=90 は -X を向く。
        double dx = -Math.sin(rad) * radius;
        double dz = Math.cos(rad) * radius;
        float facingCenterYaw = (float) (((angleDeg + 180.0) % 360.0 + 360.0) % 360.0);
        return new Pos(spawn.x() + dx, spawn.y(), spawn.z() + dz, facingCenterYaw, 0f);
    }

    /** 閲覧・操作・入場を許可するプレイヤーかを判定する（オーナー本人または同じパーティメンバーのみ）。 */
    public static boolean isPartyAllowed(UUID ownerId, UUID candidateId, PartyFeature.Membership ownerMembership) {
        if (ownerId == null || candidateId == null) return false;
        if (ownerId.equals(candidateId)) return true;
        return ownerMembership != null && ownerMembership.members().contains(candidateId);
    }

    /** 指定プレイヤーが現在ステラシード・ゲートを開いているかを返す。 */
    public synchronized boolean hasActiveGate(Player owner) {
        if (owner == null) return false;
        OwnerGate existing = portalsByOwner.get(owner.getUuid());
        return existing != null && !existing.closing;
    }

    /** 指定オーナーの展開中ゲートを閉じる（管理コマンドからのデータ削除時など）。 */
    public synchronized boolean closeOwnerGate(UUID ownerUserId) {
        if (ownerUserId == null) return false;
        OwnerGate existing = portalsByOwner.get(ownerUserId);
        if (existing == null) return false;
        if (!existing.closing) {
            beginClose(existing, false);
        }
        return true;
    }

    /** ActionRing / AttackActions の優先判定用。 */
    public boolean isInteraction(Entity entity) {
        return entity != null && portalsByInteraction.containsKey(entity) && !entity.isRemoved();
    }

    /** 左クリックでゲートに触れた場合の処理。 */
    public synchronized boolean handleLeftClick(Player player, Entity target) {
        OwnerGate gate = target == null ? null : portalsByInteraction.get(target);
        if (gate == null) return false;
        handleInteractionClick(player, gate);
        return true;
    }

    /** ワールド選択メニューからステラシードを選択したときにゲートの開閉を切り替える。 */
    public synchronized void toggleForOwner(Player owner) {
        if (closed || owner == null || !owner.isOnline() || owner.isDead()) return;
        if (sessions.gameplay(owner) == null) return;
        OwnerGate existing = portalsByOwner.get(owner.getUuid());
        if (existing != null && !existing.closing) {
            beginClose(existing, true);
            sendSystem(owner, Component.text("ステラシード・ゲートを閉じました。", NamedTextColor.AQUA));
            return;
        }
        if (existing != null) {
            destroyImmediately(existing);
        }

        Instance instance = owner.getInstance();
        String worldId = worlds.worldId(instance);
        if (worldId == null || !worlds.isBase(worldId)) {
            sendSystem(owner, Component.text("ステラシード・ゲートは拠点ワールドでのみ開けます。", NamedTextColor.RED));
            return;
        }
        Pos spawn = worlds.findSpawn(worldId);
        if (spawn == null) return;

        PartyFeature.Membership membership = party.membership(owner.getUuid());
        int slot = slotIndexForOwner(owner.getUuid(), membership);
        Pos rawPos = slotPosition(spawn, slot, RING_RADIUS);
        Pos grounded = snapToGround(instance, rawPos);

        OwnerGate gate = new OwnerGate(owner.getUuid(), owner.getUsername(), instance, grounded);
        for (Player candidate : instance.getPlayers()) {
            if (canAccess(gate, candidate)) {
                gate.portal.markInitiallyInsideIfWithinLeaveRadius(candidate);
            }
        }
        portalsByOwner.put(owner.getUuid(), gate);
        gate.portal.mountInteraction(
                entity -> portalsByInteraction.put(entity, gate),
                portalsByInteraction::remove);
        syncPortal(gate, true);
        sendSystem(owner, Component.text(
                "ステラシード・ゲートを開きました（30秒後に自動で閉じます／再クリックで閉じる）。", NamedTextColor.AQUA));
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (OwnerGate gate : List.copyOf(portalsByOwner.values())) {
            destroyImmediately(gate);
        }
        portalsByOwner.clear();
        portalsByInteraction.clear();
    }

    private void registerListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) return;
            OwnerGate gate = portalsByInteraction.get(event.getTarget());
            if (gate == null) return;
            synchronized (this) {
                if (portalsByOwner.get(gate.ownerUserId) == gate) {
                    handleInteractionClick(event.getPlayer(), gate);
                }
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            synchronized (this) {
                OwnerGate owned = portalsByOwner.get(player.getUuid());
                if (owned != null) {
                    destroyImmediately(owned);
                }
                for (OwnerGate gate : portalsByOwner.values()) {
                    gate.portal.forgetPlayer(player, false);
                }
            }
        });
    }

    private void handleInteractionClick(Player player, OwnerGate gate) {
        if (closed || player == null || !player.isOnline() || player.isDead() || gate.closing) return;
        if (!canAccess(gate, player)) {
            return;
        }
        if (player.getUuid().equals(gate.ownerUserId)) {
            beginClose(gate, true);
            sendSystem(player, Component.text("ステラシード・ゲートを閉じました。", NamedTextColor.AQUA));
        } else if (gate.ageTicks >= OPEN_ANIMATION_TICKS) {
            tryEnter(gate, player);
        }
    }

    private boolean canAccess(OwnerGate gate, Player player) {
        if (player == null || !player.isOnline() || player.isRemoved() || player.isDead()) return false;
        if (player.getInstance() != gate.portal.instance()) return false;
        return isPartyAllowed(gate.ownerUserId, player.getUuid(), party.membership(gate.ownerUserId));
    }

    private synchronized void tickAll() {
        if (closed || portalsByOwner.isEmpty()) return;
        for (OwnerGate gate : List.copyOf(portalsByOwner.values())) {
            try {
                gate.ageTicks += TICK_INTERVAL;
                if (gate.closing) {
                    gate.closeElapsedTicks += TICK_INTERVAL;
                    sendBedrockCloseScale(gate);
                    emitClosingParticles(gate);
                    if (gate.closeElapsedTicks >= CLOSE_ANIMATION_TICKS) {
                        destroyImmediately(gate);
                    }
                    continue;
                }
                if (gate.ageTicks >= LIFETIME_TICKS) {
                    beginClose(gate, false);
                    continue;
                }
                syncPortal(gate, false);
                sendBedrockOpenScale(gate);
                emitAmbientParticles(gate);
                checkStepInEntries(gate);
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedPortals#tick:" + gate.ownerUserId, failure);
            }
        }
    }

    private void syncPortal(OwnerGate gate, boolean openingBurst) {
        Instance instance = gate.portal.instance();
        Pos origin = gate.portal.origin();
        if (!instance.isChunkLoaded(origin)) return;
        Set<Player> allowed = new HashSet<>();
        for (Player player : instance.getPlayers()) {
            if (!canAccess(gate, player)) continue;
            if (player.getPosition().distanceSquared(origin) <= VIEW_RADIUS_SQUARED) {
                allowed.add(player);
            }
        }
        gate.portal.syncViewers(allowed, openingBurst, openingBurst || gate.ageTicks < OPEN_ANIMATION_TICKS);
        if (openingBurst && !allowed.isEmpty()) {
            emitOpeningEffects(origin, allowed);
        }
    }

    private void checkStepInEntries(OwnerGate gate) {
        if (gate.closing || gate.ageTicks < OPEN_ANIMATION_TICKS) return;
        for (Player player : gate.portal.currentViewers()) {
            if (!canAccess(gate, player)) continue;
            if (gate.portal.shouldStepIn(player, true)) {
                tryEnter(gate, player);
            }
        }
    }

    private void tryEnter(OwnerGate gate, Player player) {
        if (!canAccess(gate, player)) return;
        if (!gate.portal.tryClaimCooldown(player.getUuid())) return;
        if (stellaWorlds.enter(player, gate.ownerUserId, gate.ownerName)) {
            // 読込失敗・タイムアウト後に立ったまま再度拘束されないよう、次の接触は外へ出てから。
            gate.portal.markExcluded(player.getUuid());
        }
    }

    private void beginClose(OwnerGate gate, boolean manual) {
        if (gate.closing) return;
        gate.closing = true;
        gate.closeElapsedTicks = 0;
        gate.portal.startCloseAnimation(Component.text("ゲートを閉じています...", NamedTextColor.GRAY));
        emitClosingEffects(gate, manual);
    }

    private void destroyImmediately(OwnerGate gate) {
        portalsByOwner.remove(gate.ownerUserId, gate);
        gate.portal.destroy();
    }

    private static void emitOpeningEffects(Pos origin, Collection<Player> viewers) {
        Pos center = origin.add(0, 1.45, 0);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.05, 0.75), 0.08f, 24);
        var glow = new ParticlePacket(Particle.GLOW, center, new Vec(0.85, 1.05, 0.85), 0.05f, 26);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.95, 0.55), 0.14f, 22);
        var beacon = Sound.sound(Key.key("minecraft:block.beacon.activate"), Sound.Source.BLOCK, 0.75f, 1.25f);
        var chime = Sound.sound(Key.key("minecraft:block.amethyst_block.chime"), Sound.Source.BLOCK, 0.7f, 1.15f);
        for (Player viewer : viewers) {
            viewer.sendPackets(rods, glow, swirl);
            viewer.playSound(beacon, origin.x(), origin.y() + 1.4, origin.z());
            viewer.playSound(chime, origin.x(), origin.y() + 1.4, origin.z());
        }
    }

    private static void emitClosingEffects(OwnerGate gate, boolean manual) {
        if (!gate.portal.hasViewers()) return;
        Pos origin = gate.portal.origin();
        Instance instance = gate.portal.instance();
        Pos center = origin.add(0, 1.45, 0);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.6, 0.9, 0.6), 0.18f, 24);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.5, 0.8, 0.5), 0.06f, 16);
        var sound = Sound.sound(Key.key("minecraft:block.beacon.deactivate"), Sound.Source.BLOCK, 0.7f, manual ? 1.15f : 0.95f);
        for (Player viewer : gate.portal.currentViewers()) {
            if (!viewer.isOnline() || viewer.getInstance() != instance) continue;
            viewer.sendPackets(swirl, rods);
            viewer.playSound(sound, origin.x(), origin.y() + 1.4, origin.z());
        }
    }

    private static void emitClosingParticles(OwnerGate gate) {
        if (!gate.portal.hasViewers()) return;
        Pos origin = gate.portal.origin();
        Instance instance = gate.portal.instance();
        double ratio = Math.max(0.1, 1.0 - (double) gate.closeElapsedTicks / CLOSE_ANIMATION_TICKS);
        Pos center = origin.add(0, 1.35 * ratio + 0.2, 0);
        var swirl = new ParticlePacket(Particle.PORTAL, center,
                new Vec(0.55 * ratio, 0.75 * ratio, 0.55 * ratio), 0.12f, 10);
        var rods = new ParticlePacket(Particle.END_ROD, center,
                new Vec(0.35 * ratio, 0.55 * ratio, 0.35 * ratio), 0.04f, 6);
        for (Player viewer : gate.portal.currentViewers()) {
            if (viewer.isOnline() && viewer.getInstance() == instance) {
                viewer.sendPackets(swirl, rods);
            }
        }
    }

    private static void emitAmbientParticles(OwnerGate gate) {
        PortalEntity portal = gate.portal;
        Instance instance = portal.instance();
        Pos origin = portal.origin();
        if (!portal.hasViewers() || !instance.isChunkLoaded(origin)) return;
        double yawRad = Math.toRadians(portal.yawTenths() / 10.0);
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);
        double phase = (gate.ageTicks % 60) / 60.0 * (Math.PI * 2.0);
        double height = 0.45 + 2.15 * ((gate.ageTicks % 40) / 40.0);
        double side = 0.9 + 0.1 * Math.sin(phase);

        Pos left = origin.add(-rightX * side, height, -rightZ * side);
        Pos right = origin.add(rightX * side, 2.6 - (height - 0.45), rightZ * side);
        Pos core = origin.add(0, 1.45, 0);

        List<ServerPacket> packets = List.of(
                new ParticlePacket(Particle.END_ROD, left, new Vec(0.06, 0.1, 0.06), 0.012f, 2),
                new ParticlePacket(Particle.GLOW, right, new Vec(0.06, 0.1, 0.06), 0.016f, 2),
                new ParticlePacket(Particle.ENCHANT, core.add(0, 0.25, 0), new Vec(0.75, 0.95, 0.75), 0.32f, 4),
                new ParticlePacket(Particle.REVERSE_PORTAL, core, new Vec(0.45, 0.75, 0.45), 0.04f, 3));
        for (Player viewer : portal.currentViewers()) {
            if (viewer.isOnline() && viewer.getInstance() == instance) {
                viewer.sendPackets(packets);
            }
        }
    }

    private static void sendBedrockOpenScale(OwnerGate gate) {
        if (gate.ageTicks > OPEN_ANIMATION_TICKS + TICK_INTERVAL) return;
        int percent = Math.min(100, Math.max(15, (int) Math.round(15 + 85.0 * gate.ageTicks / OPEN_ANIMATION_TICKS)));
        gate.portal.sendBedrockScaleUpdate(percent);
    }

    private static void sendBedrockCloseScale(OwnerGate gate) {
        int percent = Math.max(5, (int) Math.round(100.0 * (1.0 - (double) gate.closeElapsedTicks / CLOSE_ANIMATION_TICKS)));
        gate.portal.sendBedrockScaleUpdate(percent);
    }

    private static Pos snapToGround(Instance instance, Pos candidate) {
        if (!instance.isChunkLoaded(candidate)) return candidate;
        int x = candidate.blockX();
        int z = candidate.blockZ();
        int baseY = candidate.blockY();
        for (int dy = 3; dy >= -4; dy--) {
            int y = baseY + dy;
            Block below = instance.getBlock(x, y - 1, z);
            Block feet = instance.getBlock(x, y, z);
            Block head = instance.getBlock(x, y + 1, z);
            if (below.solid() && !below.liquid() && !feet.solid() && !head.solid()) {
                return candidate.withY(y);
            }
        }
        return candidate;
    }
}
