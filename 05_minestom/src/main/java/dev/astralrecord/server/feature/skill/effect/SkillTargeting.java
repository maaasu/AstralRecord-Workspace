package dev.astralrecord.server.feature.skill.effect;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

public final class SkillTargeting {
    private static final double EPSILON = 1.0E-8;
    private static final double BODY_SEARCH_MARGIN = 8;
    private static final BoundingBox RAY = new BoundingBox(Vec.ZERO, Vec.ZERO);
    private final Predicate<LivingEntity> hostileTarget;
    private final Predicate<LivingEntity> invulnerableAllowed;

    public SkillTargeting(Predicate<LivingEntity> hostileTarget) {
        this(hostileTarget, ignored -> false);
    }

    public SkillTargeting(Predicate<LivingEntity> hostileTarget, Predicate<LivingEntity> invulnerableAllowed) {
        this.hostileTarget = Objects.requireNonNull(hostileTarget);
        this.invulnerableAllowed = Objects.requireNonNull(invulnerableAllowed);
    }

    public boolean canHit(Instance instance, Entity entity) {
        return instance != null && entity instanceof LivingEntity living && !(living instanceof Player)
                && living.getInstance() == instance && !living.isRemoved() && !living.isDead()
                && living.getHealth() > 0 && (!living.isInvulnerable() || invulnerableAllowed.test(living))
                && hostileTarget.test(living);
    }

    public List<LivingEntity> cone(Instance instance, Vec feet, Vec eye, Vec direction,
                            double range, double angle, int maxTargets) {
        double minimumDot = Math.cos(Math.toRadians(angle / 2));
        return bodies(instance, eye, range)
                .filter(body -> admitsCone(body.center.sub(eye), direction, range, minimumDot))
                .filter(body -> visible(instance, eye, body.center))
                .sorted(Comparator.comparingDouble(body -> body.entity.getPosition().distanceSquared(feet)))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    private static boolean admitsCone(Vec offset, Vec direction, double range, double minimumDot) {
        double distance = offset.length();
        return distance > EPSILON && distance <= range && offset.dot(direction) / distance >= minimumDot;
    }

    public List<LivingEntity> arc(Instance instance, Vec origin, Vec forward, Vec right,
                           double range, double startAngle, double endAngle, int maxTargets) {
        Vec up = right.cross(forward).normalize();
        double minimum = Math.toRadians(Math.min(startAngle, endAngle));
        double maximum = Math.toRadians(Math.max(startAngle, endAngle));
        return bodies(instance, origin, range)
                .filter(body -> {
                    Vec offset = body.center.sub(origin);
                    double depth = offset.dot(forward);
                    if (depth <= 0 || offset.lengthSquared() > range * range || Math.abs(offset.dot(up)) > 1.35) {
                        return false;
                    }
                    double angle = Math.atan2(offset.dot(right), depth);
                    return angle >= minimum && angle <= maximum && visible(instance, origin, body.center);
                })
                .sorted(Comparator.comparingDouble((Body body) -> body.center.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> radius(Instance instance, Vec origin, double radius, int maxTargets) {
        return radius(instance, origin, radius, radius, maxTargets, true);
    }

    public List<LivingEntity> radius(Instance instance, Vec origin, double radius, double height,
                              int maxTargets, boolean requireLineOfSight) {
        return bodies(instance, origin, Math.hypot(radius, height))
                .filter(body -> {
                    double x = origin.x() - Math.clamp(origin.x(), body.minimum.x(), body.maximum.x());
                    double z = origin.z() - Math.clamp(origin.z(), body.minimum.z(), body.maximum.z());
                    return x * x + z * z <= radius * radius
                            && body.maximum.y() >= origin.y() - height && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin, body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> horizontalDistanceSquared(body.center, origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    private static double horizontalDistanceSquared(Vec a, Vec b) {
        double x = a.x() - b.x();
        double z = a.z() - b.z();
        return x * x + z * z;
    }

    public Hit firstHit(Instance instance, Vec origin, Vec direction, double range, double padding, boolean blocked) {
        return line(instance, origin, direction, range, padding, blocked).findFirst().orElse(null);
    }

    public Stream<Hit> line(Instance instance, Vec origin, Vec direction, double range, double padding, boolean blocked) {
        return bodies(instance, origin, range + padding)
                .map(body -> new Hit(body.entity, rayDistance(body, origin, direction, range, padding)))
                .filter(hit -> Double.isFinite(hit.distance) && (!blocked || hit.distance < range - EPSILON))
                .filter(hit -> !blocked || visible(instance, origin, center(hit.entity)))
                .sorted(Comparator.comparingDouble(Hit::distance)
                        .thenComparing(hit -> hit.entity.getUuid().toString()));
    }

    public List<LivingEntity> sphere(Instance instance, Vec origin, double radius, int maxTargets) {
        return sphere(instance, origin, radius, maxTargets, true);
    }

    public List<LivingEntity> sphere(Instance instance, Vec origin, double radius, int maxTargets, boolean requireLineOfSight) {
        return bodies(instance, origin, radius)
                .filter(body -> body.distanceSquared(origin) <= radius * radius
                        && (!requireLineOfSight || visible(instance, origin, body.center)))
                .sorted(Comparator.comparingDouble((Body body) -> body.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> ring(Instance instance, Vec origin, double innerRadius, double outerRadius, double height,
                                   int maxTargets, boolean requireLineOfSight) {
        double innerSq = innerRadius * innerRadius;
        double outerSq = outerRadius * outerRadius;
        return bodies(instance, origin, Math.hypot(outerRadius, height))
                .filter(body -> {
                    double hSq = horizontalDistanceSquared(body.center, origin);
                    return hSq >= innerSq && hSq <= outerSq
                            && body.maximum.y() >= origin.y() - height && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin, body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> horizontalDistanceSquared(body.center, origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> box(Instance instance, Vec origin, Vec direction, double length, double width, double height,
                                  int maxTargets, boolean requireLineOfSight) {
        Vec horizForward = direction.withY(0);
        if (horizForward.lengthSquared() <= EPSILON) horizForward = new Vec(0, 0, 1);
        else horizForward = horizForward.normalize();
        Vec right = horizForward.cross(new Vec(0, 1, 0)).normalize();
        double halfWidth = width * 0.5;
        double searchRange = Math.hypot(Math.hypot(length, halfWidth), height);
        Vec fwd = horizForward;
        return bodies(instance, origin.add(fwd.mul(length * 0.5)), searchRange)
                .filter(body -> {
                    Vec offset = body.center.sub(origin);
                    double depth = offset.dot(fwd);
                    double lateral = Math.abs(offset.dot(right));
                    return depth >= -0.25 && depth <= length && lateral <= halfWidth
                            && body.maximum.y() >= origin.y() - 0.5 && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin.add(0, 0.5, 0), body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> body.center.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> rect(Instance instance, Vec origin, Vec direction, double length, double width, double height,
                                   int maxTargets, boolean requireLineOfSight) {
        Vec horizForward = direction.withY(0);
        if (horizForward.lengthSquared() <= EPSILON) horizForward = new Vec(0, 0, 1);
        else horizForward = horizForward.normalize();
        Vec right = horizForward.cross(new Vec(0, 1, 0)).normalize();
        double halfLength = length * 0.5;
        double halfWidth = width * 0.5;
        double searchRange = Math.hypot(Math.hypot(halfLength, halfWidth), height);
        Vec fwd = horizForward;
        return bodies(instance, origin, searchRange)
                .filter(body -> {
                    Vec offset = body.center.sub(origin);
                    double depth = Math.abs(offset.dot(fwd));
                    double lateral = Math.abs(offset.dot(right));
                    return depth <= halfLength && lateral <= halfWidth
                            && body.maximum.y() >= origin.y() - height && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin.add(0, 0.5, 0), body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> body.center.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> cross(Instance instance, Vec origin, Vec direction, double length, double width, double height,
                                    int maxTargets, boolean requireLineOfSight) {
        Vec horizForward = direction.withY(0);
        if (horizForward.lengthSquared() <= EPSILON) horizForward = new Vec(0, 0, 1);
        else horizForward = horizForward.normalize();
        Vec right = horizForward.cross(new Vec(0, 1, 0)).normalize();
        double halfLength = length * 0.5;
        double halfWidth = width * 0.5;
        double searchRange = Math.hypot(Math.max(halfLength, halfWidth), height);
        Vec fwd = horizForward;
        return bodies(instance, origin, searchRange)
                .filter(body -> {
                    Vec offset = body.center.sub(origin);
                    double depth = Math.abs(offset.dot(fwd));
                    double lateral = Math.abs(offset.dot(right));
                    boolean inCross = (depth <= halfLength && lateral <= halfWidth)
                            || (lateral <= halfLength && depth <= halfWidth);
                    return inCross
                            && body.maximum.y() >= origin.y() - height && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin.add(0, 0.5, 0), body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> body.center.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> cylinder(Instance instance, Vec origin, double radius, double height,
                                       int maxTargets, boolean requireLineOfSight) {
        return bodies(instance, origin.add(0, height * 0.5, 0), Math.hypot(radius, height * 0.5))
                .filter(body -> {
                    double x = origin.x() - Math.clamp(origin.x(), body.minimum.x(), body.maximum.x());
                    double z = origin.z() - Math.clamp(origin.z(), body.minimum.z(), body.maximum.z());
                    return x * x + z * z <= radius * radius
                            && body.maximum.y() >= origin.y() && body.minimum.y() <= origin.y() + height
                            && (!requireLineOfSight || visible(instance, origin.add(0, 0.5, 0), body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> horizontalDistanceSquared(body.center, origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    public List<LivingEntity> cuboid(Instance instance, Vec origin, Vec direction, double width, double height, double length,
                                     int maxTargets, boolean requireLineOfSight) {
        Vec dir = direction.lengthSquared() <= EPSILON ? new Vec(0, 0, 1) : direction.normalize();
        Vec ref = Math.abs(dir.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
        Vec right = dir.cross(ref).normalize();
        Vec up = right.cross(dir).normalize();
        double halfWidth = width * 0.5;
        double halfHeight = height * 0.5;
        double searchRange = Math.hypot(length * 0.5, Math.hypot(halfWidth, halfHeight));
        return bodies(instance, origin.add(dir.mul(length * 0.5)), searchRange)
                .filter(body -> {
                    Vec offset = body.center.sub(origin);
                    double along = offset.dot(dir);
                    double lateral = Math.abs(offset.dot(right));
                    double vertical = Math.abs(offset.dot(up));
                    return along >= 0 && along <= length && lateral <= halfWidth && vertical <= halfHeight
                            && (!requireLineOfSight || visible(instance, origin, body.center));
                })
                .sorted(Comparator.comparingDouble((Body body) -> body.center.distanceSquared(origin))
                        .thenComparing(body -> body.entity.getUuid().toString()))
                .limit(maxTargets)
                .map(Body::entity)
                .toList();
    }

    /** Check one already selected body using the same range/LOS semantics as sphere(). */
    public boolean oneSphereTarget(Instance instance, LivingEntity target, Vec origin, double radius) {
        if (!canHit(instance, target)) return false;
        var body = body(target);
        return body.distanceSquared(origin) <= radius * radius && visible(instance, origin, body.center);
    }

    public static double rayDistance(LivingEntity entity, Vec origin, Vec direction, double range) {
        return rayDistance(body(entity), origin, direction, range, 0);
    }

    private static double rayDistance(Body body, Vec origin, Vec direction, double range, double padding) {
        Vec low = body.minimum.sub(padding).sub(origin);
        Vec high = body.maximum.add(padding).sub(origin);
        double[] entryExit = {0, range};
        if (clipAxis(entryExit, low.x(), high.x(), direction.x())
                && clipAxis(entryExit, low.y(), high.y(), direction.y())
                && clipAxis(entryExit, low.z(), high.z(), direction.z())) {
            return entryExit[0];
        }
        return Double.POSITIVE_INFINITY;
    }

    private static boolean clipAxis(double[] entryExit, double low, double high, double direction) {
        if (Math.abs(direction) <= EPSILON) return low <= 0 && high >= 0;
        double first = low / direction;
        double second = high / direction;
        entryExit[0] = Math.max(entryExit[0], Math.min(first, second));
        entryExit[1] = Math.min(entryExit[1], Math.max(first, second));
        return entryExit[0] <= entryExit[1];
    }

    public static BlockHit blockHit(Instance instance, Vec origin, Vec displacement) {
        if (displacement.lengthSquared() <= EPSILON) return null;
        var result = CollisionUtils.handlePhysics(
                instance, instance.getChunkAt(origin), RAY, origin.asPos(), displacement, null, true);
        if (!result.hasCollision()) return null;
        double fraction = Math.clamp(result.collisionFraction(), 0, 1);
        return new BlockHit(origin.add(displacement.mul(fraction)), origin.distance(result.newPosition()));
    }

    public static boolean visible(Instance instance, Vec from, Vec to) {
        BlockHit block = blockHit(instance, from, to.sub(from));
        return block == null || block.clearDistance >= from.distance(to) - EPSILON;
    }

    public static Vec center(LivingEntity entity) {
        return body(entity).center;
    }

    private Stream<Body> bodies(Instance instance, Vec origin, double range) {
        return instance.getNearbyEntities(origin, range + BODY_SEARCH_MARGIN).stream()
                .filter(entity -> canHit(instance, entity))
                .map(entity -> body((LivingEntity) entity));
    }

    private static Body body(LivingEntity entity) {
        Vec position = entity.getPosition().asVec();
        BoundingBox box = entity.getBoundingBox();
        Vec minimum = position.add(box.relativeStart());
        Vec maximum = position.add(box.relativeEnd());
        return new Body(entity, minimum, maximum, minimum.lerp(maximum, 0.5));
    }

    public record Hit(LivingEntity entity, double distance) {}
    public record BlockHit(Vec position, double clearDistance) {}
    private record Body(LivingEntity entity, Vec minimum, Vec maximum, Vec center) {
        public double distanceSquared(Vec origin) {
            double x = Math.clamp(origin.x(), minimum.x(), maximum.x());
            double y = Math.clamp(origin.y(), minimum.y(), maximum.y());
            double z = Math.clamp(origin.z(), minimum.z(), maximum.z());
            return origin.distanceSquared(x, y, z);
        }

    }
}
