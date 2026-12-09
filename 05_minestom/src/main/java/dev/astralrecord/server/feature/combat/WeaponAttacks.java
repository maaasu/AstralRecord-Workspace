package dev.astralrecord.server.feature.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.PhysicsResult;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.TaskSchedule;

public final class WeaponAttacks {
    private static final double HOMING_RANGE = 4.75;
    private static final double HOMING_STRENGTH = 0.18;
    private static final double POSITION_EPSILON = 1.0e-6;
    private static final BoundingBox POINT = new BoundingBox(0, 0, 0);

    private final WeaponAttackEffects effects;

    public WeaponAttacks(Predicate<Player> hasPack) {
        effects = new WeaponAttackEffects(hasPack);
    }

    public void cast(
            Player player,
            NormalAttack attack,
            Pos eye,
            BooleanSupplier active,
            Predicate<LivingEntity> canHit,
            BiConsumer<LivingEntity, Double> hit) {
        cast(player, attack, eye, active, canHit, (target, ratio, point, direction) -> hit.accept(target, ratio),
                (point, direction) -> {});
    }

    @FunctionalInterface
    public interface ProjectileHit {
        void hit(LivingEntity target, double ratio, Vec point, Vec direction);
    }

    public void cast(Player player, NormalAttack attack, Pos eye, BooleanSupplier active,
                     Predicate<LivingEntity> canHit, ProjectileHit hit, BiConsumer<Vec, Vec> blockImpact) {
        Instance instance = player.getInstance();
        if (instance == null) return;
        BooleanSupplier stillActive = () ->
                player.getInstance() == instance && player.isOnline() && !player.isRemoved()
                        && !player.isDead() && active.getAsBoolean();
        if (!stillActive.getAsBoolean()) return;
        Predicate<LivingEntity> validTarget = target ->
                target != player && target.getInstance() == instance && !target.isRemoved()
                        && !target.isDead() && target.getHealth() > 0 && canHit.test(target);

        Vec direction = eye.direction();
        Vec offset = direction.mul(attack.forwardOffset).add(0, attack.upwardOffset, 0);
        Pos start = eye.add(offset);
        switch (attack.motion) {
            case NormalAttack.Melee melee -> {
                effects.release(instance, attack, start, direction, stillActive);
                List<LivingEntity> victims = meleeTargets(instance, attack, melee, start, direction, validTarget);
                BiConsumer<LivingEntity, Double> contact = (target, ratio) ->
                        hit.hit(target, ratio, target.getPosition().asVec(), direction);
                for (int index = 1; index < melee.hitCount(); index++) {
                    int delay = index * melee.hitIntervalTicks();
                    instance.scheduler().scheduleTask(
                            () -> applyMeleeHit(attack, victims, stillActive, validTarget, contact),
                            TaskSchedule.tick(delay), TaskSchedule.stop());
                }
                applyMeleeHit(attack, victims, stillActive, validTarget, contact);
            }
            case NormalAttack.Projectile projectile -> {
                PhysicsResult launch = traceBlocks(instance, eye, offset);
                if (launch.hasCollision()) {
                    Pos wall = launch.newPosition();
                    effects.release(instance, attack, wall, direction, stillActive);
                    effects.impact(instance, attack, wall, stillActive);
                    blockImpact.accept(wall.asVec(), direction);
                    return;
                }
                effects.release(instance, attack, start, direction, stillActive);
                ProjectileFlight flight = new ProjectileFlight(
                        instance, attack, projectile, start, direction, stillActive, validTarget, hit, blockImpact);
                instance.scheduler().scheduleTask(flight::tick, TaskSchedule.nextTick());
            }
        }
    }

    private static List<LivingEntity> meleeTargets(
            Instance instance,
            NormalAttack attack,
            NormalAttack.Melee melee,
            Pos start,
            Vec direction,
            Predicate<LivingEntity> canHit) {
        // 判定の中心は start から最大で range＋1歩ぶん進むため、その範囲と重なりうる対象だけを集める。
        var candidates = nearbyTargets(instance, start, attack.range + melee.stepDistance() + attack.hitRadius, canHit);
        BoundingBox area = hitBox(attack.hitRadius);
        Set<LivingEntity> selected = new LinkedHashSet<>();
        int steps = (int) Math.ceil(attack.range / melee.stepDistance());
        for (int step = 0; step <= steps; step++) {
            Pos center = start.add(direction.mul(step * melee.stepDistance()));
            List<LivingEntity> overlapping = new ArrayList<>();
            for (LivingEntity target : candidates) {
                if (!selected.contains(target) && overlaps(target, center, area)) overlapping.add(target);
            }
            overlapping.sort(nearestTo(center));
            for (LivingEntity target : overlapping) {
                selected.add(target);
                if (selected.size() == melee.maxTargets()) return List.copyOf(selected);
            }
        }
        return List.copyOf(selected);
    }

    private static void applyMeleeHit(
            NormalAttack attack,
            List<LivingEntity> victims,
            BooleanSupplier active,
            Predicate<LivingEntity> canHit,
            BiConsumer<LivingEntity, Double> hit) {
        if (!active.getAsBoolean()) return;
        for (LivingEntity target : victims) {
            if (canHit.test(target)) hit.accept(target, attack.damageRatio);
        }
    }

    /**
     * center の周囲3×3チャンクから、center±reach の立方体と当たり判定が重なる対象を集める。
     * 重なりの判定は対象の条件判定より安いため先に行い、密集地で全員に条件判定を走らせない。
     */
    private static List<LivingEntity> nearbyTargets(
            Instance instance, Pos center, double reach, Predicate<LivingEntity> canHit) {
        BoundingBox reachable = hitBox(reach);
        List<LivingEntity> candidates = new ArrayList<>();
        instance.getEntityTracker().nearbyEntitiesByChunkRange(center, 1, EntityTracker.Target.ENTITIES, entity -> {
            if (entity instanceof LivingEntity target && overlaps(target, center, reachable) && canHit.test(target))
                candidates.add(target);
        });
        return candidates;
    }

    private static BoundingBox hitBox(double radius) {
        Vec extent = new Vec(radius);
        return new BoundingBox(extent.neg(), extent);
    }

    private static boolean overlaps(LivingEntity target, Pos center, BoundingBox area) {
        return target.getBoundingBox().intersectBox(target.getPosition().sub(center), area);
    }

    private static Comparator<LivingEntity> nearestTo(Pos center) {
        return Comparator.<LivingEntity>comparingDouble(target -> target.getPosition().distanceSquared(center))
                .thenComparingInt(Entity::getEntityId);
    }

    private static PhysicsResult traceBlocks(Instance instance, Pos position, Vec delta) {
        return CollisionUtils.handlePhysics(instance, instance.getChunkAt(position), POINT,
                position, delta, null, true);
    }

    private static Vec deltaToHitBox(Pos start, LivingEntity target) {
        Pos base = target.getPosition();
        BoundingBox bounds = target.getBoundingBox();
        return new Vec(
                Math.clamp(start.x(), base.x() + bounds.minX(), base.x() + bounds.maxX()) - start.x(),
                Math.clamp(start.y(), base.y() + bounds.minY(), base.y() + bounds.maxY()) - start.y(),
                Math.clamp(start.z(), base.z() + bounds.minZ(), base.z() + bounds.maxZ()) - start.z());
    }

    private final class ProjectileFlight {
        private final Instance instance;
        private final NormalAttack attack;
        private final NormalAttack.Projectile projectile;
        private final BooleanSupplier active;
        private final Predicate<LivingEntity> canHit;
        private final ProjectileHit hit;
        private final BiConsumer<Vec, Vec> blockImpact;
        private final Entity display;
        private final int maxTicks;
        private final BoundingBox impactBox;
        private final BoundingBox homingBox = hitBox(HOMING_RANGE);
        private Pos position;
        private Vec velocity;
        private double traveled;
        private int tick;

        ProjectileFlight(
                Instance instance,
                NormalAttack attack,
                NormalAttack.Projectile projectile,
                Pos start,
                Vec direction,
                BooleanSupplier active,
                Predicate<LivingEntity> canHit,
                ProjectileHit hit,
                BiConsumer<Vec, Vec> blockImpact) {
            this.instance = instance;
            this.attack = attack;
            this.projectile = projectile;
            this.active = active;
            this.canHit = canHit;
            this.hit = hit;
            this.blockImpact = blockImpact;
            position = start;
            velocity = direction.mul(projectile.speed());
            maxTicks = (int) Math.ceil(attack.range / projectile.speed()) + 2;
            impactBox = hitBox(attack.hitRadius);
            display = effects.createProjectileDisplay(instance, attack, start, direction);
        }

        TaskSchedule tick() {
            try {
                if (!active.getAsBoolean() || !instance.isChunkLoaded(position)) return finish();
                if (tick >= maxTicks || traveled >= attack.range - POSITION_EPSILON) {
                    effects.impact(instance, attack, position, active);
                    return finish();
                }
                tick++;

                // このtickの移動量は現在の速さ（誘導後は projectile.speed()）以下なので、移動後の命中範囲と
                // 誘導範囲を含む立方体と重なる対象だけを候補にする。
                double reach = Math.max(velocity.length(), projectile.speed()) + attack.hitRadius + POSITION_EPSILON;
                if (attack.kind() == NormalAttack.Kind.MAGIC) reach = Math.max(reach, HOMING_RANGE);
                List<LivingEntity> candidates = nearbyTargets(instance, position, reach, canHit);
                if (attack.kind() == NormalAttack.Kind.MAGIC) steer(candidates);
                double length = velocity.length();
                Vec step = length > attack.range - traveled
                        ? velocity.mul((attack.range - traveled) / length) : velocity;
                PhysicsResult terrain = traceBlocks(instance, position, step);
                if (terrain.hasCollision()) {
                    effects.impact(instance, attack, terrain.newPosition(), active);
                    blockImpact.accept(terrain.newPosition().asVec(), velocity.normalize());
                    return finish();
                }

                Pos previous = position;
                position = position.add(step);
                traveled += step.length();
                velocity = velocity.sub(0, projectile.gravity(), 0);
                LivingEntity target = closestTarget(candidates, position, impactBox, true);
                if (target != null) {
                    effects.impact(instance, attack, position, active);
                    hit.hit(target, attack.damageRatio, position.asVec(), step.normalize());
                    return finish();
                }
                effects.trail(instance, attack, previous, position, tick, active);
                effects.moveProjectileDisplay(display, attack, position, velocity, tick);
                return TaskSchedule.nextTick();
            } catch (RuntimeException | Error error) {
                finish();
                throw error;
            }
        }

        private void steer(List<LivingEntity> candidates) {
            LivingEntity target = closestTarget(candidates, position, homingBox, false);
            if (target == null) return;
            Vec toward = target.getPosition().add(0, 0.8, 0).sub(position).asVec();
            if (toward.lengthSquared() <= POSITION_EPSILON) return;
            Vec blend = velocity.mul(1 - HOMING_STRENGTH)
                    .add(toward.normalize().mul(projectile.speed() * HOMING_STRENGTH));
            if (blend.lengthSquared() > POSITION_EPSILON) velocity = blend.normalize().mul(projectile.speed());
        }

        private LivingEntity closestTarget(
                List<LivingEntity> candidates, Pos center, BoundingBox area, boolean checkOcclusion) {
            return candidates.stream()
                    .filter(target -> overlaps(target, center, area))
                    .filter(target -> !checkOcclusion
                            || !traceBlocks(instance, center, deltaToHitBox(center, target)).hasCollision())
                    .min(nearestTo(center))
                    .orElse(null);
        }

        private TaskSchedule finish() {
            if (display != null && !display.isRemoved()) display.remove();
            return TaskSchedule.stop();
        }
    }
}
