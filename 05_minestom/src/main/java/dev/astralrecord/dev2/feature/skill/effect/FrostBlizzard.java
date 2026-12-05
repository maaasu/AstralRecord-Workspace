package dev.astralrecord.dev2.feature.skill.effect;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

/** 前進して壁前で止まる氷の竜巻。表示と命中は同じ中心を使う。 */
final class FrostBlizzard {
    private static final double SPAWN_DISTANCE = 2;
    private static final double CLEARANCE = 0.55;
    private static final int DISPLAY_COUNT = 7;
    private final SkillEffects.Cast cast;
    private final List<Entity> displays = new ArrayList<>(DISPLAY_COUNT);
    private final double ratio;
    private final double radius;
    private final double height;
    private final double speed;
    private final double orbit;
    private final double inward;
    private final double vertical;
    private final int maxTargets;
    private final int damageInterval;
    private Vec center;
    private boolean stopped;

    private FrostBlizzard(SkillEffects.Cast cast) {
        this.cast = cast;
        ratio = cast.positive("damageRatio", 0.24);
        radius = cast.positive("radius", 5.25);
        height = cast.positive("height", 2.5);
        speed = cast.positive("movementSpeed", 0.18);
        orbit = cast.positive("orbitVelocity", 0.16);
        inward = cast.nonnegative("inwardVelocity", 0.08);
        vertical = cast.nonnegative("verticalVelocity", 0.04);
        maxTargets = cast.positiveInt("maxTargets", 8);
        damageInterval = cast.positiveInt("damageIntervalTicks", 10);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(SPAWN_DISTANCE + CLEARANCE));
        double distance = wall == null ? SPAWN_DISTANCE : Math.max(0.30, cast.eye().distance(wall.position()) - CLEARANCE);
        center = cast.eye().add(cast.forward().mul(distance));
        stopped = wall != null;
    }

    static boolean cast(SkillEffects.Cast cast) {
        var blizzard = new FrostBlizzard(cast);
        try {
            blizzard.spawnDisplays();
            cast.sound(blizzard.center, "block.glass.break", 0.8f, 0.65f);
            int duration = cast.positiveInt("durationTicks", 200);
            cast.repeat(duration, 1, blizzard::advance, blizzard::destroy);
        } catch (RuntimeException | Error failure) {
            blizzard.destroy();
            throw failure;
        }
        return true;
    }

    private void advance(int tick) {
        if (!stopped) {
            var wall = SkillTargeting.blockHit(cast.instance(), center, cast.forward().mul(speed + CLEARANCE));
            double step = wall == null ? speed : Math.clamp(center.distance(wall.position()) - CLEARANCE, 0, speed);
            center = center.add(cast.forward().mul(step));
            stopped = wall != null;
        }
        updateDisplays(tick);
        if ((tick & 1) == 0) drawSpiral(tick);
        if (tick % 4 == 0) SkillVisuals.ring(cast.instance(), center.add(0, -0.85, 0), radius, 16, Particle.SNOWFLAKE);

        boolean damageTick = tick % damageInterval == 0;
        if (!damageTick && tick % 4 != 0) return;
        for (var target : cast.targeting().radius(cast.instance(), center, radius, height, maxTargets, true)) {
            SkillMovement.applyMobVelocity(cast, target, vortex(target.getPosition().asVec()));
            if (damageTick) cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.ICE, ratio);
        }
    }

    private Vec vortex(Vec point) {
        Vec outward = point.sub(center).withY(0);
        if (outward.lengthSquared() <= 1.0e-8) outward = cast.forward().withY(0);
        if (outward.lengthSquared() <= 1.0e-8) outward = new Vec(0, 0, 1);
        outward = outward.normalize();
        Vec tangent = new Vec(-outward.z(), 0, outward.x());
        return tangent.mul(orbit).sub(outward.mul(inward)).withY(vertical);
    }

    private void drawSpiral(int tick) {
        for (int index = 0; index <= 16; index++) {
            double fraction = index / 16.0;
            double angle = tick * 0.30 + fraction * 35 * Math.PI * 0.24;
            double radius = 0.30 + fraction * 1.25;
            SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, -0.85 + fraction * 2.35,
                    Math.sin(angle) * radius), Particle.SNOWFLAKE);
        }
    }

    private void spawnDisplays() {
        if (!cast.instance().isChunkLoaded(center)) return;
        for (int index = 0; index < DISPLAY_COUNT; index++) {
            var entity = new Entity(EntityType.BLOCK_DISPLAY);
            entity.setNoGravity(true);
            entity.setHasPhysics(false);
            var display = (BlockDisplayMeta) entity.getEntityMeta();
            display.setBlockState(Block.PACKED_ICE);
            display.setPosRotInterpolationDuration(1);
            display.setTransformationInterpolationDuration(2);
            double fraction = (index + 0.5) / DISPLAY_COUNT;
            double scale = 0.18 + fraction * 0.12;
            display.setScale(new Vec(scale));
            display.setTranslation(new Vec(-scale / 2));
            displays.add(entity);
            entity.setInstance(cast.instance(), center.asPos());
        }
        updateDisplays(0);
    }

    private void updateDisplays(int tick) {
        for (int index = 0; index < displays.size(); index++) {
            var entity = displays.get(index);
            if (entity.isRemoved() || entity.getInstance() == null) continue;
            double fraction = (index + 0.5) / DISPLAY_COUNT;
            double angle = tick * 0.32 + index * Math.PI * 0.72;
            double radius = 0.24 + fraction * 1.05;
            Vec position = center.add(Math.cos(angle) * radius, -0.75 + fraction * 2.10, Math.sin(angle) * radius);
            if (!cast.instance().isChunkLoaded(position)) continue;
            ((BlockDisplayMeta) entity.getEntityMeta()).setLeftRotation(new float[]{
                    0, (float) Math.sin(angle / 2), 0, (float) Math.cos(angle / 2)});
            entity.teleport(position.asPos());
        }
    }

    private void destroy() {
        for (var display : displays) display.remove();
        displays.clear();
    }
}
