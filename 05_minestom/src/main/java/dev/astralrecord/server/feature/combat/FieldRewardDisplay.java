package dev.astralrecord.server.feature.combat;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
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
    private static final Tag<ArrayDeque<Display>> DISPLAYS = Tag.Transient("astralrecord:field_reward_displays");

    private FieldRewardDisplay() {}

    public static boolean show(Player player, Instance scene, Pos death, Component text) {
        return show(player, scene, death, text, false, false);
    }

    public static boolean show(Player player, Instance scene, Pos death, Component text, boolean plaque, boolean rare) {
        var anchor = death.add(0, 1.9, 0);
        if (!canShow(player, scene, anchor)) return false;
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
        var display = new Display(layout == null ? List.of(body) : List.of(layout.createFrame(), body));
        Display oldest = null;
        synchronized (player) {
            var owned = player.getTag(DISPLAYS);
            if (owned == null) {
                owned = new ArrayDeque<>();
                player.setTag(DISPLAYS, owned);
            }
            owned.removeIf(Display::removed);
            if (owned.size() >= MAX_DISPLAYS) oldest = owned.removeFirst();
            owned.addLast(display);
        }
        if (oldest != null) oldest.remove();
        display.spawn(player, scene, anchor);
        return !display.removed();
    }

    public static void clear(Player player) {
        ArrayDeque<Display> displays;
        synchronized (player) {
            displays = player.getTag(DISPLAYS);
            if (displays == null) return;
            player.removeTag(DISPLAYS);
        }
        displays.forEach(Display::remove);
    }

    private static boolean canShow(Player player, Instance scene, Pos anchor) {
        return player.isOnline() && !player.isDead() && scene != null && player.getInstance() == scene
                && scene.isChunkLoaded(anchor) && player.getPosition().distanceSquared(anchor) <= 48 * 48;
    }

    private static final class Display {
        private final List<Entity> parts;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final CompletableFuture<Void> placementSettled = new CompletableFuture<>();

        private Display(List<Entity> parts) {
            this.parts = parts;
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
                    MinecraftServer.getSchedulerManager().buildTask(this::remove)
                            .delay(TaskSchedule.tick(DURATION_TICKS)).schedule();
                } catch (RuntimeException unavailable) {
                    remove();
                    MinecraftServer.getExceptionManager().handleException(unavailable);
                }
            });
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
