package dev.astralrecord.server.feature.mob.scripting;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptCommandCodec;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptDisplayVisuals;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript の setEntityModel(animated: true) / setEntityPose を駆動する汎用関節モデル表示エンジン。
 *
 * - Java 版閲覧者には、歩行距離連動の肢体サイクル・攻撃ポーズ中間フレーム・被弾赤点滅を持つ
 *   ItemDisplay を足元基準で追従させ、元エンティティの描画と発光枠だけを閲覧者単位で隠す。
 * - 統合版閲覧者には元エンティティを一切隠さず、既存エンティティ表示とパーティクル演出を維持する。
 */
public final class AnimatedEntityModels {
    private static final int ENTITY_FLAGS = 0;
    private static final byte FLAG_INVISIBLE = 0x20;
    private static final byte FLAG_GLOWING = 0x40;
    private static final double GAIT_DEAD_ZONE = 0.001;
    private static final int GAIT_STOP_GRACE_TICKS = 3;
    private static final double GAIT_WALK_WEIGHT = 0.85;
    private static final double TELEPORT_DIST_SQ = 9.0;
    private static final PerfSection PERF_ANIMATE = Perf.section("mob.script.animated_model");

    /** Java 閲覧者に対して元エンティティの可視性・発光をマスク中の entityId 集合。 */
    private static final Map<Integer, Boolean> HIDDEN_FOR_JAVA = new ConcurrentHashMap<>();

    private AnimatedEntityModels() {}

    /**
     * HudPlayer の送信経路から呼ばれ、Java 版閲覧者にだけ元エンティティを不可視・非発光へ差し替える。
     * 統合版閲覧者には一切介入しない。
     */
    public static ServerPacket project(Player viewer, ServerPacket packet) {
        if (HIDDEN_FOR_JAVA.isEmpty()
                || !(packet instanceof EntityMetaDataPacket metadata)
                || !HIDDEN_FOR_JAVA.containsKey(metadata.entityId())
                || BedrockInventoryBridge.isBedrock(viewer)) {
            return packet;
        }
        Metadata.Entry<?> entry = metadata.entries().get(ENTITY_FLAGS);
        if (entry == null || !(entry.value() instanceof Byte flags)) {
            return packet;
        }
        byte masked = maskedFlags(flags);
        if (masked == flags) return packet;
        var entries = new HashMap<>(metadata.entries());
        entries.put(ENTITY_FLAGS, Metadata.Byte(masked));
        return new EntityMetaDataPacket(metadata.entityId(), entries);
    }

    static byte maskedFlags(byte flags) {
        return (byte) ((flags | FLAG_INVISIBLE) & ~FLAG_GLOWING);
    }

    public static void attachOrUpdate(
            LivingEntity target,
            JsonObject cmd,
            AtomicReference<Handle> slot,
            Collection<Entity> trackedVisuals) {
        if (target == null || cmd == null) return;
        boolean clear = ScriptCommandCodec.bool(cmd, "clear", false);
        if (clear) {
            Handle prev = slot.getAndSet(null);
            if (prev != null) prev.close();
            return;
        }
        Instance world = target.getInstance();
        if (world == null) return;

        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        if (itemModel.isBlank()) return;

        Vec scale = ScriptDisplayVisuals.parseScale(cmd.get("scale"), Vec.ONE);
        Vec offset = ScriptCommandCodec.jsonToVec(cmd.get("offset"), Vec.ZERO);
        double cycleBlocks = Math.clamp(ScriptCommandCodec.number(cmd, "cycleBlocks", 2.4), 0.4, 16.0);
        int gaitLevels = Math.clamp(ScriptCommandCodec.integer(cmd, "gaitLevels", 8), 1, 16);
        String walkForwardKey = ScriptCommandCodec.string(cmd, "walkForwardKey", "walk_a");
        String walkBackwardKey = ScriptCommandCodec.string(cmd, "walkBackwardKey", "walk_b");
        int hurtFlashTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "hurtFlashTicks", 4), 0, 40);
        boolean hideBaseForJava = ScriptCommandCodec.bool(cmd, "hideBaseForJava", true);
        String viewerMode = ScriptCommandCodec.string(cmd, "viewers", "java").toLowerCase(Locale.ROOT);
        Map<String, PoseSpec> poseSpecs = parsePoseSpecs(cmd.get("poses"));

        Handle existing = slot.get();
        if (existing != null && existing.matches(target, world, itemModel, material)) {
            existing.updateConfig(scale, offset, cycleBlocks, hurtFlashTicks, hideBaseForJava);
            return;
        }

        Handle next = new Handle(
                target, world, material, itemModel, scale, offset,
                cycleBlocks, gaitLevels, walkForwardKey, walkBackwardKey,
                hurtFlashTicks, hideBaseForJava, viewerMode, poseSpecs, trackedVisuals);
        Handle prev = slot.getAndSet(next);
        if (prev != null) prev.close();
        next.start();
    }

    private static Map<String, PoseSpec> parsePoseSpecs(JsonElement el) {
        Map<String, PoseSpec> map = new HashMap<>();
        if (el instanceof JsonObject obj) {
            for (var entry : obj.entrySet()) {
                String name = entry.getKey().strip().toLowerCase(Locale.ROOT);
                if (name.isBlank()) continue;
                int frames = 0;
                String curve = "hold";
                if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                    frames = Math.clamp(entry.getValue().getAsInt(), 0, 32);
                    curve = defaultCurveFor(name);
                } else if (entry.getValue() instanceof JsonObject specObj) {
                    frames = Math.clamp(ScriptCommandCodec.integer(specObj, "frames", 0), 0, 32);
                    curve = ScriptCommandCodec.string(specObj, "curve", defaultCurveFor(name)).toLowerCase(Locale.ROOT);
                }
                map.put(name, new PoseSpec(name, frames, curve));
            }
        }
        return map;
    }

    private static String defaultCurveFor(String poseName) {
        return switch (poseName) {
            case "raise" -> "raise";
            case "slam" -> "slam";
            case "roar" -> "roar";
            default -> "hold";
        };
    }

    private record PoseSpec(String name, int frames, String curve) {}

    /**
     * 歩行距離から左右交互の歩行フレーム（-levels..+levels）を滑らかに算出する。
     * 停止時にも急に直立へ飛ばず、振り幅を減衰させて待機姿勢へ戻す。
     */
    private static final class GaitOscillator {
        private final double cycleBlocks;
        private final int levels;
        private double phase;
        private double amplitude;
        private int frame;
        private int walkHold;

        GaitOscillator(double cycleBlocks, int levels) {
            this.cycleBlocks = cycleBlocks;
            this.levels = levels;
        }

        int frame() {
            return frame;
        }

        void advance(double travel, boolean teleport) {
            if (teleport) {
                phase = 0.0;
                amplitude = 0.0;
                frame = 0;
                walkHold = 0;
                return;
            }
            boolean moved = travel >= GAIT_DEAD_ZONE;
            if (moved) {
                walkHold = GAIT_STOP_GRACE_TICKS;
                phase = (phase + Math.TAU * Math.min(0.22, travel) / cycleBlocks) % Math.TAU;
            } else if (walkHold > 0) {
                walkHold--;
            }
            double target = walkHold > 0 ? GAIT_WALK_WEIGHT : 0.0;
            amplitude += (target - amplitude) * (target > amplitude ? 0.32 : 0.40);
            int wanted = (int) Math.round(Math.sin(phase) * amplitude * levels);
            if (!moved) {
                wanted = Math.clamp(wanted, Math.min(frame, 0), Math.max(frame, 0));
            }
            frame = Math.clamp(wanted, frame - 2, frame + 2);
            if (walkHold == 0 && amplitude < 0.035 && frame == 0) {
                phase = 0.0;
            }
        }
    }

    /** (pose, frame, hurt) の全 ItemStack をキャッシュし、毎 tick の余計なメタデータ生成を避ける。 */
    private static final class FramePalette {
        final List<ItemStack> gait;
        final Map<String, List<ItemStack>> poses;
        final int gaitLevels;

        FramePalette(String material, String itemModel, int gaitLevels,
                     String walkForwardKey, String walkBackwardKey,
                     Map<String, PoseSpec> poseSpecs, boolean hurt) {
            this.gaitLevels = gaitLevels;
            this.gait = new ArrayList<>(gaitLevels * 2 + 1);
            for (int i = -gaitLevels; i <= gaitLevels; i++) {
                String key = i == 0 ? null : i > 0 ? walkForwardKey : walkBackwardKey;
                gait.add(buildPoseItem(material, itemModel, key, Math.abs(i), hurt));
            }
            this.poses = new HashMap<>();
            for (PoseSpec spec : poseSpecs.values()) {
                List<ItemStack> list = new ArrayList<>(spec.frames() + 1);
                for (int f = 0; f <= spec.frames(); f++) {
                    list.add(buildPoseItem(material, itemModel, spec.name(), f, hurt));
                }
                poses.put(spec.name(), list);
            }
        }

        ItemStack gaitItem(int signedFrame) {
            int idx = Math.clamp(signedFrame + gaitLevels, 0, gait.size() - 1);
            return gait.get(idx);
        }

        ItemStack poseItem(String poseName, int frame) {
            List<ItemStack> list = poses.get(poseName);
            if (list == null || list.isEmpty()) return gaitItem(0);
            return list.get(Math.clamp(frame, 0, list.size() - 1));
        }

        private static ItemStack buildPoseItem(
                String material, String itemModel, String pose, int frame, boolean hurt) {
            List<Float> floats = frame > 0 ? List.of((float) frame) : List.of();
            List<Boolean> flags = hurt ? List.of(true) : List.of();
            List<String> strings = pose != null && !pose.isBlank() ? List.of(pose) : List.of();
            CustomModelData data = new CustomModelData(floats, flags, strings, List.of());
            return ScriptDisplayVisuals.buildItemStack(material, itemModel, data);
        }
    }

    /** ScriptEntityController が所有する 1 体分のアニメーション表示ハンドル。 */
    public static final class Handle {
        private final LivingEntity target;
        private final Instance world;
        private final String material;
        private final String itemModel;
        private final String viewerMode;
        private final Map<String, PoseSpec> poseSpecs;
        private final Collection<Entity> trackedVisuals;
        private final FramePalette normalPalette;
        private final FramePalette hurtPalette;
        private volatile Vec scale;
        private volatile Vec offset;
        private volatile GaitOscillator gait;
        private volatile int hurtFlashTicks;
        private volatile boolean hideBaseForJava;
        private volatile String activePose;
        private volatile long poseStartTick;
        private volatile long poseUntilTick;
        private volatile long hurtUntilTick;
        private volatile boolean closed;
        private volatile boolean maskingApplied;
        private Entity display;
        private Task tickTask;
        private Pos lastPos;
        private ItemStack lastItem;
        private boolean lastGlowing;

        Handle(LivingEntity target, Instance world, String material, String itemModel,
               Vec scale, Vec offset, double cycleBlocks, int gaitLevels,
               String walkForwardKey, String walkBackwardKey,
               int hurtFlashTicks, boolean hideBaseForJava, String viewerMode,
               Map<String, PoseSpec> poseSpecs, Collection<Entity> trackedVisuals) {
            this.target = target;
            this.world = world;
            this.material = material;
            this.itemModel = itemModel;
            this.scale = scale;
            this.offset = offset;
            this.gait = new GaitOscillator(cycleBlocks, gaitLevels);
            this.hurtFlashTicks = hurtFlashTicks;
            this.hideBaseForJava = hideBaseForJava;
            this.viewerMode = viewerMode;
            this.poseSpecs = poseSpecs;
            this.trackedVisuals = trackedVisuals;
            this.normalPalette = new FramePalette(
                    material, itemModel, gaitLevels, walkForwardKey, walkBackwardKey, poseSpecs, false);
            this.hurtPalette = new FramePalette(
                    material, itemModel, gaitLevels, walkForwardKey, walkBackwardKey, poseSpecs, true);
        }

        boolean matches(LivingEntity otherTarget, Instance otherWorld, String model, String mat) {
            return !closed && target == otherTarget && world == otherWorld
                    && itemModel.equalsIgnoreCase(model) && material.equalsIgnoreCase(mat);
        }

        void updateConfig(Vec nextScale, Vec nextOffset, double cycleBlocks,
                          int nextHurtFlashTicks, boolean nextHideBase) {
            this.scale = nextScale;
            this.offset = nextOffset;
            this.hurtFlashTicks = nextHurtFlashTicks;
            if (this.hideBaseForJava != nextHideBase) {
                this.hideBaseForJava = nextHideBase;
                if (nextHideBase) applyMask();
                else clearMask();
            }
            if (display != null && !display.isRemoved()) {
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setScale(nextScale);
                    meta.setTranslation(nextOffset);
                });
            }
        }

        /** 攻撃スクリプトから指定期間のポーズ（raise / slam / roar 等）を要求する。 */
        public void setPose(String pose, long durationTicks, long currentTick) {
            if (closed) return;
            if (pose == null || pose.isBlank() || durationTicks <= 0L) {
                activePose = null;
                poseUntilTick = 0L;
                return;
            }
            String key = pose.strip().toLowerCase(Locale.ROOT);
            if ("none".equals(key) || "idle".equals(key)) {
                activePose = null;
                poseUntilTick = 0L;
                return;
            }
            if (!poseSpecs.containsKey(key)) return;
            activePose = key;
            poseStartTick = currentTick;
            poseUntilTick = currentTick + durationTicks;
        }

        /** 被弾時に赤点滅フレームを数 tick 重ねる。 */
        public void triggerHurt(long currentTick) {
            if (closed || hurtFlashTicks <= 0) return;
            hurtUntilTick = currentTick + hurtFlashTicks;
        }

        void start() {
            Pos startPos = feetPos(target.getPosition());
            lastPos = startPos;
            lastItem = normalPalette.gaitItem(0);
            lastGlowing = target.isGlowing();

            Entity entity = new Entity(EntityType.ITEM_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(lastItem);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setScale(scale);
                meta.setTranslation(offset);
                meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
                meta.setViewRange(2.0f);
                meta.setShadowRadius(0f);
                meta.setShadowStrength(0f);
                meta.setHasGlowingEffect(lastGlowing);
                meta.setPosRotInterpolationDuration(1);
                meta.setTransformationInterpolationDuration(1);
            });
            if ("java".equals(viewerMode)) {
                entity.updateViewableRule(viewer -> !BedrockInventoryBridge.isBedrock(viewer));
            } else if ("bedrock".equals(viewerMode)) {
                entity.updateViewableRule(BedrockInventoryBridge::isBedrock);
            }
            this.display = entity;
            if (trackedVisuals != null) trackedVisuals.add(entity);

            entity.setInstance(world, startPos).whenComplete((ignored, err) -> {
                if (err != null) {
                    ServerExceptions.report("AnimatedEntityModels#start(" + itemModel + ")", err);
                }
                world.scheduler().scheduleNextTick(() -> {
                    if (closed || err != null || entity.isRemoved() || target.isRemoved()
                            || target.getInstance() != world) {
                        close();
                        return;
                    }
                    if (hideBaseForJava) applyMask();
                    tickTask = world.scheduler().scheduleTask(PERF_ANIMATE.wrapSupplier(() -> {
                        if (closed || entity.isRemoved() || target.isRemoved()
                                || target.getInstance() != world) {
                            close();
                            return TaskSchedule.stop();
                        }
                        try {
                            step(entity);
                        } catch (RuntimeException ex) {
                            ServerExceptions.report("AnimatedEntityModels#step(" + itemModel + ")", ex);
                        }
                        return TaskSchedule.tick(1);
                    }), TaskSchedule.tick(1));
                });
            });
        }

        private void step(Entity entity) {
            Pos now = feetPos(target.getPosition());
            Pos prev = lastPos;
            lastPos = now;
            boolean teleport = prev == null || prev.distanceSquared(now) > TELEPORT_DIST_SQ;
            double travel = teleport ? 0.0 : Math.hypot(now.x() - prev.x(), now.z() - prev.z());
            gait.advance(travel, teleport);

            long tick = target.getAliveTicks();
            FramePalette palette = tick < hurtUntilTick ? hurtPalette : normalPalette;
            ItemStack nextItem = selectItem(palette, tick);
            boolean glowing = target.isGlowing();

            boolean itemChanged = nextItem != lastItem;
            boolean glowChanged = glowing != lastGlowing;
            if (itemChanged || glowChanged) {
                ItemStack toApply = nextItem;
                boolean toGlow = glowing;
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    if (itemChanged) meta.setItemStack(toApply);
                    if (glowChanged) meta.setHasGlowingEffect(toGlow);
                });
                lastItem = nextItem;
                lastGlowing = glowing;
            }
            if (prev == null || !prev.equals(now)) {
                int interp = teleport ? 0 : 1;
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> meta.setPosRotInterpolationDuration(interp));
                entity.teleport(now);
            }
        }

        private ItemStack selectItem(FramePalette palette, long tick) {
            String pose = activePose;
            if (pose == null) {
                return palette.gaitItem(gait.frame());
            }
            long until = poseUntilTick;
            // 同 tick の着弾処理より先に描画が走っても、raise の終わりで一瞬待機姿勢に戻さない。
            if (tick == until && "raise".equals(pose) && poseSpecs.containsKey("slam")) {
                return palette.poseItem("slam", 0);
            }
            if (tick >= until) {
                activePose = null;
                return palette.gaitItem(gait.frame());
            }
            PoseSpec spec = poseSpecs.get(pose);
            if (spec == null) {
                activePose = null;
                return palette.gaitItem(gait.frame());
            }
            long age = Math.max(0L, tick - poseStartTick);
            long remaining = Math.max(1L, until - tick);
            int frame = samplePoseFrame(spec, age, remaining);
            return palette.poseItem(pose, frame);
        }

        private static int samplePoseFrame(PoseSpec spec, long age, long remaining) {
            int max = spec.frames();
            if (max <= 0) return 0;
            return switch (spec.curve()) {
                case "raise" -> {
                    // 最後の 3 tick で振り下ろし中間フレーム (7..9) を再生して着弾へ繋げる。
                    if (max >= 9 && remaining <= 3) yield 10 - (int) remaining;
                    int rise = (int) Math.min(Math.min(6, max), age) + 1;
                    yield rise <= Math.min(6, max) ? rise : 0;
                }
                case "slam" -> {
                    // 着弾姿勢 (0) を保持したあと、最後の 7 tick で待機姿勢へ戻す。
                    if (remaining > 7) yield 0;
                    yield (int) Math.clamp(((8 - remaining) * max) / 7, 1, max);
                }
                case "roar" -> {
                    // 冒頭・末尾で滑らかに腕を開閉し、中央で最大姿勢 (0) を維持する。
                    long edge = Math.min(max, Math.min(age, remaining - 1));
                    yield edge < max ? (int) edge + 1 : 0;
                }
                default -> 0;
            };
        }

        private void applyMask() {
            if (maskingApplied || closed) return;
            maskingApplied = true;
            HIDDEN_FOR_JAVA.put(target.getEntityId(), Boolean.TRUE);
            pushFlagUpdate(true);
        }

        private void clearMask() {
            if (!maskingApplied) return;
            maskingApplied = false;
            HIDDEN_FOR_JAVA.remove(target.getEntityId());
            pushFlagUpdate(false);
        }

        private void pushFlagUpdate(boolean hide) {
            if (target.isRemoved()) return;
            Metadata.Entry<?> entry = target.getMetadataPacket().entries().get(ENTITY_FLAGS);
            byte raw = entry != null && entry.value() instanceof Byte b ? b : 0;
            byte next = hide ? maskedFlags(raw) : raw;
            EntityMetaDataPacket packet = new EntityMetaDataPacket(
                    target.getEntityId(), Map.of(ENTITY_FLAGS, Metadata.Byte(next)));
            for (Player viewer : target.getViewers()) {
                if (viewer.isOnline() && !BedrockInventoryBridge.isBedrock(viewer)) {
                    viewer.sendPacket(packet);
                }
            }
        }

        public void close() {
            if (closed) return;
            closed = true;
            clearMask();
            Task task = tickTask;
            tickTask = null;
            if (task != null && task.isAlive()) task.cancel();
            Entity entity = display;
            display = null;
            if (entity != null) {
                if (!entity.isRemoved()) entity.remove();
                if (trackedVisuals != null) trackedVisuals.remove(entity);
            }
        }

        private static Pos feetPos(Pos pos) {
            return new Pos(pos.x(), pos.y(), pos.z(), pos.yaw(), 0.0f);
        }
    }
}
