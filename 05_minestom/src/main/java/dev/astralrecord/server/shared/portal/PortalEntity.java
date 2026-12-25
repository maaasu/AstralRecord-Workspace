package dev.astralrecord.server.shared.portal;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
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
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * Java版 {@code ItemDisplay}（開閉スケール補間アニメーション）＋統合版 Geyser マーカー／フォールバック＋
 * 頭上 {@code TextDisplay}＋{@code Interaction} 当たり判定＋初期内包除外付き踏み込み判定＋
 * クールダウン管理＋閲覧者パケット同期を一元管理する共通ポータル部品。
 */
public final class PortalEntity {
    private final Instance instance;
    private final Pos origin;
    private final Pos flatOrigin;
    private final int yawTenths;
    private final PortalVisualSpec spec;
    private final PortalStepConfig stepConfig;
    private final Predicate<Player> javaPackReady;
    private final Function<Player, Component> labelProvider;
    private final String logTag;

    private final Map<Player, ViewerState> viewers = new HashMap<>();
    /** {@code defaultExcluded == false} のときに「外へ出るまで除外中」のプレイヤーを保持する。 */
    private final Set<UUID> excludedPlayers = new HashSet<>();
    /** {@code defaultExcluded == true} のときに「一度退避範囲外を確認済み」のプレイヤーを保持する。 */
    private final Set<UUID> armedPlayers = new HashSet<>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();

    private final Entity label = new Entity(EntityType.TEXT_DISPLAY);
    private final SpawnEntityPacket labelSpawn;
    private final DestroyEntitiesPacket labelDestroy;
    private final int bedrockMarkerEntityId;
    private final Model javaModelOpening;
    private final Model javaModelSteady;
    private final Model javaFallbackOpening;
    private final Model javaFallbackSteady;
    private final Model bedrockModelOpening;
    private final Model bedrockModelSteady;

    private Entity interaction;
    private Consumer<Entity> onInteractionRemoved;
    private boolean closing;
    private boolean destroyed;
    private int lastBedrockScalePercent;

    private record Model(
            List<ServerPacket> spawn,
            DestroyEntitiesPacket destroy,
            ServerPacket openExpandMetadata,
            ServerPacket closeShrinkMetadata) {}

    private record ViewerState(Model model, Component label) {}

    public PortalEntity(
            Instance instance,
            Pos origin,
            PortalVisualSpec spec,
            PortalStepConfig stepConfig,
            Predicate<Player> javaPackReady,
            Function<Player, Component> labelProvider,
            String logTag) {
        this.instance = Objects.requireNonNull(instance, "instance");
        this.origin = Objects.requireNonNull(origin, "origin");
        this.flatOrigin = origin.withView(0f, 0f);
        this.yawTenths = Math.floorMod(Math.round((origin.yaw() % 360f) * 10f), 3600);
        this.spec = Objects.requireNonNull(spec, "spec");
        this.stepConfig = Objects.requireNonNull(stepConfig, "stepConfig");
        this.javaPackReady = Objects.requireNonNull(javaPackReady, "javaPackReady");
        this.labelProvider = Objects.requireNonNull(labelProvider, "labelProvider");
        this.logTag = Objects.requireNonNull(logTag, "logTag");
        this.lastBedrockScalePercent = spec.bedrockInitialScalePercent() > 0 ? spec.bedrockInitialScalePercent() : 100;

        // Bedrock 向けフェイクマーカー＋フォールバックアイテム。
        var marker = new Entity(EntityType.TEXT_DISPLAY);
        var fallbackItem = new ItemEntity(ItemStack.of(spec.bedrockFallbackMaterial()));
        marker.setNoGravity(true);
        fallbackItem.setNoGravity(true);
        this.bedrockMarkerEntityId = marker.getEntityId();
        long yawBits = spec.encodeBedrockYaw() ? ((long) yawTenths << 40) : 0L;
        Pos bedrockItemPos = flatOrigin.add(0, spec.bedrockFallbackYOffset(), 0);
        var bedrockDestroy = new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallbackItem.getEntityId()));

        bedrockModelSteady = new Model(
                List.of(
                        bedrockSpawn(marker, flatOrigin, spec.bedrockMarkerMsb(), yawBits),
                        marker.getMetadataPacket(),
                        bedrockSpawn(fallbackItem, bedrockItemPos, spec.bedrockMarkerMsb(), yawBits),
                        fallbackItem.getMetadataPacket()),
                bedrockDestroy,
                null,
                null);

        if (spec.bedrockInitialScalePercent() > 0) {
            long initialScaleBits = ((long) spec.bedrockInitialScalePercent()) << 32;
            bedrockModelOpening = new Model(
                    List.of(
                            bedrockSpawn(marker, flatOrigin, spec.bedrockMarkerMsb(), yawBits | initialScaleBits),
                            marker.getMetadataPacket(),
                            bedrockSpawn(fallbackItem, bedrockItemPos, spec.bedrockMarkerMsb(), yawBits),
                            fallbackItem.getMetadataPacket()),
                    bedrockDestroy,
                    null,
                    null);
        } else {
            bedrockModelOpening = bedrockModelSteady;
        }

        // Java版プライマリモデル（開閉補間アニメーション対応）。
        float[] rotation = spec.applyYawRotation() ? computeYawRotation(yawTenths) : null;
        ItemStack primaryStack = ItemStack.of(spec.javaBaseMaterial())
                .with(DataComponents.ITEM_MODEL, spec.javaItemModel());

        javaModelSteady = buildJavaFixedModel(
                primaryStack, spec.fullBrightness(), rotation, Vec.ONE, 0,
                spec.closeAnimationTicks(), spec.finalCloseScale());

        if (spec.openAnimationTicks() > 0) {
            javaModelOpening = buildJavaFixedModel(
                    primaryStack, spec.fullBrightness(), rotation,
                    spec.initialOpenScale(), spec.openAnimationTicks(),
                    spec.closeAnimationTicks(), spec.finalCloseScale());
        } else {
            javaModelOpening = javaModelSteady;
        }

        // Java版パック未適用フォールバックモデル。
        PortalVisualSpec.JavaFallback fb = spec.javaFallback();
        if (fb.mode() == PortalVisualSpec.JavaFallback.Mode.FLOATING_BILLBOARD) {
            javaFallbackSteady = buildJavaBillboardFallback(
                    fb.material(), fb.yOffset(), fb.steadyScale(),
                    spec.closeAnimationTicks(), spec.finalCloseScale());
            javaFallbackOpening = javaFallbackSteady;
        } else {
            ItemStack fbStack = ItemStack.of(fb.material());
            javaFallbackSteady = buildJavaFixedModel(
                    fbStack, fb.fullBrightness(), rotation, fb.steadyScale(), 0,
                    spec.closeAnimationTicks(), spec.finalCloseScale());
            if (fb.animateOpen() && spec.openAnimationTicks() > 0) {
                javaFallbackOpening = buildJavaFixedModel(
                        fbStack, fb.fullBrightness(), rotation,
                        spec.initialOpenScale(), spec.openAnimationTicks(),
                        spec.closeAnimationTicks(), spec.finalCloseScale());
            } else {
                javaFallbackOpening = javaFallbackSteady;
            }
        }

        // 頭上ラベル（TextDisplay）。
        label.setNoGravity(true);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setShadow(spec.labelShadow());
            if (spec.labelSeeThrough() != null) {
                meta.setSeeThrough(spec.labelSeeThrough());
            }
            if (spec.labelBackgroundColor() != null) {
                meta.setBackgroundColor(spec.labelBackgroundColor());
            }
            meta.setLineWidth(spec.labelLineWidth());
            if (spec.labelViewRange() != null) {
                meta.setViewRange(spec.labelViewRange());
            }
        });
        labelSpawn = spawn(label, flatOrigin.add(0, spec.labelYOffset(), 0), label.getUuid());
        labelDestroy = new DestroyEntitiesPacket(label.getEntityId());
    }

    private Model buildJavaFixedModel(
            ItemStack stack,
            boolean fullBrightness,
            float[] rotation,
            Vec initialScale,
            int openTicks,
            int closeTicks,
            Vec closeScale) {
        var item = new Entity(EntityType.ITEM_DISPLAY);
        item.setNoGravity(true);
        item.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setItemStack(stack);
            if (fullBrightness) {
                meta.setBrightness(15, 15);
            }
            if (rotation != null) {
                meta.setLeftRotation(rotation);
            }
            meta.setScale(initialScale);
        });
        List<ServerPacket> spawnPackets = List.of(
                spawn(item, flatOrigin, item.getUuid()),
                item.getMetadataPacket());
        ServerPacket openMeta = null;
        if (openTicks > 0) {
            item.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(openTicks);
                meta.setScale(Vec.ONE);
            });
            openMeta = item.getMetadataPacket();
        }
        ServerPacket closeMeta = null;
        if (closeTicks > 0 && closeScale != null) {
            item.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(closeTicks);
                meta.setScale(closeScale);
            });
            closeMeta = item.getMetadataPacket();
        }
        return new Model(spawnPackets, new DestroyEntitiesPacket(item.getEntityId()), openMeta, closeMeta);
    }

    private Model buildJavaBillboardFallback(
            net.minestom.server.item.Material material,
            double yOffset,
            Vec scale,
            int closeTicks,
            Vec closeScale) {
        var star = new Entity(EntityType.ITEM_DISPLAY);
        star.setNoGravity(true);
        star.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setItemStack(ItemStack.of(material));
            meta.setScale(scale);
        });
        List<ServerPacket> spawnPackets = List.of(
                spawn(star, flatOrigin.add(0, yOffset, 0), star.getUuid()),
                star.getMetadataPacket());
        ServerPacket closeMeta = null;
        if (closeTicks > 0 && closeScale != null) {
            star.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(closeTicks);
                meta.setScale(closeScale);
            });
            closeMeta = star.getMetadataPacket();
        }
        return new Model(spawnPackets, new DestroyEntitiesPacket(star.getEntityId()), null, closeMeta);
    }

    private static float[] computeYawRotation(int yawTenths) {
        double halfAngle = Math.toRadians(-yawTenths / 10.0) / 2.0;
        return new float[] {0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)};
    }

    public Instance instance() {
        return instance;
    }

    public Pos origin() {
        return origin;
    }

    public int yawTenths() {
        return yawTenths;
    }

    public synchronized boolean isDestroyed() {
        return destroyed;
    }

    public synchronized Entity interaction() {
        return interaction;
    }

    public synchronized boolean matchesInteraction(Entity target) {
        return target != null && interaction != null && interaction == target && !interaction.isRemoved();
    }

    public synchronized Set<Player> currentViewers() {
        return Set.copyOf(viewers.keySet());
    }

    public synchronized boolean hasViewers() {
        return !viewers.isEmpty();
    }

    /** チャンクがロード済みなら即座に Interaction を配置する。 */
    public synchronized void mountInteraction(Consumer<Entity> onAdded, Consumer<Entity> onRemoved) {
        if (destroyed || closing || interaction != null) return;
        if (spec.clearNonSolidFloorDecor()) {
            clearNonSolidFloorDecor(instance, origin);
        }
        var entity = createInteractionEntity();
        this.interaction = entity;
        this.onInteractionRemoved = onRemoved;
        if (onAdded != null) {
            onAdded.accept(entity);
        }
        var mounted = entity.setInstance(instance, flatOrigin);
        ServerExceptions.observe(logTag + "#mountInteraction", mounted);
        if (!spec.interactionAutoViewable()) {
            for (Player viewer : viewers.keySet()) {
                if (viewer.isOnline() && !viewer.isRemoved() && !entity.isViewer(viewer)) {
                    entity.addViewer(viewer);
                }
            }
        }
    }

    /** チャンク未ロード時は非同期ロード完了後の次 tick で Interaction を配置し、コールバックを実行する。 */
    public void mountInteractionAsyncIfNeeded(
            Consumer<Entity> onAdded,
            Consumer<Entity> onRemoved,
            Runnable afterAsyncMount) {
        if (instance.isChunkLoaded(origin)) {
            mountInteraction(onAdded, onRemoved);
            return;
        }
        var load = instance.loadChunk(origin);
        ServerExceptions.observe(logTag + "#loadChunk", load);
        load.whenComplete((chunk, failure) -> {
            if (failure == null) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    synchronized (this) {
                        if (destroyed || closing) return;
                        mountInteraction(onAdded, onRemoved);
                    }
                    if (afterAsyncMount != null) {
                        afterAsyncMount.run();
                    }
                });
            }
        });
    }

    private Entity createInteractionEntity() {
        var entity = new Entity(EntityType.INTERACTION);
        entity.setAutoViewable(spec.interactionAutoViewable());
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        double w = spec.interactionWidth();
        double h = spec.interactionHeight();
        entity.setBoundingBox(w, h, w);
        entity.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(spec.interactionWidth());
            meta.setHeight(spec.interactionHeight());
            meta.setResponse(true);
        });
        return entity;
    }

    private static void clearNonSolidFloorDecor(Instance instance, Pos origin) {
        if (!instance.isChunkLoaded(origin)) return;
        Block current = instance.getBlock(origin);
        if (!current.air() && !current.solid() && !current.compare(Block.CHEST)) {
            instance.setBlock(origin, Block.AIR);
        }
    }

    /** Interaction 当たり判定のみを切り離して削除する（閉鎖アニメーション開始時など）。 */
    public synchronized void detachInteraction() {
        if (interaction == null) return;
        Entity target = interaction;
        Consumer<Entity> remover = onInteractionRemoved;
        interaction = null;
        onInteractionRemoved = null;
        if (remover != null) {
            remover.accept(target);
        }
        if (!target.isRemoved()) {
            try {
                target.remove();
            } catch (RuntimeException failure) {
                ServerExceptions.report(logTag + "#removeInteraction", failure);
            }
        }
    }

    /** 指定プレイヤー集合に合わせてポータル表示・ラベル・非自動閲覧 Interaction の表示状態を同期する。 */
    public synchronized void syncViewers(Set<Player> nextViewers, boolean javaOpening, boolean bedrockOpening) {
        if (destroyed || closing) return;
        for (Player old : List.copyOf(viewers.keySet())) {
            if (!nextViewers.contains(old)) {
                hideViewer(old, true);
            }
        }
        for (Player viewer : nextViewers) {
            if (!spec.interactionAutoViewable()
                    && interaction != null
                    && !interaction.isRemoved()
                    && !interaction.isViewer(viewer)) {
                interaction.addViewer(viewer);
            }
            ViewerState existing = viewers.get(viewer);
            Model target = selectTargetModel(viewer, existing, javaOpening, bedrockOpening);
            Component nextLabel = labelProvider.apply(viewer);
            if (existing != null && existing.model() == target && existing.label().equals(nextLabel)) {
                continue;
            }
            if (existing == null || existing.model() != target) {
                if (existing != null && existing.model() != null) {
                    viewer.sendPacket(existing.model().destroy());
                }
                viewer.sendPackets(target.spawn());
                if (target.openExpandMetadata() != null) {
                    ServerPacket expand = target.openExpandMetadata();
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (PortalEntity.this) {
                            ViewerState latest = viewers.get(viewer);
                            if (!destroyed
                                    && !closing
                                    && latest != null
                                    && latest.model() == target
                                    && viewer.isOnline()
                                    && !viewer.isRemoved()
                                    && viewer.getInstance() == instance) {
                                viewer.sendPacket(expand);
                            }
                        }
                    });
                }
            }
            if (existing == null || !existing.label().equals(nextLabel)) {
                if (existing == null) {
                    viewer.sendPacket(labelSpawn);
                }
                ((TextDisplayMeta) label.getEntityMeta()).setText(nextLabel);
                viewer.sendPacket(label.getMetadataPacket());
            }
            viewers.put(viewer, new ViewerState(target, nextLabel));
        }
    }

    private Model selectTargetModel(
            Player viewer,
            ViewerState existing,
            boolean javaOpening,
            boolean bedrockOpening) {
        if (BedrockInventoryBridge.isBedrock(viewer)) {
            if (existing != null && (existing.model() == bedrockModelOpening || existing.model() == bedrockModelSteady)) {
                return existing.model();
            }
            return bedrockOpening ? bedrockModelOpening : bedrockModelSteady;
        }
        if (javaPackReady.test(viewer)) {
            if (existing != null && (existing.model() == javaModelOpening || existing.model() == javaModelSteady)) {
                return existing.model();
            }
            return javaOpening ? javaModelOpening : javaModelSteady;
        }
        if (existing != null && (existing.model() == javaFallbackOpening || existing.model() == javaFallbackSteady)) {
            return existing.model();
        }
        return javaOpening ? javaFallbackOpening : javaFallbackSteady;
    }

    /** 閉鎖縮小アニメーションを開始する（拠点ステラシード・ゲート向け）。 */
    public synchronized void startCloseAnimation(Component closingLabel) {
        if (destroyed || closing) return;
        closing = true;
        detachInteraction();
        if (closingLabel != null) {
            ((TextDisplayMeta) label.getEntityMeta()).setText(closingLabel);
        }
        ServerPacket labelMeta = closingLabel != null ? label.getMetadataPacket() : null;
        for (var entry : viewers.entrySet()) {
            Player viewer = entry.getKey();
            if (!viewer.isOnline() || viewer.isRemoved() || viewer.getInstance() != instance) continue;
            if (labelMeta != null) {
                viewer.sendPacket(labelMeta);
            }
            ServerPacket shrink = entry.getValue().model().closeShrinkMetadata();
            if (shrink != null) {
                viewer.sendPacket(shrink);
            }
        }
        if (spec.bedrockUpdateMarkerMsb() != 0L) {
            sendBedrockScaleUpdate(75);
        }
    }

    /** 統合版 Geyser Extension 向けのスケール更新マーカーパケットを送信する。 */
    public synchronized void sendBedrockScaleUpdate(int scalePercent) {
        if (destroyed || spec.bedrockUpdateMarkerMsb() == 0L) return;
        int clamped = Math.max(1, Math.min(200, scalePercent));
        if (clamped == lastBedrockScalePercent) return;
        lastBedrockScalePercent = clamped;
        long payload = ((long) clamped << 32) | Integer.toUnsignedLong(bedrockMarkerEntityId);
        UUID updateUuid = new UUID(spec.bedrockUpdateMarkerMsb(), payload);
        int transientId = Entity.generateId();
        var packet = new SpawnEntityPacket(
                transientId, updateUuid, EntityType.TEXT_DISPLAY, flatOrigin, 0f, 0, Vec.ZERO);
        for (Player viewer : viewers.keySet()) {
            if (BedrockInventoryBridge.isBedrock(viewer) && viewer.isOnline() && viewer.getInstance() == instance) {
                viewer.sendPacket(packet);
            }
        }
    }

    /** 指定閲覧者からポータル表示のみを取り除く（踏み込み状態は維持）。 */
    public synchronized void hideViewer(Player viewer, boolean sendDestroy) {
        if (viewer == null) return;
        if (!spec.interactionAutoViewable()
                && interaction != null
                && !interaction.isRemoved()
                && interaction.isViewer(viewer)) {
            interaction.removeViewer(viewer);
        }
        ViewerState old = viewers.remove(viewer);
        if (old == null || !sendDestroy || !viewer.isOnline() || viewer.isRemoved()) return;
        viewer.sendPacket(labelDestroy);
        if (old.model() != null) {
            viewer.sendPacket(old.model().destroy());
        }
    }

    /** 切断・ワールド離脱時に閲覧状態・初期内包除外・クールダウンをすべて破棄する。 */
    public synchronized void forgetPlayer(Player player, boolean sendDestroy) {
        if (player == null) return;
        hideViewer(player, sendDestroy);
        UUID id = player.getUuid();
        excludedPlayers.remove(id);
        armedPlayers.remove(id);
        cooldownUntil.remove(id);
    }

    /** ポータル出現時点で退避半径内にいるプレイヤーを初期内包除外に登録する。 */
    public synchronized void markInitiallyInsideIfWithinLeaveRadius(Player candidate) {
        if (candidate == null || candidate.getInstance() != instance) return;
        if (withinHorizontal(candidate.getPosition(), origin, stepConfig.leaveRadiusSquared())) {
            markExcluded(candidate.getUuid());
        }
    }

    /** 指定プレイヤーを「一度外へ出るまで踏み込み発火しない」状態にする。 */
    public synchronized void markExcluded(UUID playerId) {
        if (playerId == null) return;
        if (stepConfig.defaultExcluded()) {
            armedPlayers.remove(playerId);
        } else {
            excludedPlayers.add(playerId);
        }
    }

    /** 初期内包除外および猶予時間を考慮し、ポータルへの歩み込み発火条件を満たすか判定する。 */
    public synchronized boolean shouldStepIn(Player player, boolean graceElapsed) {
        if (destroyed
                || closing
                || player == null
                || !player.isOnline()
                || player.isDead()
                || player.getInstance() != instance
                || player.getGameMode() == GameMode.SPECTATOR
                || player.getOpenInventory() != null) {
            return false;
        }
        Pos pos = player.getPosition();
        double dy = pos.y() - origin.y();
        UUID playerId = player.getUuid();
        boolean outsideLeave = !withinHorizontal(pos, origin, stepConfig.leaveRadiusSquared())
                || dy < stepConfig.leaveMinDy()
                || dy > stepConfig.leaveMaxDy();

        if (stepConfig.defaultExcluded()) {
            if (outsideLeave) {
                armedPlayers.add(playerId);
                return false;
            }
            if (!armedPlayers.contains(playerId) || !graceElapsed) {
                return false;
            }
        } else {
            if (excludedPlayers.contains(playerId)) {
                if (outsideLeave) {
                    excludedPlayers.remove(playerId);
                }
                return false;
            }
            if (!graceElapsed) {
                return false;
            }
        }

        boolean steppedIn = dy >= stepConfig.stepMinDy()
                && dy <= stepConfig.stepMaxDy()
                && withinHorizontal(pos, origin, stepConfig.stepRadiusSquared());
        if (steppedIn && stepConfig.excludeOnStepTrigger()) {
            markExcluded(playerId);
        }
        return steppedIn;
    }

    /** スニークによるポータル作動範囲内にいるか判定する。 */
    public synchronized boolean isInSneakRange(Player player, boolean graceElapsed) {
        if (destroyed
                || closing
                || !graceElapsed
                || stepConfig.sneakRadiusSquared() <= 0.0
                || player == null
                || !player.isOnline()
                || player.isDead()
                || player.getInstance() != instance
                || player.getGameMode() == GameMode.SPECTATOR
                || player.getOpenInventory() != null) {
            return false;
        }
        Pos pos = player.getPosition();
        double dy = pos.y() - origin.y();
        return dy >= stepConfig.sneakMinDy()
                && dy <= stepConfig.sneakMaxDy()
                && withinHorizontal(pos, origin, stepConfig.sneakRadiusSquared());
    }

    /** プレイヤー単位の発火クールダウンを確保する。クールダウン中なら {@code false}。 */
    public synchronized boolean tryClaimCooldown(UUID playerId) {
        if (destroyed || playerId == null) return false;
        if (stepConfig.cooldownNanos() <= 0L) return true;
        long now = System.nanoTime();
        Long until = cooldownUntil.get(playerId);
        if (until != null && now < until) return false;
        cooldownUntil.put(playerId, now + stepConfig.cooldownNanos());
        return true;
    }

    /** 受理されなかった発火クールダウンを解除する。 */
    public synchronized void releaseCooldown(UUID playerId) {
        if (playerId != null) {
            cooldownUntil.remove(playerId);
        }
    }

    /** Interaction とすべてのフェイク表示・待機状態を破棄する。 */
    public synchronized void destroy() {
        if (destroyed) return;
        destroyed = true;
        closing = false;
        detachInteraction();
        for (Player viewer : List.copyOf(viewers.keySet())) {
            hideViewer(viewer, true);
        }
        viewers.clear();
        excludedPlayers.clear();
        armedPlayers.clear();
        cooldownUntil.clear();
    }

    public static boolean withinHorizontal(Pos a, Pos b, double radiusSquared) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz <= radiusSquared;
    }

    private static SpawnEntityPacket bedrockSpawn(Entity entity, Pos point, long markerMsb, long payload) {
        int id = entity.getEntityId();
        return spawn(entity, point, new UUID(markerMsb, payload | Integer.toUnsignedLong(id)));
    }

    private static SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
        return new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(), point, 0f, 0, Vec.ZERO);
    }
}
