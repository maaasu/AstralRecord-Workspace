package dev.astralrecord.server.feature.combat;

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
    private static final int MAX_DISPLAYS = 4;
    private static final int DURATION_TICKS = 120;
    /** 討伐地点に視点を合わせているとみなす視野角（中心から ±45°）の余弦。 */
    private static final double LOOKING_COS_THRESHOLD = Math.cos(Math.toRadians(45.0));
    private static final Tag<ArrayDeque<Notice>> DISPLAYS = Tag.Transient("astralrecord:field_reward_displays");

    private FieldRewardDisplay() {}

    /** プレイヤーの視線が討伐地点の方向（中心から ±45° 以内）を向いているかを O(1) で判定する。 */
    public static boolean isLookingAt(Player player, Pos target) {
        if (player == null || target == null) return false;
        Pos pos = player.getPosition();
        Vec toTarget = target.add(0, 1.0, 0).sub(pos.add(0, player.getEyeHeight(), 0)).asVec();
        double lenSq = toTarget.lengthSquared();
        if (lenSq < 1e-6) return true;
        Vec look = pos.direction();
        return look.dot(toTarget) / Math.sqrt(lenSq) >= LOOKING_COS_THRESHOLD;
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text) {
        return show(player, scene, death, text, false, false);
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text, boolean plaque, boolean rare) {
        return open(player, scene, death, text, plaque, rare, false) != null;
    }

    /** 討伐時に表示枠を確保する。受領待ちの間はアイテム・経験値・ゴールドを表示しない。 */
    public static Notice defeated(Player player, Instance scene, Pos death, Component text) {
        return open(player, scene, death, text, false, false, true);
    }

    private static Notice open(Player player, Instance scene, Pos death, Component text,
                               boolean plaque, boolean rare, boolean awaitingReward) {
        var anchor = death.add(0, 1.9, 0);
        if (!canShow(player, scene, anchor)) return null;
        var notice = new Notice(player, scene, anchor, create(text, plaque, rare), awaitingReward);
        synchronized (player) {
            var owned = player.getTag(DISPLAYS);
            if (owned == null) {
                owned = new ArrayDeque<>();
                player.setTag(DISPLAYS, owned);
            }
            owned.removeIf(old -> !old.awaitingReward && old.display.removed());
            if (owned.size() >= MAX_DISPLAYS) owned.removeFirst().display.remove();
            owned.addLast(notice);
            notice.display.spawn(player, scene, anchor);
        }
        return notice;
    }

    public static final class Notice {
        private final Player player;
        private final Instance scene;
        private final Pos anchor;
        private Display display;
        private boolean awaitingReward;

        private Notice(Player player, Instance scene, Pos anchor, Display display, boolean awaitingReward) {
            this.player = player;
            this.scene = scene;
            this.anchor = anchor;
            this.display = display;
            this.awaitingReward = awaitingReward;
        }

        /** 視点を向けておらずレアドロップもないため、簡素な討伐テキストのまま確定させる。 */
        public void keepSimple() {
            synchronized (player) {
                awaitingReward = false;
            }
        }

        /** 同じ討伐の枠を1回だけ更新する。退出・死亡・表示上限で回収された枠は復活させない。 */
        public void received(Component text, boolean plaque, boolean rare) {
            synchronized (player) {
                var owned = player.getTag(DISPLAYS);
                if (!awaitingReward || owned == null || !owned.contains(this)) return;
                awaitingReward = false;
                if (!canShow(player, scene, anchor)) return;
                display.remove();
                display = create(text, plaque, rare);
                display.spawn(player, scene, anchor);
            }
        }
    }

    private static Display create(Component text, boolean plaque, boolean rare) {
        var layout = plaque ? CombatRewardPlaque.measure(List.of(text), rare) : null;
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
        return new Display(layout == null ? List.of(body) : List.of(layout.createFrame(), body));
    }

    public static void clear(Player player) {
        synchronized (player) {
            var displays = player.getTag(DISPLAYS);
            if (displays == null) return;
            player.removeTag(DISPLAYS);
            displays.forEach(notice -> notice.display.remove());
        }
    }

    private static boolean canShow(Player player, Instance scene, Pos anchor) {
        return player.isOnline() && !player.isDead() && scene != null && player.getInstance() == scene
                && scene.isChunkLoaded(anchor) && player.getPosition().distanceSquared(anchor) <= 48 * 48;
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

        private Display(List<Entity> parts) {
            this.parts = parts;
            poses = parts.stream().map(Pose::capture).toList();
            poses.forEach(pose -> pose.frame(.65, -.24, 96, 0));
        }

        private void spawn(Player player, Instance scene, Pos anchor) {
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
                if (closed.get()) return;
                if (failure != null || !canShow(player, scene, anchor)
                        || parts.stream().anyMatch(part -> scene.getEntityById(part.getEntityId()) != part)) {
                    remove();
                    return;
                }
                try {
                    // 初期姿勢がクライアントに届いた次の tick から、枠と本文を同じ原点で補間する。
                    scheduleFrame(1, 1.04, .02, 235, 6);
                    scheduleFrame(7, 1, 0, 255, 6);
                    MinecraftServer.getSchedulerManager().buildTask(this::remove)
                            .delay(TaskSchedule.tick(DURATION_TICKS)).schedule();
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
