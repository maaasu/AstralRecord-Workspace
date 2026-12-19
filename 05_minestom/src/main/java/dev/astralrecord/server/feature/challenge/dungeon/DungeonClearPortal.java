package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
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
    private static final double STEP_IN_RADIUS_SQUARED = 1.2 * 1.2;
    private static final double STEP_IN_LEAVE_RADIUS_SQUARED = 1.9 * 1.9;
    private static final double SNEAK_RADIUS_SQUARED = 1.8 * 1.8;
    private static final double PROMPT_HEIGHT = 3.35;

    private final Predicate<Player> javaPackReady;
    private final Function<Player, Component> promptText;
    private final Map<UUID, Portal> portals = new HashMap<>();
    private final Set<Instance> activeInstances = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Entity> interactionEntities = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Task ticker;
    private boolean closed;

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
        var portal = new Portal(runId, instance, origin);
        if (members != null) {
            for (var member : members) {
                if (member != null && member.getInstance() == instance && withinHorizontal(member.getPosition(), origin, STEP_IN_LEAVE_RADIUS_SQUARED)) {
                    portal.initiallyInside.add(member.getUuid());
                }
            }
        }
        portals.put(runId, portal);
        activeInstances.add(instance);
        boolean loadedNow = instance.isChunkLoaded(origin);
        attachInteraction(portal, !loadedNow);
        if (loadedNow) {
            syncPortal(portal, true);
        }
    }

    /** ポータルへ歩み込んで帰還すべきタイミングかを判定する。 */
    public synchronized boolean shouldStepInReturn(UUID runId, Player player) {
        if (closed || runId == null || player == null || !player.isOnline() || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR || player.getOpenInventory() != null) {
            return false;
        }
        Portal portal = portals.get(runId);
        if (portal == null || player.getInstance() != portal.instance || portal.ageTicks < OPEN_GRACE_TICKS) {
            return false;
        }
        Pos pos = player.getPosition();
        double dy = pos.y() - portal.origin.y();
        UUID playerId = player.getUuid();
        if (portal.initiallyInside.contains(playerId)) {
            if (!withinHorizontal(pos, portal.origin, STEP_IN_LEAVE_RADIUS_SQUARED) || dy < -1.0 || dy > 3.2) {
                portal.initiallyInside.remove(playerId);
            }
            return false;
        }
        return dy >= -0.5 && dy <= 2.6 && withinHorizontal(pos, portal.origin, STEP_IN_RADIUS_SQUARED);
    }

    /** 右クリックされた対象が、このダンジョンの帰還ポータルか判定する。 */
    public synchronized boolean matchesInteraction(UUID runId, Entity target) {
        Portal portal = runId == null || target == null ? null : portals.get(runId);
        return portal != null && portal.interaction != null
                && portal.interaction == target && !portal.interaction.isRemoved();
    }

    /** ポータル付近でのスニーク帰還対象か判定する。 */
    public synchronized boolean isInSneakRange(UUID runId, Player player) {
        if (closed || runId == null || player == null || !player.isOnline() || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR || player.getOpenInventory() != null) {
            return false;
        }
        Portal portal = portals.get(runId);
        if (portal == null || player.getInstance() != portal.instance || portal.ageTicks < OPEN_GRACE_TICKS) {
            return false;
        }
        Pos pos = player.getPosition();
        double dy = pos.y() - portal.origin.y();
        return dy >= -1.0 && dy <= 3.0 && withinHorizontal(pos, portal.origin, SNEAK_RADIUS_SQUARED);
    }

    /** ポータル帰還を1接続につき重複発火させないクールダウンを確保する。 */
    public synchronized boolean tryClaimReturn(UUID runId, Player player) {
        if (closed || runId == null || player == null || !player.isOnline() || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        Portal portal = portals.get(runId);
        if (portal == null || player.getInstance() != portal.instance) return false;
        long now = System.nanoTime();
        Long until = portal.returnCooldownUntil.get(player.getUuid());
        if (until != null && now < until) return false;
        portal.returnCooldownUntil.put(player.getUuid(), now + RETURN_COOLDOWN_NANOS);
        return true;
    }

    /** 帰還処理が受理されなかった場合に確保済みクールダウンを戻す。 */
    public synchronized void releaseReturnClaim(UUID runId, Player player) {
        Portal portal = runId == null || player == null ? null : portals.get(runId);
        if (portal != null) portal.returnCooldownUntil.remove(player.getUuid());
    }

    /** 帰還処理の受理後に効果音と粒子演出を再生する。 */
    public synchronized void playReturnEffect(UUID runId, Player player) {
        Portal portal = runId == null || player == null ? null : portals.get(runId);
        if (portal == null) return;
        Pos center = portal.origin.add(0, 1.35, 0);
        try {
            player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                    Sound.Source.PLAYER, 0.72f, 1.18f), Sound.Emitter.self());
            player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                    Sound.Source.PLAYER, 0.65f, 1.25f), Sound.Emitter.self());
            if (portal.instance.isChunkLoaded(portal.origin)) {
                var burst = new ParticlePacket(Particle.END_ROD, center, new Vec(0.45, 0.75, 0.45), 0.08f, 18);
                var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.85, 0.55), 0.14f, 20);
                for (var viewer : portal.instance.getPlayers()) {
                    if (viewer.isOnline() && viewer.getPosition().distanceSquared(portal.origin) <= VIEW_RADIUS_SQUARED) {
                        viewer.sendPackets(burst, swirl);
                    }
                }
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("DungeonClearPortal#playReturnEffect:" + portal.runId, failure);
        }
    }

    public synchronized void forget(Player player, boolean sendDestroy) {
        if (player == null) return;
        for (var portal : portals.values()) {
            portal.hide(player, sendDestroy);
            portal.initiallyInside.remove(player.getUuid());
            portal.returnCooldownUntil.remove(player.getUuid());
        }
    }

    public synchronized void closeRun(UUID runId) {
        Portal portal = portals.remove(runId);
        if (portal != null) {
            portal.destroyAll();
            boolean stillUsed = portals.values().stream().anyMatch(other -> other.instance == portal.instance);
            if (!stillUsed) activeInstances.remove(portal.instance);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (var portal : portals.values()) portal.destroyAll();
        portals.clear();
        activeInstances.clear();
        interactionEntities.clear();
    }

    private synchronized void tickAll() {
        if (closed || portals.isEmpty()) return;
        for (var portal : List.copyOf(portals.values())) {
            try {
                portal.ageTicks += TICK_INTERVAL;
                syncPortal(portal, false);
                emitAmbientParticles(portal);
            } catch (RuntimeException failure) {
                ServerExceptions.report("DungeonClearPortal#tick:" + portal.runId, failure);
            }
        }
    }

    private void attachInteraction(Portal portal, boolean syncAfterMount) {
        Runnable mount = () -> {
            synchronized (this) {
                if (closed || portals.get(portal.runId) != portal) return;
                clearNonSolidFloorDecor(portal.instance, portal.origin);
                var interaction = new Entity(EntityType.INTERACTION);
                interaction.setNoGravity(true);
                interaction.setHasPhysics(false);
                interaction.setBoundingBox(2.0, 2.8, 2.0);
                interaction.editEntityMeta(InteractionMeta.class, meta -> {
                    meta.setWidth(2.0f);
                    meta.setHeight(2.8f);
                    meta.setResponse(true);
                });
                portal.interaction = interaction;
                interactionEntities.add(interaction);
                var mounted = interaction.setInstance(portal.instance, portal.origin.withView(0f, 0f));
                ServerExceptions.observe("DungeonClearPortal#mountInteraction:" + portal.runId, mounted);
                if (syncAfterMount) {
                    syncPortal(portal, true);
                }
            }
        };
        if (portal.instance.isChunkLoaded(portal.origin)) {
            mount.run();
        } else {
            var load = portal.instance.loadChunk(portal.origin);
            ServerExceptions.observe("DungeonClearPortal#loadChunk:" + portal.runId, load);
            load.whenComplete((chunk, failure) -> {
                if (failure == null) {
                    MinecraftServer.getSchedulerManager().scheduleNextTick(mount);
                }
            });
        }
    }

    private static void clearNonSolidFloorDecor(Instance instance, Pos origin) {
        if (!instance.isChunkLoaded(origin)) return;
        Block current = instance.getBlock(origin);
        if (!current.air() && !current.solid() && !current.compare(Block.CHEST)) {
            instance.setBlock(origin, Block.AIR);
        }
    }

    private void syncPortal(Portal portal, boolean openingBurst) {
        if (!portal.instance.isChunkLoaded(portal.origin)) return;
        Set<Player> nextViewers = new HashSet<>();
        for (Player player : portal.instance.getPlayers()) {
            if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
            if (player.getPosition().distanceSquared(portal.origin) <= VIEW_RADIUS_SQUARED) {
                nextViewers.add(player);
            }
        }
        portal.updateViewers(nextViewers, openingBurst);
        if (openingBurst && !nextViewers.isEmpty()) {
            emitOpeningEffects(portal, nextViewers);
        }
    }

    private static void emitOpeningEffects(Portal portal, Collection<Player> viewers) {
        Pos center = portal.origin.add(0, 1.45, 0);
        var rods = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.05, 0.75), 0.08f, 24);
        var enchant = new ParticlePacket(Particle.ENCHANT, center.add(0, 0.2, 0), new Vec(0.95, 1.1, 0.95), 0.6f, 28);
        var swirl = new ParticlePacket(Particle.PORTAL, center, new Vec(0.55, 0.95, 0.55), 0.14f, 20);
        var openFrame = Sound.sound(Key.key("minecraft:block.end_portal_frame.fill"), Sound.Source.BLOCK, 0.85f, 1.15f);
        var openChime = Sound.sound(Key.key("minecraft:block.beacon.power_select"), Sound.Source.BLOCK, 0.60f, 1.25f);
        for (Player viewer : viewers) {
            viewer.sendPackets(rods, enchant, swirl);
            viewer.playSound(openFrame, portal.origin.x(), portal.origin.y() + 1.4, portal.origin.z());
            viewer.playSound(openChime, portal.origin.x(), portal.origin.y() + 1.4, portal.origin.z());
        }
    }

    private static void emitAmbientParticles(Portal portal) {
        if (portal.viewers.isEmpty() || !portal.instance.isChunkLoaded(portal.origin)) return;
        double yawRad = Math.toRadians(portal.yawTenths / 10.0);
        // ポータル左右の柱軸（yaw=0 で X 方向）に沿って星粒を上昇させる。
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);
        double phase = (portal.ageTicks % 80) / 80.0 * (Math.PI * 2.0);
        double height = 0.45 + 2.15 * ((portal.ageTicks % 40) / 40.0);
        double side = 0.88 + 0.12 * Math.sin(phase);

        Pos leftPillar = portal.origin.add(-rightX * side, height, -rightZ * side);
        Pos rightPillar = portal.origin.add(rightX * side, 2.6 - (height - 0.45), rightZ * side);
        Pos core = portal.origin.add(0, 1.35, 0);

        var packets = new ArrayList<ServerPacket>(4);
        packets.add(new ParticlePacket(Particle.END_ROD, leftPillar, new Vec(0.06, 0.08, 0.06), 0.012f, 1));
        packets.add(new ParticlePacket(Particle.END_ROD, rightPillar, new Vec(0.06, 0.08, 0.06), 0.012f, 1));
        packets.add(new ParticlePacket(Particle.ENCHANT, core, new Vec(0.65, 0.9, 0.65), 0.35f, 4));
        if ((portal.ageTicks / TICK_INTERVAL) % 2 == 0) {
            packets.add(new ParticlePacket(Particle.PORTAL, core, new Vec(0.50, 0.85, 0.50), 0.08f, 4));
        }
        for (Player viewer : portal.viewers.keySet()) {
            if (viewer.isOnline() && viewer.getInstance() == portal.instance) {
                viewer.sendPackets(packets);
            }
        }
    }

    private static boolean withinHorizontal(Pos a, Pos b, double radiusSquared) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz <= radiusSquared;
    }

    private record Model(List<ServerPacket> spawn, DestroyEntitiesPacket destroy, ServerPacket expandMetadata) {}

    private record ViewerState(Model model, Component prompt) {}

    private final class Portal {
        final UUID runId;
        final Instance instance;
        final Pos origin;
        final int yawTenths;
        final Map<Player, ViewerState> viewers = new HashMap<>();
        final Set<UUID> initiallyInside = new HashSet<>();
        final Map<UUID, Long> returnCooldownUntil = new HashMap<>();
        final Entity label = new Entity(EntityType.TEXT_DISPLAY);
        final SpawnEntityPacket labelSpawn;
        final DestroyEntitiesPacket labelDestroy = new DestroyEntitiesPacket(label.getEntityId());
        final Model javaModelOpening;
        final Model javaModelSteady;
        final Model javaFallbackModel;
        final Model bedrockModel;
        Entity interaction;
        int ageTicks;

        Portal(UUID runId, Instance instance, Pos origin) {
            this.runId = runId;
            this.instance = instance;
            this.origin = origin;
            this.yawTenths = Math.floorMod(Math.round((origin.yaw() % 360f) * 10f), 3600);
            Pos flatOrigin = origin.withView(0f, 0f);

            // Bedrock: Geyser Extension が ASTDRPTL マーカーで astralrecord:dungeon_return_portal へ置換する。
            var marker = new Entity(EntityType.TEXT_DISPLAY);
            var fallback = new ItemEntity(ItemStack.of(Material.NETHER_STAR));
            marker.setNoGravity(true);
            fallback.setNoGravity(true);
            long payload = (long) yawTenths << 40;
            bedrockModel = new Model(
                    List.of(
                            bedrockSpawn(marker, flatOrigin, payload), marker.getMetadataPacket(),
                            bedrockSpawn(fallback, flatOrigin.add(0, 1.25, 0), payload), fallback.getMetadataPacket()),
                    new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallback.getEntityId())),
                    null);

            // Java（対応パック適用済み）: 出現直後は縮小状態から12tickで展開補間する。
            double halfAngle = Math.toRadians(-yawTenths / 10.0) / 2.0;
            float[] rotation = {0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)};

            var openingItem = createJavaPortalEntity(rotation, new Vec(0.15, 0.15, 0.15));
            List<ServerPacket> initialSpawn = List.of(
                    spawn(openingItem, flatOrigin, openingItem.getUuid()),
                    openingItem.getMetadataPacket());
            openingItem.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(OPEN_ANIMATION_TICKS);
                meta.setScale(Vec.ONE);
            });
            javaModelOpening = new Model(
                    initialSpawn,
                    new DestroyEntitiesPacket(openingItem.getEntityId()),
                    openingItem.getMetadataPacket());

            var steadyItem = createJavaPortalEntity(rotation, Vec.ONE);
            javaModelSteady = new Model(
                    List.of(spawn(steadyItem, flatOrigin, steadyItem.getUuid()), steadyItem.getMetadataPacket()),
                    new DestroyEntitiesPacket(steadyItem.getEntityId()),
                    null);

            // Java（非対応パックフォールバック）: 浮遊するネザースター＋パーティクルで帰還地点を明示する。
            var fallbackStar = new Entity(EntityType.ITEM_DISPLAY);
            fallbackStar.setNoGravity(true);
            fallbackStar.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setItemStack(ItemStack.of(Material.NETHER_STAR));
                meta.setScale(new Vec(1.1, 1.1, 1.1));
            });
            javaFallbackModel = new Model(
                    List.of(spawn(fallbackStar, flatOrigin.add(0, 1.4, 0), fallbackStar.getUuid()),
                            fallbackStar.getMetadataPacket()),
                    new DestroyEntitiesPacket(fallbackStar.getEntityId()),
                    null);

            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setShadow(true);
                meta.setLineWidth(300);
            });
            labelSpawn = spawn(label, flatOrigin.add(0, PROMPT_HEIGHT, 0), label.getUuid());
        }

        private static Entity createJavaPortalEntity(float[] rotation, Vec scale) {
            var item = new Entity(EntityType.ITEM_DISPLAY);
            item.setNoGravity(true);
            item.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, ITEM_MODEL));
                meta.setLeftRotation(rotation);
                meta.setScale(scale);
            });
            return item;
        }

        void updateViewers(Set<Player> next, boolean opening) {
            for (var viewer : List.copyOf(viewers.keySet())) {
                if (!next.contains(viewer)) hide(viewer, true);
            }
            for (Player viewer : next) {
                Model target;
                if (BedrockInventoryBridge.isBedrock(viewer)) {
                    target = bedrockModel;
                } else if (javaPackReady.test(viewer)) {
                    ViewerState existing = viewers.get(viewer);
                    if (existing != null && (existing.model() == javaModelOpening || existing.model() == javaModelSteady)) {
                        target = existing.model();
                    } else {
                        target = opening ? javaModelOpening : javaModelSteady;
                    }
                } else {
                    target = javaFallbackModel;
                }

                Component prompt = promptText.apply(viewer);
                ViewerState old = viewers.get(viewer);
                if (old != null && old.model() == target && old.prompt().equals(prompt)) continue;

                if (old == null || old.model() != target) {
                    if (old != null && old.model() != null) viewer.sendPacket(old.model().destroy());
                    viewer.sendPackets(target.spawn());
                    if (target.expandMetadata() != null) {
                        var expand = target.expandMetadata();
                        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                            synchronized (DungeonClearPortal.this) {
                                ViewerState latest = viewers.get(viewer);
                                if (!closed && portals.get(runId) == this && latest != null && latest.model() == target
                                        && viewer.isOnline() && viewer.getInstance() == instance) {
                                    viewer.sendPacket(expand);
                                }
                            }
                        });
                    }
                }
                if (old == null || !old.prompt().equals(prompt)) {
                    if (old == null) viewer.sendPacket(labelSpawn);
                    ((TextDisplayMeta) label.getEntityMeta()).setText(prompt);
                    viewer.sendPacket(label.getMetadataPacket());
                }
                viewers.put(viewer, new ViewerState(target, prompt));
            }
        }

        void hide(Player viewer, boolean sendDestroy) {
            ViewerState old = viewers.remove(viewer);
            if (old == null || !sendDestroy || !viewer.isOnline() || viewer.isRemoved()) return;
            viewer.sendPacket(labelDestroy);
            if (old.model() != null) viewer.sendPacket(old.model().destroy());
        }

        void destroyAll() {
            for (Player viewer : List.copyOf(viewers.keySet())) {
                hide(viewer, true);
            }
            viewers.clear();
            initiallyInside.clear();
            returnCooldownUntil.clear();
            if (interaction != null) {
                interactionEntities.remove(interaction);
                if (!interaction.isRemoved()) {
                    try {
                        interaction.remove();
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("DungeonClearPortal#removeInteraction:" + runId, failure);
                    }
                }
            }
            interaction = null;
        }

        private static SpawnEntityPacket bedrockSpawn(Entity entity, Pos point, long payload) {
            int id = entity.getEntityId();
            return spawn(entity, point, new UUID(PORTAL_TAG, payload | Integer.toUnsignedLong(id)));
        }

        private static SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
            return new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(), point, 0f, 0, Vec.ZERO);
        }
    }
}
