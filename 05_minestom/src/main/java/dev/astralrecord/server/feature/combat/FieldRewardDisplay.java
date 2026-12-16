package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.ServerExceptions;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** 報酬を受けたプレイヤーのみに見せる短命な表示。データ保存は行わない。 */
public final class FieldRewardDisplay {
    private static final int MAX_DISPLAYS = 2;
    private static final int NORMAL_DURATION_TICKS = 70;
    private static final int RARE_DURATION_TICKS = 120;
    /** 討伐地点に視点を合わせているとみなす視野角（中心から ±30°）の余弦。 */
    private static final double LOOKING_COS_THRESHOLD = Math.cos(Math.toRadians(30.0));
    private static final double FOCUS_RANGE_SQUARED = 24.0 * 24.0;
    private static final double MAX_RANGE_SQUARED = 48.0 * 48.0;
    private static final Tag<ArrayDeque<Display>> DISPLAYS = Tag.Transient("astralrecord:field_reward_displays");

    private FieldRewardDisplay() {}

    /** プレイヤーの視線が討伐地点の方向（中心から ±30° かつ 24m 以内）を向いているかを O(1) で判定する。 */
    public static boolean isInFocus(Player player, Pos target) {
        if (player == null || target == null) return false;
        Pos pos = player.getPosition();
        Vec toTarget = target.add(0, 1.0, 0).sub(pos.add(0, player.getEyeHeight(), 0)).asVec();
        double lenSq = toTarget.lengthSquared();
        if (lenSq > FOCUS_RANGE_SQUARED) return false;
        if (lenSq < 1e-6) return true;
        Vec look = pos.direction();
        return look.dot(toTarget) / Math.sqrt(lenSq) >= LOOKING_COS_THRESHOLD;
    }

    /** プレイヤー設定と討伐状況から、討伐ログを表示すべきかを判定する。 */
    public static boolean shouldShow(String mode, boolean inFocus, boolean hasDrop, boolean hasRare) {
        if ("OFF".equals(mode)) return false;
        if ("RARE".equals(mode)) return hasRare;
        if ("ALL".equals(mode)) return hasRare || inFocus;
        return hasRare || (hasDrop && inFocus);
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text) {
        return show(player, scene, death, text, false, CombatRewardPlaque.Tier.COMMON, false);
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text, boolean plaque, boolean rare) {
        return show(player, scene, death, text, plaque, CombatRewardPlaque.Tier.COMMON, rare);
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text, boolean plaque,
                               CombatRewardPlaque.Tier tier, boolean rare) {
        var resolvedTier = tier == null ? CombatRewardPlaque.Tier.COMMON : tier;
        var anchor = death.add(0, 1.9, 0);
        if (!canShow(player, scene, anchor)) return false;
        var display = create(text, plaque, resolvedTier, rare);
        int durationTicks = rare || resolvedTier != CombatRewardPlaque.Tier.COMMON
                ? RARE_DURATION_TICKS : NORMAL_DURATION_TICKS;
        synchronized (player) {
            if (!canShow(player, scene, anchor)) return false;
            var owned = player.getTag(DISPLAYS);
            if (owned == null) {
                owned = new ArrayDeque<>();
                player.setTag(DISPLAYS, owned);
            }
            owned.removeIf(Display::removed);
            if (owned.size() >= MAX_DISPLAYS) owned.removeFirst().remove();
            owned.addLast(display);
            display.spawn(player, scene, anchor, durationTicks, resolvedTier == CombatRewardPlaque.Tier.COMMON);
        }
        return true;
    }

    private static Display create(Component text, boolean plaque, CombatRewardPlaque.Tier tier, boolean rare) {
        var layout = plaque ? CombatRewardPlaque.measure(List.of(text), tier, rare) : null;
        var body = new Entity(EntityType.TEXT_DISPLAY);
        body.setNoGravity(true);
        body.setHasPhysics(false);
        if (layout == null) {
            body.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(text);
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setSeeThrough(false);
                meta.setShadow(true);
                meta.setBrightness(15, 15);
            });
        } else {
            body.editEntityMeta(TextDisplayMeta.class, meta -> layout.applyBody(meta, text));
        }
        return new Display(layout == null ? List.of(body) : List.of(layout.createFrame(), body),
                tier == CombatRewardPlaque.Tier.COMMON);
    }

    public static void clear(Player player) {
        synchronized (player) {
            var displays = player.getTag(DISPLAYS);
            if (displays == null) return;
            player.removeTag(DISPLAYS);
            displays.forEach(Display::remove);
        }
    }

    private static boolean canShow(Player player, Instance scene, Pos anchor) {
        return player.isOnline() && !player.isDead() && scene != null && player.getInstance() == scene
                && scene.isChunkLoaded(anchor) && player.getPosition().distanceSquared(anchor) <= MAX_RANGE_SQUARED;
    }

    private static final class Display {
        private final List<Entity> parts;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final CompletableFuture<Void> placementSettled = new CompletableFuture<>();

        private record Pose(Entity part, Vec scale, Vec offset) {
            static Pose capture(Entity part) {
                var meta = (TextDisplayMeta) part.getEntityMeta();
                return new Pose(part, meta.getScale(), meta.getTranslation().asVec());
            }

            void frame(double factor, double rise, int opacity, int ticks) {
                part.editEntityMeta(TextDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(ticks);
                    meta.setScale(scale.mul(factor));
                    meta.setTranslation(offset.mul(factor).add(0, rise, 0));
                    meta.setTextOpacity((byte) opacity);
                });
            }
        }

        private final List<Pose> poses;

        private Display(List<Entity> parts, boolean subtle) {
            this.parts = parts;
            poses = parts.stream().map(Pose::capture).toList();
            poses.forEach(pose -> pose.frame(subtle ? .94 : .65, subtle ? -.08 : -.24, subtle ? 128 : 96, 0));
        }

        private void spawn(Player player, Instance scene, Pos anchor, int durationTicks, boolean subtle) {
            CompletableFuture<Void> placement = CompletableFuture.completedFuture(null);
            for (var part : parts) {
                placement = placement.thenCompose(ignored -> {
                    if (closed.get() || !canShow(player, scene, anchor))
                        return CompletableFuture.completedFuture(null);
                    part.setAutoViewEntities(false);
                    part.updateViewableRule(viewer -> viewer == player && !closed.get()
                            && player.getInstance() == scene);
                    var future = part.setInstance(scene, anchor);
                    return future == null ? CompletableFuture.completedFuture(null) : future;
                });
            }
            placement.whenComplete((ignored, failure) -> {
                placementSettled.complete(null);
                if (failure != null) ServerExceptions.report("FieldRewardDisplay#spawn", failure);
                if (closed.get()) return;
                if (failure != null || !canShow(player, scene, anchor)
                        || parts.stream().anyMatch(part -> scene.getEntityById(part.getEntityId()) != part)) {
                    remove();
                    return;
                }
                try {
                    // 初期姿勢がクライアントに届いた次の tick から、枠と本文を同じ原点で補間する。
                    if (subtle) {
                        scheduleFrame(1, 1, 0, 245, 5);
                    } else {
                        scheduleFrame(1, 1.04, .02, 235, 6);
                        scheduleFrame(7, 1, 0, 255, 6);
                    }
                    MinecraftServer.getSchedulerManager().buildTask(this::remove)
                            .delay(TaskSchedule.tick(durationTicks)).schedule();
                } catch (RuntimeException unavailable) {
                    remove();
                    MinecraftServer.getExceptionManager().handleException(unavailable);
                }
            });
        }

        private void scheduleFrame(int delay, double scale, double rise, int opacity, int duration) {
            MinecraftServer.getSchedulerManager().buildTask(() -> {
                if (!closed.get()) poses.forEach(pose -> pose.frame(scale, rise, opacity, duration));
            }).delay(TaskSchedule.tick(delay)).schedule();
        }

        private boolean removed() {
            return closed.get() || parts.stream().allMatch(Entity::isRemoved);
        }

        private void remove() {
            // setInstance の完了を待ち、読み込み中に回収された実体が後から登録されるのを防ぐ。
            if (closed.compareAndSet(false, true))
                placementSettled.thenRun(() -> parts.forEach(Entity::remove));
        }
    }
}
