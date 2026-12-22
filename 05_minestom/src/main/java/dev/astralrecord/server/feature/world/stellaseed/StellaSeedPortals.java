package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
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
    private static final double STEP_IN_RADIUS_SQUARED = 1.25 * 1.25;
    private static final double STEP_IN_LEAVE_RADIUS_SQUARED = 2.0 * 2.0;
    private static final double LABEL_HEIGHT = 3.45;
    private static final long ENTRY_COOLDOWN_NANOS = 2_000_000_000L;

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final PartyFeature party;
    private final StellaSeedWorlds stellaWorlds;
    private final MessageCatalog messages;
    private final Predicate<Player> javaPackReady;
    private final Map<UUID, Portal> portalsByOwner = new HashMap<>();
    private final Map<Entity, Portal> portalsByInteraction = new java.util.concurrent.ConcurrentHashMap<>();
    private final Task ticker;
    private boolean closed;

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
        if (player == null || !player.isOnline()) return;
        player.sendMessage(messages.withSystemPrefix(sessions.language(player), body));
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
        Portal existing = portalsByOwner.get(owner.getUuid());
        return existing != null && !existing.closing;
    }

    /** 指定オーナーの展開中ゲートを閉じる（管理コマンドからのデータ削除時など）。 */
    public synchronized boolean closeOwnerGate(UUID ownerUserId) {
        if (ownerUserId == null) return false;
        Portal existing = portalsByOwner.get(ownerUserId);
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
        Portal portal = target == null ? null : portalsByInteraction.get(target);
        if (portal == null) return false;
        handleInteractionClick(player, portal);
        return true;
    }

    /** ワールド選択メニューからステラシードを選択したときにゲートの開閉を切り替える。 */
    public synchronized void toggleForOwner(Player owner) {
        if (closed || owner == null || !owner.isOnline() || owner.isDead()) return;
        if (sessions.gameplay(owner) == null) return;
        Portal existing = portalsByOwner.get(owner.getUuid());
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

        Portal portal = new Portal(owner.getUuid(), owner.getUsername(), instance, grounded);
        for (Player candidate : instance.getPlayers()) {
            if (canAccess(portal, candidate)
                    && withinHorizontal(candidate.getPosition(), grounded, STEP_IN_LEAVE_RADIUS_SQUARED)) {
                portal.initiallyInside.add(candidate.getUuid());
            }
        }
        portalsByOwner.put(owner.getUuid(), portal);
        attachInteraction(portal);
        syncPortal(portal, true);
        sendSystem(owner, Component.text(
                "ステラシード・ゲートを開きました（30秒後に自動で閉じます／再クリックで閉じる）。", NamedTextColor.AQUA));
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (Portal portal : List.copyOf(portalsByOwner.values())) {
            destroyImmediately(portal);
        }
        portalsByOwner.clear();
        portalsByInteraction.clear();
    }

    private void registerListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) return;
            Portal portal = portalsByInteraction.get(event.getTarget());
            if (portal == null) return;
            synchronized (this) {
                if (portalsByOwner.get(portal.ownerUserId) == portal) {
                    handleInteractionClick(event.getPlayer(), portal);
                }
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            synchronized (this) {
                Portal owned = portalsByOwner.get(player.getUuid());
                if (owned != null) {
                    destroyImmediately(owned);
                }
                for (Portal portal : portalsByOwner.values()) {
                    portal.hide(player, false);
                    portal.initiallyInside.remove(player.getUuid());
                    portal.entryCooldownUntil.remove(player.getUuid());
                }
            }
        });
    }

    private void handleInteractionClick(Player player, Portal portal) {
        if (closed || player == null || !player.isOnline() || player.isDead() || portal.closing) return;
        if (!canAccess(portal, player)) {
            return;
        }
        if (player.getUuid().equals(portal.ownerUserId)) {
            beginClose(portal, true);
            sendSystem(player, Component.text("ステラシード・ゲートを閉じました。", NamedTextColor.AQUA));
        } else if (portal.ageTicks >= OPEN_ANIMATION_TICKS) {
            tryEnter(portal, player);
        }
    }

    private boolean canAccess(Portal portal, Player player) {
        if (player == null || !player.isOnline() || player.isRemoved() || player.isDead()) return false;
        if (player.getInstance() != portal.instance) return false;
        return isPartyAllowed(portal.ownerUserId, player.getUuid(), party.membership(portal.ownerUserId));
    }

    private synchronized void tickAll() {
        if (closed || portalsByOwner.isEmpty()) return;
        for (Portal portal : List.copyOf(portalsByOwner.values())) {
            try {
                portal.ageTicks += TICK_INTERVAL;
                if (portal.closing) {
                    portal.closeElapsedTicks += TICK_INTERVAL;
                    sendBedrockCloseScale(portal);
                    emitClosingParticles(portal);
                    if (portal.closeElapsedTicks >= CLOSE_ANIMATION_TICKS) {
                        destroyImmediately(portal);
                    }
                    continue;
                }
                if (portal.ageTicks >= LIFETIME_TICKS) {
                    beginClose(portal, false);
                    continue;
                }
                syncPortal(portal, false);
                sendBedrockOpenScale(portal);
                emitAmbientParticles(portal);
                checkStepInEntries(portal);
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedPortals#tick:" + portal.ownerUserId, failure);
            }
        }
    }

    private void attachInteraction(Portal portal) {
        var interaction = new Entity(EntityType.INTERACTION);
        interaction.setAutoViewable(false);
        interaction.setNoGravity(true);
        interaction.setHasPhysics(false);
        interaction.setBoundingBox(2.0, 2.8, 2.0);
        interaction.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(2.0f);
            meta.setHeight(2.8f);
            meta.setResponse(true);
        });
        portal.interaction = interaction;
        portalsByInteraction.put(interaction, portal);
        var mounted = interaction.setInstance(portal.instance, portal.origin.withView(0f, 0f));
        ServerExceptions.observe("StellaSeedPortals#mountInteraction:" + portal.ownerUserId, mounted);
    }

    private void syncPortal(Portal portal, boolean openingBurst) {
        if (!portal.instance.isChunkLoaded(portal.origin)) return;
        Set<Player> allowed = new HashSet<>();
        for (Player player : portal.instance.getPlayers()) {
            if (!canAccess(portal, player)) continue;
            if (player.getPosition().distanceSquared(portal.origin) <= VIEW_RADIUS_SQUARED) {
                allowed.add(player);
            }
        }
        portal.syncViewers(allowed, openingBurst);
        if (openingBurst && !allowed.isEmpty()) {
            emitOpeningEffects(portal, allowed);
        }
    }

    private void checkStepInEntries(Portal portal) {
        if (portal.closing || portal.ageTicks < OPEN_ANIMATION_TICKS) return;
        for (Player player : List.copyOf(portal.viewers.keySet())) {
            if (!canAccess(portal, player) || player.getGameMode() == GameMode.SPECTATOR
                    || player.getOpenInventory() != null) {
                continue;
            }
            Pos pos = player.getPosition();
            double dy = pos.y() - portal.origin.y();
            UUID id = player.getUuid();
            if (portal.initiallyInside.contains(id)) {
                if (!withinHorizontal(pos, portal.origin, STEP_IN_LEAVE_RADIUS_SQUARED) || dy < -1.0 || dy > 3.2) {
                    portal.initiallyInside.remove(id);
                }
                continue;
            }
            if (dy >= -0.5 && dy <= 2.6 && withinHorizontal(pos, portal.origin, STEP_IN_RADIUS_SQUARED)) {
                tryEnter(portal, player);
            }
        }
    }

    private void tryEnter(Portal portal, Player player) {
        if (!canAccess(portal, player)) return;
        long now = System.nanoTime();
        Long until = portal.entryCooldownUntil.get(player.getUuid());
        if (until != null && now < until) return;
        portal.entryCooldownUntil.put(player.getUuid(), now + ENTRY_COOLDOWN_NANOS);
        if (stellaWorlds.enter(player, portal.ownerUserId, portal.ownerName)) {
            // 読込失敗・タイムアウト後に立ったまま再度拘束されないよう、次の接触は外へ出てから。
            portal.initiallyInside.add(player.getUuid());
        }
    }

    private void beginClose(Portal portal, boolean manual) {
        if (portal.closing) return;
        portal.closing = true;
        portal.closeElapsedTicks = 0;
        portal.detachInteraction();
        portal.startCloseAnimation();
        emitClosingEffects(portal, manual);
    }

    private void destroyImmediately(Portal portal) {
        portalsByOwner.remove(portal.ownerUserId, portal);
        portal.destroyAll();
    }

    private static void emitOpeningEffects(Portal portal, Collection<Player> viewers) {
        Pos center = portal.origin.add(0, 1.45, 0);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.05, 0.75), 0.08f, 24);
        var glow = new ParticlePacket(Particle.GLOW, center, new Vec(0.85, 1.05, 0.85), 0.05f, 26);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.95, 0.55), 0.14f, 22);
        var beacon = Sound.sound(Key.key("minecraft:block.beacon.activate"), Sound.Source.BLOCK, 0.75f, 1.25f);
        var chime = Sound.sound(Key.key("minecraft:block.amethyst_block.chime"), Sound.Source.BLOCK, 0.7f, 1.15f);
        for (Player viewer : viewers) {
            viewer.sendPackets(rods, glow, swirl);
            viewer.playSound(beacon, portal.origin.x(), portal.origin.y() + 1.4, portal.origin.z());
            viewer.playSound(chime, portal.origin.x(), portal.origin.y() + 1.4, portal.origin.z());
        }
    }

    private static void emitClosingEffects(Portal portal, boolean manual) {
        if (portal.viewers.isEmpty()) return;
        Pos center = portal.origin.add(0, 1.45, 0);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.6, 0.9, 0.6), 0.18f, 24);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.5, 0.8, 0.5), 0.06f, 16);
        var sound = Sound.sound(Key.key("minecraft:block.beacon.deactivate"), Sound.Source.BLOCK, 0.7f, manual ? 1.15f : 0.95f);
        for (Player viewer : portal.viewers.keySet()) {
            if (!viewer.isOnline() || viewer.getInstance() != portal.instance) continue;
            viewer.sendPackets(swirl, rods);
            viewer.playSound(sound, portal.origin.x(), portal.origin.y() + 1.4, portal.origin.z());
        }
    }

    private static void emitClosingParticles(Portal portal) {
        if (portal.viewers.isEmpty()) return;
        double ratio = Math.max(0.1, 1.0 - (double) portal.closeElapsedTicks / CLOSE_ANIMATION_TICKS);
        Pos center = portal.origin.add(0, 1.35 * ratio + 0.2, 0);
        var swirl = new ParticlePacket(Particle.PORTAL, center,
                new Vec(0.55 * ratio, 0.75 * ratio, 0.55 * ratio), 0.12f, 10);
        var rods = new ParticlePacket(Particle.END_ROD, center,
                new Vec(0.35 * ratio, 0.55 * ratio, 0.35 * ratio), 0.04f, 6);
        for (Player viewer : portal.viewers.keySet()) {
            if (viewer.isOnline() && viewer.getInstance() == portal.instance) {
                viewer.sendPackets(swirl, rods);
            }
        }
    }

    private static void emitAmbientParticles(Portal portal) {
        if (portal.viewers.isEmpty() || !portal.instance.isChunkLoaded(portal.origin)) return;
        double yawRad = Math.toRadians(portal.yawTenths / 10.0);
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);
        double phase = (portal.ageTicks % 60) / 60.0 * (Math.PI * 2.0);
        double height = 0.45 + 2.15 * ((portal.ageTicks % 40) / 40.0);
        double side = 0.9 + 0.1 * Math.sin(phase);

        Pos left = portal.origin.add(-rightX * side, height, -rightZ * side);
        Pos right = portal.origin.add(rightX * side, 2.6 - (height - 0.45), rightZ * side);
        Pos core = portal.origin.add(0, 1.45, 0);

        List<ServerPacket> packets = List.of(
                new ParticlePacket(Particle.END_ROD, left, new Vec(0.06, 0.1, 0.06), 0.012f, 2),
                new ParticlePacket(Particle.GLOW, right, new Vec(0.06, 0.1, 0.06), 0.016f, 2),
                new ParticlePacket(Particle.ENCHANT, core.add(0, 0.25, 0), new Vec(0.75, 0.95, 0.75), 0.32f, 4),
                new ParticlePacket(Particle.REVERSE_PORTAL, core, new Vec(0.45, 0.75, 0.45), 0.04f, 3));
        for (Player viewer : portal.viewers.keySet()) {
            if (viewer.isOnline() && viewer.getInstance() == portal.instance) {
                viewer.sendPackets(packets);
            }
        }
    }

    private static void sendBedrockOpenScale(Portal portal) {
        if (portal.ageTicks > OPEN_ANIMATION_TICKS + TICK_INTERVAL) return;
        int percent = Math.min(100, Math.max(15, (int) Math.round(15 + 85.0 * portal.ageTicks / OPEN_ANIMATION_TICKS)));
        portal.sendBedrockScaleUpdate(percent);
    }

    private static void sendBedrockCloseScale(Portal portal) {
        int percent = Math.max(5, (int) Math.round(100.0 * (1.0 - (double) portal.closeElapsedTicks / CLOSE_ANIMATION_TICKS)));
        portal.sendBedrockScaleUpdate(percent);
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

    private static boolean withinHorizontal(Pos a, Pos b, double radiusSquared) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz <= radiusSquared;
    }

    private record Model(
            List<ServerPacket> spawn,
            DestroyEntitiesPacket destroy,
            ServerPacket openExpandMetadata,
            ServerPacket closeShrinkMetadata) {}

    private record ViewerState(Model model, Component label) {}

    private final class Portal {
        final UUID ownerUserId;
        final String ownerName;
        final Instance instance;
        final Pos origin;
        final int yawTenths;
        final Map<Player, ViewerState> viewers = new HashMap<>();
        final Set<UUID> initiallyInside = new HashSet<>();
        final Map<UUID, Long> entryCooldownUntil = new HashMap<>();
        final Entity label = new Entity(EntityType.TEXT_DISPLAY);
        final SpawnEntityPacket labelSpawn;
        final DestroyEntitiesPacket labelDestroy;
        final int bedrockMarkerEntityId;
        final Model javaModelOpening;
        final Model javaModelSteady;
        final Model javaFallback;
        final Model bedrockModelOpening;
        final Model bedrockModelSteady;
        Entity interaction;
        int ageTicks;
        boolean closing;
        int closeElapsedTicks;
        int lastBedrockScalePercent = 15;

        Portal(UUID ownerUserId, String ownerName, Instance instance, Pos origin) {
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.instance = instance;
            this.origin = origin;
            this.yawTenths = Math.floorMod(Math.round((origin.yaw() % 360f) * 10f), 3600);
            Pos flatOrigin = origin.withView(0f, 0f);

            var marker = new Entity(EntityType.TEXT_DISPLAY);
            var fallbackItem = new ItemEntity(ItemStack.of(Material.NETHER_STAR));
            marker.setNoGravity(true);
            fallbackItem.setNoGravity(true);
            this.bedrockMarkerEntityId = marker.getEntityId();
            long initialScaleBits = 15L << 32;
            long yawBits = (long) yawTenths << 40;
            var bedrockDestroy = new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallbackItem.getEntityId()));
            bedrockModelOpening = new Model(
                    List.of(
                            bedrockSpawn(marker, flatOrigin, yawBits | initialScaleBits), marker.getMetadataPacket(),
                            bedrockSpawn(fallbackItem, flatOrigin.add(0, 1.25, 0), yawBits), fallbackItem.getMetadataPacket()),
                    bedrockDestroy, null, null);
            // 展開アニメ終了後に視界へ入った Bedrock 閲覧者は 100% スケール（scalePercent=0）で直接表示する。
            bedrockModelSteady = new Model(
                    List.of(
                            bedrockSpawn(marker, flatOrigin, yawBits), marker.getMetadataPacket(),
                            bedrockSpawn(fallbackItem, flatOrigin.add(0, 1.25, 0), yawBits), fallbackItem.getMetadataPacket()),
                    bedrockDestroy, null, null);

            double halfAngle = Math.toRadians(-yawTenths / 10.0) / 2.0;
            float[] rotation = {0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)};

            var openingItem = createJavaPortalEntity(rotation, new Vec(0.08, 0.08, 0.08));
            List<ServerPacket> openingSpawn = List.of(
                    spawn(openingItem, flatOrigin, openingItem.getUuid()), openingItem.getMetadataPacket());
            openingItem.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(OPEN_ANIMATION_TICKS);
                meta.setScale(Vec.ONE);
            });
            ServerPacket openMeta = openingItem.getMetadataPacket();
            openingItem.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(CLOSE_ANIMATION_TICKS);
                meta.setScale(new Vec(0.05, 0.05, 0.05));
            });
            ServerPacket openingCloseMeta = openingItem.getMetadataPacket();
            javaModelOpening = new Model(openingSpawn, new DestroyEntitiesPacket(openingItem.getEntityId()),
                    openMeta, openingCloseMeta);

            var steadyItem = createJavaPortalEntity(rotation, Vec.ONE);
            List<ServerPacket> steadySpawn = List.of(
                    spawn(steadyItem, flatOrigin, steadyItem.getUuid()), steadyItem.getMetadataPacket());
            steadyItem.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(CLOSE_ANIMATION_TICKS);
                meta.setScale(new Vec(0.05, 0.05, 0.05));
            });
            javaModelSteady = new Model(steadySpawn, new DestroyEntitiesPacket(steadyItem.getEntityId()),
                    null, steadyItem.getMetadataPacket());

            var fallbackStar = new Entity(EntityType.ITEM_DISPLAY);
            fallbackStar.setNoGravity(true);
            fallbackStar.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setItemStack(ItemStack.of(Material.NETHER_STAR));
                meta.setScale(new Vec(1.1, 1.1, 1.1));
            });
            List<ServerPacket> fbSpawn = List.of(
                    spawn(fallbackStar, flatOrigin.add(0, 1.4, 0), fallbackStar.getUuid()), fallbackStar.getMetadataPacket());
            fallbackStar.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(CLOSE_ANIMATION_TICKS);
                meta.setScale(new Vec(0.05, 0.05, 0.05));
            });
            javaFallback = new Model(fbSpawn, new DestroyEntitiesPacket(fallbackStar.getEntityId()),
                    null, fallbackStar.getMetadataPacket());

            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setShadow(true);
                meta.setLineWidth(320);
            });
            labelSpawn = spawn(label, flatOrigin.add(0, LABEL_HEIGHT, 0), label.getUuid());
            labelDestroy = new DestroyEntitiesPacket(label.getEntityId());
        }

        private Entity createJavaPortalEntity(float[] rotation, Vec scale) {
            var item = new Entity(EntityType.ITEM_DISPLAY);
            item.setNoGravity(true);
            item.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                // 透過レンダーレイヤー（STAINED_GLASS）＋輝度15で透明感のあるオーロラ星環を描画する。
                meta.setItemStack(ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS)
                        .with(DataComponents.ITEM_MODEL, ITEM_MODEL));
                meta.setBrightness(15, 15);
                meta.setLeftRotation(rotation);
                meta.setScale(scale);
            });
            return item;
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

        void syncViewers(Set<Player> allowed, boolean opening) {
            for (Player old : List.copyOf(viewers.keySet())) {
                if (!allowed.contains(old)) {
                    hide(old, true);
                }
            }
            for (Player viewer : allowed) {
                if (interaction != null && !interaction.isRemoved() && !interaction.isViewer(viewer)) {
                    interaction.addViewer(viewer);
                }
                Model target;
                if (BedrockInventoryBridge.isBedrock(viewer)) {
                    ViewerState existing = viewers.get(viewer);
                    if (existing != null && (existing.model() == bedrockModelOpening || existing.model() == bedrockModelSteady)) {
                        target = existing.model();
                    } else {
                        target = (opening || ageTicks < OPEN_ANIMATION_TICKS) ? bedrockModelOpening : bedrockModelSteady;
                    }
                } else if (javaPackReady.test(viewer)) {
                    ViewerState existing = viewers.get(viewer);
                    if (existing != null && (existing.model() == javaModelOpening || existing.model() == javaModelSteady)) {
                        target = existing.model();
                    } else {
                        target = opening ? javaModelOpening : javaModelSteady;
                    }
                } else {
                    target = javaFallback;
                }
                Component nextLabel = buildLabel(viewer);
                ViewerState old = viewers.get(viewer);
                if (old != null && old.model() == target && old.label().equals(nextLabel)) continue;
                if (old == null || old.model() != target) {
                    if (old != null && old.model() != null) viewer.sendPacket(old.model().destroy());
                    viewer.sendPackets(target.spawn());
                    if (target.openExpandMetadata() != null) {
                        ServerPacket expand = target.openExpandMetadata();
                        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                            synchronized (StellaSeedPortals.this) {
                                ViewerState latest = viewers.get(viewer);
                                if (!closed && !closing && portalsByOwner.get(ownerUserId) == this
                                        && latest != null && latest.model() == target
                                        && viewer.isOnline() && viewer.getInstance() == instance) {
                                    viewer.sendPacket(expand);
                                }
                            }
                        });
                    }
                }
                if (old == null || !old.label().equals(nextLabel)) {
                    if (old == null) viewer.sendPacket(labelSpawn);
                    ((TextDisplayMeta) label.getEntityMeta()).setText(nextLabel);
                    viewer.sendPacket(label.getMetadataPacket());
                }
                viewers.put(viewer, new ViewerState(target, nextLabel));
            }
        }

        void startCloseAnimation() {
            Component closingLabel = Component.text("ゲートを閉じています...", NamedTextColor.GRAY);
            ((TextDisplayMeta) label.getEntityMeta()).setText(closingLabel);
            ServerPacket labelMeta = label.getMetadataPacket();
            for (var entry : viewers.entrySet()) {
                Player viewer = entry.getKey();
                if (!viewer.isOnline() || viewer.isRemoved() || viewer.getInstance() != instance) continue;
                viewer.sendPacket(labelMeta);
                ServerPacket shrink = entry.getValue().model().closeShrinkMetadata();
                if (shrink != null) viewer.sendPacket(shrink);
            }
            sendBedrockScaleUpdate(75);
        }

        void sendBedrockScaleUpdate(int scalePercent) {
            int clamped = Math.max(1, Math.min(200, scalePercent));
            if (clamped == lastBedrockScalePercent) return;
            lastBedrockScalePercent = clamped;
            long payload = ((long) clamped << 32) | Integer.toUnsignedLong(bedrockMarkerEntityId);
            UUID updateUuid = new UUID(BEDROCK_UPDATE_MARKER, payload);
            int transientId = Entity.generateId();
            var packet = new SpawnEntityPacket(transientId, updateUuid, EntityType.TEXT_DISPLAY,
                    origin.withView(0f, 0f), 0f, 0, Vec.ZERO);
            for (Player viewer : viewers.keySet()) {
                if (BedrockInventoryBridge.isBedrock(viewer) && viewer.isOnline() && viewer.getInstance() == instance) {
                    viewer.sendPacket(packet);
                }
            }
        }

        void hide(Player viewer, boolean sendDestroy) {
            if (interaction != null && !interaction.isRemoved() && interaction.isViewer(viewer)) {
                interaction.removeViewer(viewer);
            }
            ViewerState old = viewers.remove(viewer);
            if (old == null || !sendDestroy || !viewer.isOnline() || viewer.isRemoved()) return;
            viewer.sendPacket(labelDestroy);
            if (old.model() != null) viewer.sendPacket(old.model().destroy());
        }

        void detachInteraction() {
            if (interaction != null) {
                portalsByInteraction.remove(interaction);
                if (!interaction.isRemoved()) {
                    try {
                        interaction.remove();
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaSeedPortals#detachInteraction:" + ownerUserId, failure);
                    }
                }
                interaction = null;
            }
        }

        void destroyAll() {
            detachInteraction();
            for (Player viewer : List.copyOf(viewers.keySet())) {
                hide(viewer, true);
            }
            viewers.clear();
            initiallyInside.clear();
            entryCooldownUntil.clear();
        }

        private SpawnEntityPacket bedrockSpawn(Entity entity, Pos point, long payload) {
            return spawn(entity, point, new UUID(BEDROCK_MARKER, payload | Integer.toUnsignedLong(entity.getEntityId())));
        }

        private SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
            return new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(), point, 0f, 0, Vec.ZERO);
        }
    }
}
