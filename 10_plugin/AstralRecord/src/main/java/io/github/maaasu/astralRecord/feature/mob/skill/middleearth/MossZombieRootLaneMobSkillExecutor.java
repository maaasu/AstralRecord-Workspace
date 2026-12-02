package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import io.github.maaasu.astralRecord.feature.combat.model.AttackType;
import io.github.maaasu.astralRecord.feature.mob.model.MobSkillTiming;
import io.github.maaasu.astralRecord.feature.mob.skill.MobSkillContext;
import io.github.maaasu.astralRecord.feature.mob.skill.MobSkillExecutor;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** 墓守から標的へ一直線に根を走らせます。開始時に向きを固定し、左右への回避を促します。 */
public final class MossZombieRootLaneMobSkillExecutor implements MobSkillExecutor {
    public static final String SKILL_ID = "mob_moss_zombie_root_lane";
    static final double LENGTH = 14.0D;
    static final double HALF_WIDTH = 1.2D;
    private static final long WARNING_TICKS = 25L;
    private final MossZombieSkillSupport support;

    /** @param support 固定予告と範囲攻撃の実行先 */
    public MossZombieRootLaneMobSkillExecutor(@NotNull MossZombieSkillSupport support) {
        this.support = support;
    }

    @Override public @NotNull String id() { return SKILL_ID; }
    @Override public @NotNull String displayName() { return "這い根の地割れ"; }
    @Override public @NotNull MobSkillTiming defaultTiming() { return new MobSkillTiming(LENGTH, 125L, 0L); }

    @Override
    public boolean cast(@NotNull MobSkillContext context) {
        Entity entity = support.startingCaster(context);
        if (entity == null || !MossZombieSkillSupport.hasClearPath(entity.getLocation(), context.target())) {
            return false;
        }
        Location center = entity.getLocation();
        Vector forward = context.target().getLocation().toVector().subtract(center.toVector()).setY(0);
        if (forward.lengthSquared() < 0.01D) {
            return false;
        }
        forward.normalize();
        Location from = center.clone().add(0, 0.5D, 0);
        var obstruction = from.getWorld().rayTraceBlocks(from, forward, LENGTH, FluidCollisionMode.NEVER, true);
        double length = obstruction == null ? LENGTH : obstruction.getHitPosition().distance(from.toVector());
        if (length < 1.0D) {
            return false;
        }
        if (!support.canTelegraph(context, center, WARNING_TICKS, point -> inLane(center, forward, length, point))) {
            return support.deferUnsafe(context);
        }
        MossZombieSkillSupport.faceAttack(entity, center, forward);
        Vector side = new Vector(-forward.getZ(), 0, forward.getX()).multiply(HALF_WIDTH);
        Location end = center.clone().add(forward.clone().multiply(length));
        List<Location> points = new ArrayList<>();
        List<MossZombieMotion.Effect> spikes = new ArrayList<>();
        int steps = (int) Math.ceil(length * 2);
        for (int i = 0; i <= steps; i++) {
            Location point = center.clone().add(forward.clone().multiply(length * i / steps));
            points.add(point.clone().add(side).add(0, 0.1D, 0));
            points.add(point.clone().subtract(side).add(0, 0.1D, 0));
            if (i % 4 == 2) {
                spikes.add(MossZombieMotion.Effect.circle(MossZombieMotion.EffectStyle.SPIKES, point, HALF_WIDTH, 1.0D));
            }
        }
        for (int i = -1; i <= 1; i++) {
            Vector offset = side.clone().multiply(i * 0.5D);
            points.add(center.clone().add(offset).add(0, 0.1D, 0));
            points.add(end.clone().add(offset).add(0, 0.1D, 0));
        }
        List<MossZombieMotion.Effect> edges = List.of(
                MossZombieMotion.Effect.segment(MossZombieMotion.EffectStyle.VINE,
                        center.clone().add(side), end.clone().add(side), 0.35D, 1.0D),
                MossZombieMotion.Effect.segment(MossZombieMotion.EffectStyle.VINE,
                        center.clone().subtract(side), end.clone().subtract(side), 0.35D, 1.0D));
        center.getWorld().playSound(center, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.1F, 0.65F);
        support.warnThenImpact(context, center, points, WARNING_TICKS, MossZombieMotion.Pose.RAISE, MossZombieMotion.Pose.SLAM,
                SharedParticleDefinitions.MOB_MOSS_ZOMBIE_WARNING, edges, spikes, () -> {
                    support.particles().spawnForNearbyViewers(center, points, SharedParticleDefinitions.MOB_MOSS_ZOMBIE_IMPACT);
                    center.getWorld().playSound(center, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 0.9F, 0.7F);
                    support.hitArea(context.mob(), center, Math.hypot(length, HALF_WIDTH),
                            point -> inLane(center, forward, length, point), AttackType.MELEE, 0.55D, 0.0D);
                });
        return true;
    }

    /** 予告した左右の縁と始点・終点で囲まれた長方形の内側だけに命中します。 */
    static boolean inLane(Location center, Vector forward, double length, Location point) {
        double x = point.getX() - center.getX();
        double z = point.getZ() - center.getZ();
        double along = x * forward.getX() + z * forward.getZ();
        double across = z * forward.getX() - x * forward.getZ();
        return along >= 0 && along <= length && Math.abs(across) <= HALF_WIDTH;
    }
}
