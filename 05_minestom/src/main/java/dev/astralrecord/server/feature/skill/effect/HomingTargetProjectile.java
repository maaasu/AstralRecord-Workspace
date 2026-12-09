package dev.astralrecord.server.feature.skill.effect;

import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

/** 指定標的だけを追う。発射時の距離予算は増やさず、壁や所有者の失効で停止する。 */
public final class HomingTargetProjectile {
    private static final double EPSILON = 1.0e-8;

    private HomingTargetProjectile() {}

    public static void launch(SkillEffects.Cast cast, LivingEntity target, Vec source, double speed, double padding,
                       double minimumRange, double trailSpacing, Particle trail, Runnable onHit) {
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private Vec position = source;
            private double remaining = Math.max(minimumRange, SkillTargeting.center(target).distance(source));

            @Override public TaskSchedule get() {
                if (!cast.present() || !cast.targeting().canHit(cast.instance(), target) || remaining <= EPSILON)
                    return TaskSchedule.stop();
                Vec offset = SkillTargeting.center(target).sub(position);
                if (offset.lengthSquared() <= EPSILON) {
                    onHit.run();
                    return TaskSchedule.stop();
                }
                Vec direction = offset.normalize();
                double step = Math.min(speed, remaining);
                var wall = SkillTargeting.blockHit(cast.instance(), position, direction.mul(step));
                double distance = wall == null ? step : Math.min(step, position.distance(wall.position()));
                Vec end = position.add(direction.mul(distance));
                SkillVisuals.line(cast.instance(), position, end, trailSpacing, trail);
                if (cast.targeting().line(cast.instance(), position, direction, distance, padding, wall != null)
                        .anyMatch(hit -> hit.entity() == target)) {
                    onHit.run();
                    return TaskSchedule.stop();
                }
                if (wall != null) return TaskSchedule.stop();
                position = end;
                remaining -= step;
                return TaskSchedule.nextTick();
            }
        }, TaskSchedule.nextTick());
    }
}
