package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

/** 拡散する螺旋と地形を跳ねる雷弾の衝突判定。衝突後の残り時間も同じtick内で進める。 */
public final class MagicSparks {
    private static final double EPSILON = 1.0e-8;
    private static final BoundingBox RAY = new BoundingBox(Vec.ZERO, Vec.ZERO);
    private static final double GRAVITY = 0.04;
    private static final double SURFACE_OFFSET = 0.05;
    private static final int MAX_REFLECTIONS = 4;
    private static final int SPARKING_HIT_INTERVAL = 10;

    private MagicSparks() {}

    public static boolean sparking(SkillEffects.Cast cast) {
        double range = cast.positive("range", 32);
        double speed = cast.positive("projectileSpeed", 2.45);
        double padding = cast.positive("projectileHitRadius", 1.60);
        SkillEffects.projectile(cast, range, speed, padding, Particle.ELECTRIC_SPARK, Particle.ELECTRIC_SPARK,
                (target, impact) -> startSpiral(cast, impact, padding),
                (impact, safe) -> startSpiral(cast, safe, padding));
        return true;
    }

    private static void startSpiral(SkillEffects.Cast cast, Vec origin, double padding) {
        double ratio = cast.positive("damageRatio", 1.2);
        double grow = cast.positive("spiralRadiusGrowth", 0.14);
        double radians = Math.toRadians(cast.positive("spiralDegreesPerTick", 3));
        double chance = cast.nonnegative("shockChance", 25);
        int shockDuration = cast.positiveInt("shockDurationTicks", 100);
        int duration = cast.positiveInt("durationTicks", 50);
        int count = cast.positiveInt("projectileCount", 5);
        double yaw = Math.toRadians(cast.player().getPosition().yaw());
        List<Spiral> sparks = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            double angle = yaw + Math.PI * 2 * index / count;
            sparks.add(new Spiral(origin, new Vec(-Math.sin(angle), 0, Math.cos(angle)),
                    new Vec(-Math.cos(angle), 0, -Math.sin(angle))));
        }
        Map<UUID, Integer> hitTicks = new HashMap<>();
        SkillVisuals.point(cast.instance(), origin, Particle.ELECTRIC_SPARK);
        cast.sound(origin, "entity.lightning_bolt.thunder", 0.35f, 1.75f);
        cast.repeat(duration, frame -> {
            for (var spark : sparks) {
                double remaining = spark.advance(grow, radians);
                var seen = new HashSet<UUID>();
                int reflections = 0;
                while (remaining > EPSILON && reflections < MAX_REFLECTIONS) {
                    var surface = surface(cast.instance(), spark.position, spark.direction.mul(remaining));
                    double distance = surface == null ? remaining : surface.distance;
                    var target = cast.targeting().line(cast.instance(), spark.position, spark.direction, distance,
                                    padding, surface != null)
                            .filter(contact -> !seen.contains(contact.entity().getUuid())).findFirst().orElse(null);
                    if (target != null) {
                        UUID id = target.entity().getUuid();
                        seen.add(id);
                        Vec impact = spark.position.add(spark.direction.mul(target.distance()));
                        SkillVisuals.line(cast.instance(), spark.position, impact, 0.32, Particle.ELECTRIC_SPARK);
                        Integer previous = hitTicks.get(id);
                        if (previous == null || frame - previous >= SPARKING_HIT_INTERVAL) {
                            hitTicks.put(id, frame);
                            lightning(cast, target.entity(), ratio, chance, shockDuration);
                            SkillVisuals.point(cast.instance(), impact, Particle.ELECTRIC_SPARK);
                            cast.sound(impact, "entity.lightning_bolt.impact", 0.55f, 1.45f);
                        }
                        double advance = Math.min(remaining, Math.max(EPSILON, target.distance() + EPSILON));
                        spark.position = spark.position.add(spark.direction.mul(advance));
                        remaining -= advance;
                    } else if (surface == null) {
                        Vec next = spark.position.add(spark.direction.mul(remaining));
                        SkillVisuals.line(cast.instance(), spark.position, next, 0.32, Particle.ELECTRIC_SPARK);
                        spark.position = next;
                        remaining = 0;
                    } else {
                        Vec visible = spark.position.add(spark.direction.mul(Math.max(0, distance - SURFACE_OFFSET)));
                        SkillVisuals.line(cast.instance(), spark.position, visible, 0.32, Particle.ELECTRIC_SPARK);
                        spark.reflect(surface.normal);
                        double clearance = Math.min(SURFACE_OFFSET, Math.max(0, remaining - distance));
                        spark.position = surface.position.add(spark.direction.mul(clearance));
                        remaining -= distance + clearance;
                        reflections++;
                    }
                }
            }
        });
    }

    public static boolean emulateSpark(SkillEffects.Cast cast) {
        Vec horizontal = cast.forward().withY(0);
        if (horizontal.lengthSquared() <= EPSILON) horizontal = cast.player().getPosition().withPitch(0).direction();
        horizontal = horizontal.normalize();
        Vec origin = cast.eye().add(horizontal.mul(0.35));
        double ratio = cast.positive("damageRatio", 0.75);
        int count = cast.positiveInt("projectileCount", 1);
        int maximumHits = cast.positiveInt("maxHitsPerTarget", 4);
        int duration = cast.positiveInt("durationTicks", 30);
        double speed = cast.positive("projectileSpeedPerSecond", 15) / 20;
        double padding = cast.positive("projectileHitRadius", 0.35);
        double bounce = Math.sqrt(2 * GRAVITY * Math.max(0, cast.positive("bounceHeight", 1.3) - SURFACE_OFFSET));
        double angle = cast.positive("spreadAngle", 30);
        double chance = cast.nonnegative("shockChance", 12);
        int shocked = cast.positiveInt("shockDurationTicks", 100);
        var displays = new MagicDisplays(cast.instance());
        List<Bounce> sparks = new ArrayList<>(count);
        try {
            for (int index = 0; index < count; index++) {
                double spread = count == 1 ? 0 : Math.toRadians(-angle / 2 + angle * index / (count - 1));
                Entity visual = displays.add(origin, Block.PURPLE_STAINED_GLASS, new Vec(0.24), 0, 0.4);
                sparks.add(new Bounce(origin, horizontal.rotateAroundY(spread), visual));
            }
            Map<UUID, Integer> attempts = new HashMap<>();
            cast.repeat(duration, 1, frame -> sparks.removeIf(spark -> {
                boolean done = advanceBounce(cast, spark, speed, padding, bounce, ratio, maximumHits, attempts, chance, shocked);
                if (done) {
                    if (spark.display != null) spark.display.remove();
                } else {
                    displays.update(spark.display, spark.position, frame * 0.25, 0.40);
                    if ((frame & 1) == 0) SkillVisuals.point(cast.instance(), spark.position, Particle.ELECTRIC_SPARK);
                }
                return done;
            }), displays::close);
        } catch (RuntimeException | Error failure) {
            displays.close();
            throw failure;
        }
        return true;
    }

    private static boolean advanceBounce(SkillEffects.Cast cast, Bounce spark, double speed, double padding,
                                         double bounce, double ratio, int limit, Map<UUID, Integer> attempts,
                                         double chance, int duration) {
        double remaining = 1;
        for (int reflection = 0; reflection < MAX_REFLECTIONS && remaining > EPSILON; reflection++) {
            Vec step = spark.horizontal.mul(speed * remaining)
                    .withY(spark.verticalSpeed * remaining - 0.5 * GRAVITY * remaining * remaining);
            double distance = step.length();
            if (distance <= EPSILON) break;
            Vec direction = step.mul(1 / distance);
            var surface = surface(cast.instance(), spark.position, step);
            double clear = surface == null ? distance : surface.distance;
            var target = cast.targeting().firstHit(cast.instance(), spark.position, direction, clear,
                    padding, surface != null);
            if (target != null) {
                UUID id = target.entity().getUuid();
                int previous = attempts.getOrDefault(id, 0);
                if (previous < limit) {
                    attempts.put(id, previous + 1);
                    lightning(cast, target.entity(), ratio, chance, duration);
                }
                Vec impact = spark.position.add(direction.mul(target.distance()));
                SkillVisuals.point(cast.instance(), impact, Particle.ELECTRIC_SPARK);
                return true;
            }
            if (surface == null) {
                spark.position = spark.position.add(step);
                spark.verticalSpeed -= GRAVITY * remaining;
                break;
            }
            double elapsed = remaining * Math.clamp(clear / distance, 0, 1);
            spark.verticalSpeed -= GRAVITY * elapsed;
            spark.position = surface.position.add(surface.normal.mul(SURFACE_OFFSET));
            if (surface.normal.y() > 0.5) spark.verticalSpeed = bounce;
            else if (surface.normal.y() < -0.5) spark.verticalSpeed = -Math.abs(spark.verticalSpeed);
            else spark.horizontal = reflect(spark.horizontal, surface.normal.withY(0).normalize());
            remaining -= elapsed;
        }
        return false;
    }

    private static void lightning(SkillEffects.Cast cast, net.minestom.server.entity.LivingEntity target,
                                  double ratio, double chance, int duration) {
        if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING, ratio)) {
            cast.condition(target, SkillConditions.Type.SHOCKED, chance, duration, 1);
        }
    }

    public static Surface surface(Instance instance, Vec start, Vec step) {
        var collision = CollisionUtils.handlePhysics(instance, instance.getChunkAt(start), RAY,
                start.asPos(), step, null, true);
        if (!collision.hasCollision()) return null;
        double distance = Math.clamp(collision.collisionFraction(), 0, 1) * step.length();
        Vec worldNormal = new Vec(collision.collisionX() ? -Math.signum(step.x()) : 0,
                collision.collisionY() ? -Math.signum(step.y()) : 0,
                collision.collisionZ() ? -Math.signum(step.z()) : 0);
        Vec normal = worldNormal.isZero() ? step.normalize().neg() : worldNormal.normalize();
        return new Surface(start.add(step.normalize().mul(distance)), normal, distance);
    }

    private static Vec reflect(Vec direction, Vec normal) {
        return direction.sub(normal.mul(2 * direction.dot(normal))).normalize();
    }

    public record Surface(Vec position, Vec normal, double distance) {}

    private static final class Spiral {
        public Vec position;
        public Vec direction;
        public Vec radial;
        public Vec tangent;
        public double radius;
        public double angle;

        public Spiral(Vec position, Vec radial, Vec tangent) {
            this.position = position;
            direction = radial;
            this.radial = radial;
            this.tangent = tangent;
        }

        public double advance(double growth, double rotation) {
            double oldRadial = radius * Math.cos(angle);
            double oldTangent = radius * Math.sin(angle);
            radius += growth;
            angle += rotation;
            Vec motion = radial.mul(radius * Math.cos(angle) - oldRadial)
                    .add(tangent.mul(radius * Math.sin(angle) - oldTangent));
            if (motion.lengthSquared() > EPSILON * EPSILON) direction = motion.normalize();
            return motion.length();
        }

        public void reflect(Vec normal) {
            direction = MagicSparks.reflect(direction, normal);
            radial = MagicSparks.reflect(radial, normal);
            tangent = MagicSparks.reflect(tangent, normal);
        }
    }

    private static final class Bounce {
        public Vec position;
        public Vec horizontal;
        public double verticalSpeed;
        public final Entity display;

        public Bounce(Vec position, Vec horizontal, Entity display) {
            this.position = position;
            this.horizontal = horizontal;
            this.display = display;
        }
    }
}
