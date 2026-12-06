package dev.astralrecord.dev2.feature.mob;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.TaskSchedule;

final class MobProjectileFlight {
    private static final int LIFETIME = 100;
    private static final int VIEW_RANGE = 64;
    private static final BoundingBox POINT = new BoundingBox(Vec.ZERO, Vec.ZERO);

    private MobProjectileFlight() {}

    static void launch(CombatMob mob, Instance instance, Pos origin, Vec direction, MobProjectileSkill skill,
                       Predicate<Player> eligible, Consumer<Player> hit) {
        double speed = Math.max(.05, skill.projectileSpeed());
        var delta = direction.mul(speed);
        boolean web = skill.kind() == MobProjectileSkill.Kind.WEB;
        var sound = new SoundEffectPacket(web ? SoundEvent.ENTITY_SPIDER_AMBIENT : SoundEvent.ENTITY_ARROW_SHOOT,
                Sound.Source.HOSTILE, origin, .9f, web ? 1.1f : .95f, ThreadLocalRandom.current().nextLong());
        var particle = web ? Particle.CLOUD : Particle.CRIT;
        instance.getEntityTracker().nearbyEntities(origin, 16, EntityTracker.Target.PLAYERS, p -> {
            if (p.isOnline() && p.getInstance() == instance) p.sendPacket(sound);
        });
        instance.scheduler().scheduleTask(new java.util.function.Supplier<TaskSchedule>() {
            private Pos position = origin;
            private int elapsed;

            @Override public TaskSchedule get() {
                if (mob.isDead() || mob.isRemoved() || mob.getInstance() != instance || elapsed++ >= LIFETIME)
                    return TaskSchedule.stop();
                var next = position.add(delta);
                if (!instance.isChunkLoaded(position) || !instance.isChunkLoaded(next)) return TaskSchedule.stop();
                var chunk = instance.getChunkAt(position);
                if (chunk == null) return TaskSchedule.stop();
                var physics = CollisionUtils.handlePhysics(instance, chunk, POINT, position, delta, null, true);
                // The block collision solver can slide after a hit; use the first sweep, not its resulting position.
                double block = physics.hasCollision() ? physics.collisionFraction() : Double.POSITIVE_INFINITY;
                var impact = new Hit(block);
                instance.getEntityTracker().nearbyEntities(position, speed + skill.hitRadius() + 3,
                        EntityTracker.Target.PLAYERS, p -> {
                            if (!eligible.test(p)) return;
                            double fraction = MobProjectileSkill.entry(position.asVec(), delta, p, skill.hitRadius());
                            if (Double.isFinite(fraction) && (fraction < impact.fraction
                                    || fraction == impact.fraction && (impact.player == null
                                        || p.getEntityId() < impact.player.getEntityId()))) {
                                impact.fraction = fraction;
                                impact.player = p;
                            }
                        });
                if (Double.isFinite(impact.fraction)) {
                    particles(instance, position.add(delta.mul(impact.fraction)), particle, 6);
                    if (impact.player != null) impact.player.scheduler().scheduleNextTick(() -> {
                        if (!mob.isDead() && !mob.isRemoved() && mob.getInstance() == instance && eligible.test(impact.player))
                            hit.accept(impact.player);
                    });
                    return TaskSchedule.stop();
                }
                position = next;
                particles(instance, position, particle, 2);
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
    }

    private static void particles(Instance instance, Pos pos, Particle particle, int count) {
        var packet = new ParticlePacket(particle, pos, Vec.ZERO, 0f, count);
        instance.getEntityTracker().nearbyEntities(pos, VIEW_RANGE, EntityTracker.Target.PLAYERS, player -> {
            if (player.isOnline() && player.getInstance() == instance) player.sendPacket(packet);
        });
    }

    private static final class Hit {
        private double fraction;
        private Player player;
        Hit(double fraction) { this.fraction = fraction; }
    }
}
