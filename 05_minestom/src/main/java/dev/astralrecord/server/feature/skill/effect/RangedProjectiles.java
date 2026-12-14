package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Projectile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

public final class RangedProjectiles {
    private static final Vec UP = new Vec(0, 1, 0);
    private static final double EPSILON = 1e-6;

    private RangedProjectiles() {}

    public record Ballistic(Vec velocity, double gravity, int flightTicks, double range,
                     double padding, int maxHits, Particle trail, Particle impact) {}

    public static Cast liveAim(Cast cast) {
        var pos = cast.player().getPosition();
        Vec feet = pos.asVec();
        Vec aim = pos.direction().normalize();
        return copy(cast, feet, feet.add(0, cast.player().getEyeHeight(), 0), aim, cast.stats());
    }

    public static Cast withStats(Cast cast, java.util.Map<String, Double> stats) {
        return copy(cast, cast.feet(), cast.eye(), cast.forward(), stats);
    }

    private static Cast copy(Cast cast, Vec feet, Vec eye, Vec aim, java.util.Map<String, Double> stats) {
        Vec right = right(aim);
        return new Cast(cast.player(), cast.instance(), feet, eye, aim, right, cast.params(), stats,
                cast.recoverEnergyRatio(), cast.recoverMana(), cast.active(), cast.supportTargetStats(),
                cast.targeting(), cast.sigils(), cast.resources(), cast.manaRatio(), cast.magic(),
                cast.weaponTag(), cast.retainedWeapon(), id -> retainedPassive(cast, id),
                cast.divineChaser(), cast.conditionEvents(), cast.telemetry());
    }

    public static List<Vec> directions(Vec forward, int pellets, double spread) {
        Vec aim = forward.lengthSquared() <= EPSILON ? new Vec(0, 0, 1) : forward.normalize();
        Vec right = right(aim);
        var result = new ArrayList<Vec>(pellets);
        for (int index = 0; index < pellets; index++) {
            double fraction = pellets == 1 ? 0.5 : index / (double) (pellets - 1);
            double radians = Math.toRadians(spread * (fraction - 0.5));
            result.add(aim.mul(Math.cos(radians)).add(right.mul(Math.sin(radians))).normalize());
        }
        return result;
    }

    private static Vec right(Vec forward) {
        Vec right = forward.cross(UP);
        return right.lengthSquared() <= EPSILON ? new Vec(1, 0, 0) : right.normalize();
    }

    public static Projectile shot(Cast cast, double range, double speed, double radius, Particle trail, Particle impact) {
        return new Projectile(cast.positive("range", range), cast.positive("projectileSpeed", speed),
                cast.positive("projectileHitRadius", radius), trail, impact);
    }

    public static Vec clipped(Cast cast, double range) {
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        return block == null ? cast.eye().add(cast.forward().mul(range)) : block.position();
    }

    public static Vec ground(Cast cast, Vec probe, double rise, double drop) {
        Vec above = probe.add(0, rise, 0);
        var block = SkillTargeting.blockHit(cast.instance(), above, new Vec(0, -drop, 0));
        return block == null ? null : block.position().add(0, 0.05d, 0);
    }

    public static Vec velocity(Vec origin, Vec target, int flightTicks, double gravity) {
        return target.sub(origin).div(flightTicks).add(0, gravity * (flightTicks - 1) * 0.5d, 0);
    }

    private static dev.astralrecord.server.feature.skill.SkillDefinition.Resolved retainedPassive(Cast cast, String id) {
        if (dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram.BURN_METEOR.equals(id)
                || dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram.LIGHTNING.equals(id)
                || dev.astralrecord.server.feature.skill.scripting.program.PrismConditionProgram.ID.equals(id)
                || dev.astralrecord.server.feature.skill.scripting.program.DivineChaserProgram.ID.equals(id)) return cast.passive(id);
        return cast.resources().passive(cast.player(), id);
    }

    public static Cast retainWeapon(Cast cast) {
        return new Cast(cast.player(), cast.instance(), cast.feet(), cast.eye(), cast.forward(), cast.right(),
                cast.params(), cast.stats(), cast.recoverEnergyRatio(), cast.recoverMana(), cast::weaponStillHeld,
                cast.supportTargetStats(), cast.targeting(), cast.sigils(), cast.resources(), cast.manaRatio(),
                cast.magic(), cast.weaponTag(), cast.retainedWeapon(), id -> retainedPassive(cast, id),
                cast.divineChaser(), cast.conditionEvents(), cast.telemetry());
    }

    public static void ballistic(Cast cast, Vec origin, Ballistic shot, double ignoreBlocksAbove,
                          BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact) {
        ballistic(cast, origin, shot, ignoreBlocksAbove, Set.of(), hit, blockImpact);
    }

    public static void ballistic(Cast cast, Vec origin, Ballistic shot, double ignoreBlocksAbove, Set<UUID> initialHits,
                          BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact) {
        ballistic(cast, origin, shot, ignoreBlocksAbove, initialHits, hit, blockImpact, null);
    }

    /** 衝突処理はそのまま、実際に移動した区間だけに追加の軌跡を描く。 */
    public static void ballistic(Cast cast, Vec origin, Ballistic shot, double ignoreBlocksAbove, Set<UUID> initialHits,
                          BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact,
                          BiConsumer<Vec, Vec> segmentVisual) {
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private final Set<UUID> struck = new HashSet<>(initialHits);
            private Vec position = origin;
            private Vec velocity = shot.velocity();
            private int tick;
            private double remaining = shot.range();

            @Override public TaskSchedule get() {
                if (!cast.present() || tick++ >= shot.flightTicks() || remaining <= EPSILON) return TaskSchedule.stop();
                double step = Math.min(remaining, velocity.length());
                if (step <= EPSILON) {
                    velocity = velocity.add(0, -shot.gravity(), 0);
                    return TaskSchedule.nextTick();
                }
                Vec direction = velocity.normalize();
                Vec next = position.add(direction.mul(step));
                var collision = blockHit(cast, position, next, ignoreBlocksAbove);
                double clear = collision == null ? step : Math.min(step, collision.position().distance(position));
                List<SkillTargeting.Hit> contacts = cast.targeting().line(cast.instance(), position, direction, clear,
                                shot.padding(), collision != null)
                        .filter(target -> !struck.contains(target.entity().getUuid()))
                        .limit(shot.maxHits() - struck.size()).toList();
                for (var target : contacts) {
                    struck.add(target.entity().getUuid());
                    Vec impact = position.add(direction.mul(target.distance()));
                    if (shot.impact() != null) SkillVisuals.point(cast.instance(), impact, shot.impact());
                    hit.accept(target.entity(), impact);
                    if (struck.size() == shot.maxHits()) {
                        trail(position, impact);
                        return TaskSchedule.stop();
                    }
                }
                if (collision != null) {
                    Vec impact = collision.position();
                    Vec visible = position.add(direction.mul(Math.max(0, clear - 0.04d)));
                    trail(position, visible);
                    if (shot.impact() != null) SkillVisuals.point(cast.instance(), visible, shot.impact());
                    blockImpact.accept(impact, visible);
                    return TaskSchedule.stop();
                }
                trail(position, next);
                position = next;
                remaining -= step;
                velocity = velocity.add(0, -shot.gravity(), 0);
                return TaskSchedule.nextTick();
            }

            private void trail(Vec from, Vec to) {
                if (shot.trail() != null) SkillVisuals.line(cast.instance(), from, to, 0.8d, shot.trail());
                if (segmentVisual != null) segmentVisual.accept(from, to);
            }
        }, TaskSchedule.nextTick());
    }

    private static SkillTargeting.BlockHit blockHit(Cast cast, Vec from, Vec to, double ignoreAbove) {
        if (from.y() >= ignoreAbove && to.y() >= ignoreAbove) return null;
        Vec start = from;
        if (from.y() >= ignoreAbove) {
            double fraction = (from.y() - ignoreAbove) / (from.y() - to.y());
            start = from.lerp(to, Math.clamp(fraction + EPSILON, 0, 1));
        }
        return SkillTargeting.blockHit(cast.instance(), start, to.sub(start));
    }
}
