package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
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

final class MobArrowFlight {
    static final double HEX_RANGE = 16;
    static final double HEX_HIT_RADIUS = .2;
    private static final double HEX_SPEED = .65;
    private static final int LIFETIME = 100;
    private static final int VIEW_RANGE = 64;
    private static final BoundingBox POINT = new BoundingBox(Vec.ZERO, Vec.ZERO);

    private record Cue(Particle particle, int count, Vec spread, float speed) {}
    private record Visual(SoundEvent launch, float volume, float pitch, Cue trail, Cue impact,
                          int trailPeriod, SoundEvent impactSound) {}
    private static final Visual ARROW = new Visual(SoundEvent.ENTITY_ARROW_SHOOT, .9f, .95f,
            new Cue(Particle.CRIT, 1, new Vec(.02), .01f),
            new Cue(Particle.END_ROD, 3, new Vec(.08), .01f), 1, null);
    private static final Visual WEB = new Visual(SoundEvent.ENTITY_SPIDER_AMBIENT, .9f, 1.1f,
            new Cue(Particle.CLOUD, 2, Vec.ZERO, 0f), new Cue(Particle.CLOUD, 6, Vec.ZERO, 0f), 1, null);
    private static final Visual HEX = new Visual(SoundEvent.ENTITY_WITCH_THROW, .8f, .7f,
            new Cue(Particle.DUST.withProperties(TextColor.color(165, 225, 75), 1.2f), 4,
                    new Vec(.04), 0f),
            new Cue(Particle.WITCH, 12, new Vec(.2, .25, .2), 0f), 2, SoundEvent.BLOCK_AMETHYST_BLOCK_BREAK);

    private static final Cue EMBER_FLAME = new Cue(Particle.FLAME, 2, new Vec(.06), .01f);
    private static final Visual EMBER = new Visual(SoundEvent.ENTITY_WITCH_THROW, .9f, .85f,
            EMBER_FLAME, EMBER_FLAME, 1, null);

    private record Guidance(LivingEntity target, double steering) {
        Vec steer(Pos position, Vec direction) {
            if (steering <= 0) return direction;
            var desired = target.getPosition().add(0, target.getEyeHeight(), 0).sub(position).asVec();
            if (desired.lengthSquared() <= 1e-6) return direction;
            var sum = direction.mul(1 - steering).add(desired.normalize().mul(steering));
            return sum.lengthSquared() <= 1e-12 ? direction : sum.normalize();
        }
    }

    private MobArrowFlight() {}

    /** 弾が消えるまでに進める最大距離。寿命の間に進める距離と射程の短い方。 */
    static double reach(double speed, double range) {
        return Math.min(range, Math.max(.05, speed) * LIFETIME);
    }

    static double hexReach() {
        return reach(HEX_SPEED, HEX_RANGE);
    }

    static void launch(CombatMob mob, Instance instance, Pos origin, Vec direction, MobBowSkill skill,
                       Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        launch(mob, instance, origin, direction, Math.max(.05, skill.projectileSpeed()),
                skill.hitRadius(), Double.POSITIVE_INFINITY, ARROW, null, () -> true, eligible, hit);
    }

    static void launchWeb(CombatMob mob, Instance instance, Pos origin, Vec direction, MobWebSkill skill,
                          Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        launch(mob, instance, origin, direction, Math.max(.05, skill.projectileSpeed()),
                skill.hitRadius(), Double.POSITIVE_INFINITY, WEB, null, () -> true,
                victim -> victim instanceof net.minestom.server.entity.Player && eligible.test(victim), hit);
    }

    /** Cast-only magic bolt with its own flight range, effects and cancellation rules. */
    static void launchHex(CombatMob mob, Instance instance, Pos origin, Vec direction, BooleanSupplier valid,
                          Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        launch(mob, instance, origin, direction, HEX_SPEED, HEX_HIT_RADIUS, HEX_RANGE, HEX, null, valid, eligible, hit);
    }

    /** Guided flight only; offensive effects at the first impact belong to the caller. */
    static void launchEmber(CombatMob mob, Instance instance, Pos origin, Vec direction, LivingEntity target,
                            MobEmberSkill skill, Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        launch(mob, instance, origin, direction, Math.max(.05, skill.speed()), skill.hitRadius(),
                Double.POSITIVE_INFINITY, EMBER, new Guidance(target, skill.steering()),
                () -> target.getInstance() == instance && !target.isRemoved() && !target.isDead()
                        && eligible.test(target), eligible, hit);
    }

    private static void launch(CombatMob mob, Instance instance, Pos origin, Vec direction, double speed,
                               double hitRadius, double maxDistance, Visual visual, Guidance guidance,
                               BooleanSupplier valid, Predicate<LivingEntity> eligible, Consumer<LivingEntity> hit) {
        if (direction.lengthSquared() <= 1e-6 || !valid.getAsBoolean()) return;
        sound(instance, origin, visual.launch(), visual.volume(), visual.pitch());
        instance.scheduler().scheduleTask(new java.util.function.Supplier<TaskSchedule>() {
            private Pos position = origin;
            private Vec heading = direction.normalize();
            private double remaining = maxDistance;
            private int elapsed;

            @Override public TaskSchedule get() {
                if (mob.isDead() || mob.isRemoved() || mob.getInstance() != instance || elapsed++ >= LIFETIME
                        || remaining <= 1e-8 || !valid.getAsBoolean()) return TaskSchedule.stop();
                double step = Math.min(speed, remaining);
                if (guidance != null) heading = guidance.steer(position, heading);
                var delta = heading.mul(step);
                var next = position.add(delta);
                if (!instance.isChunkLoaded(position) || !instance.isChunkLoaded(next)) return TaskSchedule.stop();
                var chunk = instance.getChunkAt(position);
                if (chunk == null) return TaskSchedule.stop();
                var physics = CollisionUtils.handlePhysics(instance, chunk, POINT, position, delta, null, true);
                // The block collision solver can slide after a hit; use the first sweep, not its resulting position.
                double block = physics.hasCollision() ? physics.collisionFraction() : Double.POSITIVE_INFINITY;
                var impact = new Hit(block);
                Consumer<Entity> candidate = entity -> {
                    if (!(entity instanceof LivingEntity victim) || !eligible.test(victim)) return;
                    double fraction = MobBowSkill.entry(position.asVec(), delta, victim, hitRadius);
                    if (Double.isFinite(fraction) && (fraction < impact.fraction
                            || fraction == impact.fraction && (impact.victim == null
                                || victim.getEntityId() < impact.victim.getEntityId()))) {
                        impact.fraction = fraction;
                        impact.victim = victim;
                    }
                };
                double range = step + hitRadius + 3;
                // 通常はプレイヤー専用インデックス。試験用の戦闘ペットが有効なワールドだけ対象を増やす。
                if (instance.getTag(CombatMob.PREVIEW_PET_WORLD)) {
                    instance.getEntityTracker().nearbyEntities(position, range, EntityTracker.Target.ENTITIES, candidate);
                } else {
                    instance.getEntityTracker().nearbyEntities(position, range, EntityTracker.Target.PLAYERS, candidate::accept);
                }
                if (Double.isFinite(impact.fraction)) {
                    var at = position.add(delta.mul(impact.fraction));
                    particles(instance, at, visual.impact());
                    if (visual.impactSound() != null) sound(instance, at, visual.impactSound(), .7f, .7f);
                    if (impact.victim != null) impact.victim.scheduler().scheduleNextTick(() -> {
                        if (!mob.isDead() && !mob.isRemoved() && mob.getInstance() == instance
                                && valid.getAsBoolean() && eligible.test(impact.victim))
                            hit.accept(impact.victim);
                    });
                    return TaskSchedule.stop();
                }
                position = next;
                remaining -= step;
                if ((elapsed - 1) % visual.trailPeriod() == 0) particles(instance, position, visual.trail());
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
    }

    private static void sound(Instance instance, Pos pos, SoundEvent effect, float volume, float pitch) {
        var packet = new SoundEffectPacket(effect, Sound.Source.HOSTILE, pos, volume, pitch,
                ThreadLocalRandom.current().nextLong());
        instance.getEntityTracker().nearbyEntities(pos, 16, EntityTracker.Target.PLAYERS, player -> {
            if (player.isOnline() && player.getInstance() == instance) player.sendPacket(packet);
        });
    }

    private static void particles(Instance instance, Pos pos, Cue cue) {
        var packet = new ParticlePacket(cue.particle(), pos, cue.spread(), cue.speed(), cue.count());
        CueAudience.send(CueAudience.viewers(instance, pos, VIEW_RANGE, CueAudience.javaParticleRange(0, packet)), packet);
    }

    private static final class Hit {
        private double fraction;
        private LivingEntity victim;
        Hit(double fraction) { this.fraction = fraction; }
    }
}
