package dev.astralrecord.server.feature.combat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.item.ItemEntityMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.play.CollectItemPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * モブ討伐時のドロップアイテム落下・吸い込み演出を受取人へのパケットのみで再生する。
 * サーバー側の Instance にはエンティティを登録せず、落下物理と吸い込み補間はクライアントへ委ねる。
 */
public final class ItemDropAnimation {
    public static final int MAX_ITEMS_PER_DEFEAT = 3;
    private static final int MAX_ACTIVE_DROPS = 12;
    private static final int SPAWN_STAGGER_TICKS = 2;
    private static final int COLLECT_DELAY_TICKS = 18;
    private static final double SPAWN_HEIGHT = 0.85;
    private static final double INITIAL_UPWARD_VELOCITY = 0.24;
    private static final double MIN_HORIZONTAL_VELOCITY = 0.08;
    private static final double MAX_HORIZONTAL_VELOCITY = 0.14;
    private static final double ANGLE_STEP_RADIANS = 0.73;
    /** バニラクライアントが CollectItemPacket で自動再生する拾得音の可聴範囲（16m）の二乗。 */
    private static final double NATIVE_PICKUP_SOUND_RANGE_SQUARED = 16.0 * 16.0;
    private static final double MAX_RANGE_SQUARED = 48.0 * 48.0;
    private static final double COLLECT_PARTICLE_HEIGHT = 1.05;
    private static final float FALLBACK_PICKUP_SOUND_VOLUME = 0.2f;
    private static final float FALLBACK_PICKUP_SOUND_PITCH = 1.35f;
    private static final int ITEM_OBJECT_DATA = 1;
    private static final Tag<ArrayDeque<ActiveDrop>> ACTIVE = Tag.Transient("astralrecord:item_drop_animations");

    private ItemDropAnimation() {}

    /**
     * 討伐地点からアイテムが飛び出して地面に落ち、その後プレイヤーへ吸い込まれる演出を開始する。
     */
    public static void play(Player player, Instance scene, Pos death, List<ItemStack> items) {
        if (player == null || scene == null || death == null || items == null || items.isEmpty()) return;
        var origin = death.add(0, SPAWN_HEIGHT, 0);
        if (!canShow(player, scene, origin)) return;

        var random = ThreadLocalRandom.current();
        int shown = 0;
        for (ItemStack stack : items) {
            if (stack == null || stack.isAir()) continue;
            startDrop(player, scene, origin, stack, shown, random);
            shown++;
            if (shown >= MAX_ITEMS_PER_DEFEAT) break;
        }
    }

    /** プレイヤーに紐づく進行中のドロップ演出をすべて停止し、残存エンティティを消去する。 */
    public static void clear(Player player) {
        if (player == null) return;
        ArrayDeque<ActiveDrop> owned;
        synchronized (player) {
            owned = player.getTag(ACTIVE);
            if (owned == null) return;
            player.removeTag(ACTIVE);
        }
        cancelAll(owned);
    }

    private static void startDrop(Player player, Instance scene, Pos origin, ItemStack stack, int index,
                                  ThreadLocalRandom random) {
        var display = new Entity(EntityType.ITEM);
        display.editEntityMeta(ItemEntityMeta.class, meta -> meta.setItem(stack));
        double angle = random.nextDouble(0.0, Math.PI * 2.0) + index * ANGLE_STEP_RADIANS;
        double speed = random.nextDouble(MIN_HORIZONTAL_VELOCITY, MAX_HORIZONTAL_VELOCITY);
        var velocity = new Vec(Math.cos(angle) * speed, INITIAL_UPWARD_VELOCITY, Math.sin(angle) * speed);
        int pickupCount = Math.max(1, stack.amount());
        long soundSeed = random.nextLong();
        var drop = new ActiveDrop(player, scene, origin, display, velocity, pickupCount, soundSeed);

        List<ActiveDrop> evicted = null;
        synchronized (player) {
            if (!canShow(player, scene, origin)) return;
            var owned = player.getTag(ACTIVE);
            if (owned == null) {
                owned = new ArrayDeque<>();
                player.setTag(ACTIVE, owned);
            }
            owned.removeIf(ActiveDrop::isClosed);
            while (owned.size() >= MAX_ACTIVE_DROPS) {
                if (evicted == null) evicted = new ArrayList<>();
                evicted.add(owned.removeFirst());
            }
            owned.addLast(drop);
        }
        if (evicted != null) cancelAll(evicted);
        drop.start(index * SPAWN_STAGGER_TICKS);
    }

    private static void cancelAll(Iterable<ActiveDrop> drops) {
        for (var drop : drops) {
            try {
                drop.cancel();
            } catch (RuntimeException failure) {
                MinecraftServer.getExceptionManager().handleException(failure);
            }
        }
    }

    private static boolean canShow(Player player, Instance scene, Pos origin) {
        return player.isOnline() && !player.isDead() && scene != null && player.getInstance() == scene
                && player.getPosition().distanceSquared(origin) <= MAX_RANGE_SQUARED;
    }

    private static boolean inSameScene(Player player, Instance scene) {
        return player.isOnline() && !player.isDead() && scene != null && player.getInstance() == scene;
    }

    private static final class ActiveDrop {
        private final Player player;
        private final Instance scene;
        private final Pos origin;
        private final Entity display;
        private final Vec velocity;
        private final int pickupCount;
        private final long soundSeed;
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile boolean spawned;
        private volatile Task spawnTask;
        private volatile Task collectTask;

        private ActiveDrop(Player player, Instance scene, Pos origin, Entity display, Vec velocity,
                           int pickupCount, long soundSeed) {
            this.player = player;
            this.scene = scene;
            this.origin = origin;
            this.display = display;
            this.velocity = velocity;
            this.pickupCount = pickupCount;
            this.soundSeed = soundSeed;
        }

        private void start(int delayTicks) {
            if (delayTicks <= 0) {
                spawn();
                return;
            }
            boolean failed = false;
            synchronized (this) {
                if (closed.get()) return;
                try {
                    spawnTask = MinecraftServer.getSchedulerManager().buildTask(this::spawn)
                            .delay(TaskSchedule.tick(delayTicks)).schedule();
                } catch (RuntimeException unavailable) {
                    closed.set(true);
                    failed = true;
                    MinecraftServer.getExceptionManager().handleException(unavailable);
                }
            }
            if (failed) detach();
        }

        private void spawn() {
            boolean shouldDetach = false;
            synchronized (this) {
                if (closed.get()) return;
                if (!canShow(player, scene, origin)) {
                    closed.set(true);
                    cancelTask(spawnTask);
                    cancelTask(collectTask);
                    shouldDetach = true;
                } else {
                    try {
                        player.sendPackets(
                                new SpawnEntityPacket(display.getEntityId(), display.getUuid(),
                                        EntityType.ITEM, origin, 0f, ITEM_OBJECT_DATA, velocity),
                                new EntityVelocityPacket(display.getEntityId(), velocity),
                                display.getMetadataPacket());
                        spawned = true;
                        collectTask = MinecraftServer.getSchedulerManager().buildTask(this::collect)
                                .delay(TaskSchedule.tick(COLLECT_DELAY_TICKS)).schedule();
                    } catch (RuntimeException failure) {
                        closed.set(true);
                        cancelTask(spawnTask);
                        cancelTask(collectTask);
                        if (spawned) safeDestroyIfInScene();
                        shouldDetach = true;
                        MinecraftServer.getExceptionManager().handleException(failure);
                    }
                }
            }
            if (shouldDetach) detach();
        }

        private void collect() {
            boolean ran = false;
            try {
                synchronized (this) {
                    if (closed.compareAndSet(false, true)) {
                        ran = true;
                        if (spawned && inSameScene(player, scene)) {
                            Pos playerPos = player.getPosition();
                            double distSq = playerPos.distanceSquared(origin);
                            if (distSq <= MAX_RANGE_SQUARED) {
                                player.sendPackets(
                                        new CollectItemPacket(display.getEntityId(), player.getEntityId(), pickupCount),
                                        new DestroyEntitiesPacket(display.getEntityId()),
                                        new ParticlePacket(Particle.END_ROD,
                                                playerPos.add(0, COLLECT_PARTICLE_HEIGHT, 0),
                                                new Vec(0.16, 0.22, 0.16), 0.01f, 8));
                                // 16m 以内は CollectItemPacket 受信時にクライアント側でバニラ拾得音が再生されるため、
                                // 遠距離討伐時のみプレイヤー位置へ拾得音を補完送信する。
                                if (distSq > NATIVE_PICKUP_SOUND_RANGE_SQUARED) {
                                    player.sendPacket(new SoundEffectPacket(SoundEvent.ENTITY_ITEM_PICKUP,
                                            Sound.Source.PLAYER, playerPos,
                                            FALLBACK_PICKUP_SOUND_VOLUME, FALLBACK_PICKUP_SOUND_PITCH, soundSeed));
                                }
                            } else {
                                player.sendPacket(new DestroyEntitiesPacket(display.getEntityId()));
                            }
                        }
                    }
                }
            } finally {
                if (ran) detach();
            }
        }

        private void cancel() {
            boolean ran = false;
            try {
                synchronized (this) {
                    if (closed.compareAndSet(false, true)) {
                        ran = true;
                        cancelTask(spawnTask);
                        cancelTask(collectTask);
                        if (spawned) safeDestroyIfInScene();
                    }
                }
            } finally {
                if (ran) detach();
            }
        }

        private void safeDestroyIfInScene() {
            if (player.isOnline() && player.getInstance() == scene) {
                try {
                    player.sendPacket(new DestroyEntitiesPacket(display.getEntityId()));
                } catch (RuntimeException failure) {
                    MinecraftServer.getExceptionManager().handleException(failure);
                }
            }
        }

        private void detach() {
            synchronized (player) {
                var owned = player.getTag(ACTIVE);
                if (owned == null) return;
                owned.remove(this);
                if (owned.isEmpty()) player.removeTag(ACTIVE);
            }
        }

        private boolean isClosed() {
            return closed.get();
        }

        private static void cancelTask(Task task) {
            if (task != null) task.cancel();
        }
    }
}
