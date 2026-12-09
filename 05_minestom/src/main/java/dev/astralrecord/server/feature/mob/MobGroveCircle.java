package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.TaskSchedule;

/** Paper-style fixed-position warning and hit. Never requests a terrain load or changes blocks. */
final class MobGroveCircle {
    static final int WARNING_POINTS = 48;
    private static final int WARNING_TICK_STEP = 5;
    private static final int IMPACT_TICK = 20;
    private static final int VIEW_RANGE = 64;
    private static final double HIT_HEIGHT = 2;
    private static final Particle WARNING = Particle.DUST.withProperties(TextColor.color(153, 224, 124), 1.05f);
    private static final Particle BLOOM = Particle.DUST.withProperties(TextColor.color(242, 220, 128), 1.4f);

    private MobGroveCircle() {}

    static Pos ground(Instance instance, Pos target) {
        if (!instance.isChunkLoaded(target)) return null;
        var dimension = MinecraftServer.getDimensionTypeRegistry().get(instance.getDimensionType());
        if (dimension == null) return null;
        int x = target.blockX(), z = target.blockZ(), requested = target.blockY();
        int bottom = Math.max(dimension.minY(), requested - 6);
        for (int y = Math.min(requested, dimension.maxY() - 1); y >= bottom; y--) {
            var shape = instance.getBlock(x, y, z).collisionShape();
            if (!shape.relativeStart().samePoint(shape.relativeEnd())) return new Pos(x + .5, y + 1, z + .5);
        }
        return null;
    }

    static boolean launch(CombatMob caster, Instance instance, Pos target, double radius,
                          Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        if (!Double.isFinite(radius) || radius < .5 || radius > 5 || !active(caster, instance)) return false;
        var center = ground(instance, target);
        if (center == null) return false;
        var warnings = ring(center, radius, false);
        var bloom = ring(center, radius, true);
        publish(instance, center, radius, warnings);
        sound(instance, center, SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME, .9f, .9f);
        // 粒子の予告は全員に残し、対応パックの Java 接続には着弾時刻まで広がる床の円を重ねる。
        var telegraph = MobTelegraph.circle(instance, center, radius, IMPACT_TICK, caster.combatCueReadiness());
        instance.scheduler().scheduleTask(new java.util.function.Supplier<TaskSchedule>() {
            private int elapsed;

            @Override public TaskSchedule get() {
                if (!active(caster, instance) || !instance.isChunkLoaded(center)) {
                    telegraph.run();
                    return TaskSchedule.stop();
                }
                elapsed += WARNING_TICK_STEP;
                if (elapsed < IMPACT_TICK) {
                    publish(instance, center, radius, warnings);
                    return TaskSchedule.tick(WARNING_TICK_STEP);
                }
                telegraph.run();
                publish(instance, center, radius, bloom);
                sound(instance, center, SoundEvent.BLOCK_AZALEA_LEAVES_BREAK, 1, .75f);
                Consumer<Entity> handle = entity -> {
                    if (!(entity instanceof LivingEntity victim) || !canHit(victim, instance, center, radius, eligible))
                        return;
                    victim.scheduler().scheduleNextTick(() -> {
                        if (active(caster, instance) && instance.isChunkLoaded(center)
                                && targetActive(victim, instance, eligible)) hit.accept(victim);
                    });
                };
                double scan = Math.hypot(radius, HIT_HEIGHT) + 1;
                if (instance.getTag(CombatMob.PREVIEW_PET_WORLD))
                    instance.getEntityTracker().nearbyEntities(center, scan, EntityTracker.Target.ENTITIES, handle);
                else instance.getEntityTracker().nearbyEntities(center, scan, EntityTracker.Target.PLAYERS, handle::accept);
                return TaskSchedule.stop();
            }
        }, TaskSchedule.tick(WARNING_TICK_STEP));
        return true;
    }

    private static boolean active(CombatMob caster, Instance world) {
        return world != null && !caster.isDead() && !caster.isRemoved() && caster.getInstance() == world;
    }

    private static boolean canHit(LivingEntity victim, Instance world, Pos center, double radius,
                                  Predicate<LivingEntity> eligible) {
        if (!targetActive(victim, world, eligible)) return false;
        var at = victim.getPosition();
        double dx = center.x() - at.x(), dz = center.z() - at.z();
        return Math.abs(at.y() - center.y()) <= HIT_HEIGHT && dx * dx + dz * dz <= radius * radius;
    }

    private static boolean targetActive(LivingEntity victim, Instance world, Predicate<LivingEntity> eligible) {
        return !victim.isRemoved() && !victim.isDead() && victim.getInstance() == world && eligible.test(victim);
    }

    private static List<ParticlePacket> ring(Pos center, double radius, boolean impact) {
        var points = new ArrayList<ParticlePacket>(WARNING_POINTS);
        for (int i = 0; i < WARNING_POINTS; i++) {
            double angle = 2 * Math.PI * i / WARNING_POINTS;
            var point = center.add(Math.cos(angle) * radius, impact ? .35 : .08, Math.sin(angle) * radius);
            points.add(new ParticlePacket(impact ? BLOOM : WARNING, point,
                    impact ? new Vec(.07, .12, .07) : new Vec(.02), 0f, impact ? 2 : 1));
        }
        return List.copyOf(points);
    }

    private static void publish(Instance instance, Pos center, double radius, List<ParticlePacket> packets) {
        CueAudience.send(CueAudience.viewers(instance, center, VIEW_RANGE, CueAudience.javaParticleRange(radius, packets)),
                packets);
    }

    private static void sound(Instance instance, Pos center, SoundEvent effect, float volume, float pitch) {
        var packet = new SoundEffectPacket(effect, Sound.Source.HOSTILE, center, volume, pitch,
                ThreadLocalRandom.current().nextLong());
        instance.getEntityTracker().nearbyEntities(center, 16, EntityTracker.Target.PLAYERS, player -> {
            if (player.isOnline() && player.getInstance() == instance) player.sendPacket(packet);
        });
    }
}
