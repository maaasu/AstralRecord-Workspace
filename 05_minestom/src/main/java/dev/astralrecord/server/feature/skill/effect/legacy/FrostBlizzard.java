package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.scripting.program.FrostBlizzardProgram;
import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 前進して壁前で止まる氷の竜巻。表示と命中は同じ中心を使う。 */
public final class FrostBlizzard {
    private final SkillEffects.Cast cast;
    private final FrostBlizzardProgram.Plan plan;
    private final List<Entity> displays;
    private Vec center;
    private boolean stopped;

    private FrostBlizzard(SkillEffects.Cast cast, FrostBlizzardProgram.Plan plan) {
        this.cast = cast;
        this.plan = plan;
        var pattern = plan.pattern();
        displays = new ArrayList<>(pattern.displays());
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(),
                cast.forward().mul(pattern.startDistance() + pattern.clearance()));
        double distance = wall == null ? pattern.startDistance()
                : Math.max(pattern.minSpawnDistance(), cast.eye().distance(wall.position()) - pattern.clearance());
        center = cast.eye().add(cast.forward().mul(distance));
        stopped = wall != null;
    }

    public static boolean cast(SkillEffects.Cast cast, FrostBlizzardProgram.Plan plan) {
        var blizzard = new FrostBlizzard(cast, plan);
        try {
            blizzard.spawnDisplays();
            cast.sound(blizzard.center, "block.glass.break", plan.sound().volume(), plan.sound().pitch());
            cast.repeat(plan.duration(), 1, blizzard::advance, blizzard::destroy);
        } catch (RuntimeException | Error failure) {
            blizzard.destroy();
            throw failure;
        }
        return true;
    }

    private void advance(int tick) {
        var pattern = plan.pattern();
        if (!stopped) {
            var wall = SkillTargeting.blockHit(cast.instance(), center, cast.forward().mul(plan.speed() + pattern.clearance()));
            double step = wall == null ? plan.speed()
                    : Math.clamp(center.distance(wall.position()) - pattern.clearance(), 0, plan.speed());
            center = center.add(cast.forward().mul(step));
            stopped = wall != null;
        }
        updateDisplays(tick);
        if (tick % pattern.spiralEvery() == 0) drawSpiral(tick);
        boolean motionTick = tick % pattern.motionEvery() == 0;
        if (motionTick) SkillVisuals.ring(cast.instance(), center.add(0, pattern.floorOffset(), 0),
                plan.radius(), pattern.ringPoints(), Particle.SNOWFLAKE);

        boolean damageTick = tick % plan.damageInterval() == 0;
        if (!damageTick && !motionTick) return;
        for (var target : cast.targeting().radius(cast.instance(), center, plan.radius(), plan.height(), plan.limit(), true)) {
            SkillMovement.applyMobVelocity(cast, target, vortex(target.getPosition().asVec()));
            if (damageTick) cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.ICE, plan.damage());
        }
    }

    private Vec vortex(Vec point) {
        Vec outward = point.sub(center).withY(0);
        if (outward.lengthSquared() <= 1.0e-8) outward = cast.forward().withY(0);
        if (outward.lengthSquared() <= 1.0e-8) outward = new Vec(0, 0, 1);
        outward = outward.normalize();
        Vec tangent = new Vec(-outward.z(), 0, outward.x());
        return tangent.mul(plan.orbit()).sub(outward.mul(plan.inward())).withY(plan.vertical());
    }

    private void drawSpiral(int tick) {
        for (int index = 0; index <= 16; index++) {
            double fraction = index / 16.0;
            double angle = tick * 0.30 + fraction * 35 * Math.PI * 0.24;
            double radius = 0.30 + fraction * 1.25;
            SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, plan.pattern().floorOffset() + fraction * 2.35,
                    Math.sin(angle) * radius), Particle.SNOWFLAKE);
        }
    }

    private void spawnDisplays() {
        if (!cast.instance().isChunkLoaded(center)) return;
        for (int index = 0; index < plan.pattern().displays(); index++) {
            var entity = new Entity(EntityType.BLOCK_DISPLAY);
            entity.setNoGravity(true);
            entity.setHasPhysics(false);
            var display = (BlockDisplayMeta) entity.getEntityMeta();
            display.setBlockState(Block.PACKED_ICE);
            display.setPosRotInterpolationDuration(1);
            display.setTransformationInterpolationDuration(2);
            double fraction = (index + 0.5) / plan.pattern().displays();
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
            double fraction = (index + 0.5) / plan.pattern().displays();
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
