package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import io.github.maaasu.astralRecord.feature.combat.model.AttackType;
import io.github.maaasu.astralRecord.feature.mob.model.MobSkillTiming;
import io.github.maaasu.astralRecord.feature.mob.skill.MobSkillContext;
import io.github.maaasu.astralRecord.feature.mob.skill.MobSkillExecutor;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** ボスの近くに安全な足場を残し、二つの輪の間だけ棘を芽吹かせます。 */
public final class MossZombieBriarRingMobSkillExecutor implements MobSkillExecutor {
    public static final String SKILL_ID = "mob_moss_zombie_briar_ring";
    static final double INNER = 2.8D;
    static final double OUTER = 7.0D;
    private static final long WARNING_TICKS = 30L;
    private static final MossZombieEscapeRoutes.Ring STANDARD = new MossZombieEscapeRoutes.Ring(INNER, OUTER);
    private final MossZombieSkillSupport support;

    /** @param support 固定予告と範囲攻撃の実行先 */
    public MossZombieBriarRingMobSkillExecutor(@NotNull MossZombieSkillSupport support) {
        this.support = support;
    }

    @Override public @NotNull String id() { return SKILL_ID; }
    @Override public @NotNull String displayName() { return "墓守の棘輪"; }
    @Override public @NotNull MobSkillTiming defaultTiming() { return new MobSkillTiming(OUTER, 155L, 0L); }

    @Override
    public boolean cast(@NotNull MobSkillContext context) {
        Entity entity = support.startingCaster(context);
        if (entity == null) {
            return false;
        }
        Location center = entity.getLocation();
        if (!inRing(center, context.target().getLocation()) || !MossZombieSkillSupport.hasClearPath(center, context.target())) {
            return false;
        }
        var ring = support.fitRing(context, center, WARNING_TICKS, STANDARD);
        if (ring == null) return support.deferUnsafe(context);
        List<Location> points = new ArrayList<>(144);
        MossZombieSkillSupport.ring(center, ring.inner(), 36, points);
        MossZombieSkillSupport.ring(center, ring.outer(), 72, points);
        double middle = (ring.inner() + ring.outer()) / 2;
        MossZombieSkillSupport.ring(center, middle, 36, points);
        List<MossZombieMotion.Effect> edges = List.of(
                MossZombieMotion.Effect.circle(MossZombieMotion.EffectStyle.RING, center, ring.inner(), 0.75D),
                MossZombieMotion.Effect.circle(MossZombieMotion.EffectStyle.RING, center, ring.outer(), 0.75D));
        List<MossZombieMotion.Effect> spikes = new ArrayList<>(12);
        for (int i = 0; i < 12; i++) {
            Location at = MossZombieSkillSupport.offset(center, 2 * Math.PI * i / 12, middle);
            spikes.add(MossZombieMotion.Effect.circle(MossZombieMotion.EffectStyle.SPIKES, at, 1.1D * ring.outer() / OUTER, 1.0D));
        }
        center.getWorld().playSound(center, Sound.BLOCK_AZALEA_LEAVES_BREAK, 1.2F, 0.6F);
        support.warnThenImpact(context, center, points, WARNING_TICKS, MossZombieMotion.Pose.ROAR, MossZombieMotion.Pose.NONE,
                SharedParticleDefinitions.MOB_MOSS_ZOMBIE_WARNING, edges, spikes, () -> {
                    support.particles().spawnForNearbyViewers(center, points, SharedParticleDefinitions.MOB_MOSS_ZOMBIE_IMPACT);
                    center.getWorld().playSound(center, Sound.BLOCK_MOSS_BREAK, 1.1F, 0.6F);
                    support.hitArea(context.mob(), center, ring.outer(), point -> ring.contains(center, point),
                            AttackType.MELEE, 0.6D, 0.0D);
                });
        return true;
    }

    /** 予告した二重円の間にいる対象へ命中します。 */
    static boolean inRing(Location center, Location point) {
        return STANDARD.contains(center, point);
    }
}
