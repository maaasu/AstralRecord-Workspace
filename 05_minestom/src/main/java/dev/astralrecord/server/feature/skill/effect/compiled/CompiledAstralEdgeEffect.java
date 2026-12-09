package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.AstralEdgeProgram;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 扇の照準は発動時に固定し、追撃位置と命中可否は着弾時に共有戦闘処理で確認する。 */
public final class CompiledAstralEdgeEffect {
    private CompiledAstralEdgeEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, AstralEdgeProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var sweep = program.sweep();
        var thrust = program.thrust();
        var visited = new HashSet<UUID>();
        double[] radii = {sweep.innerRadius(), sweep.middleRadius(), sweep.outerRadius()};
        cast.repeat(sweep.frames(), frame -> {
            double start = sweep.halfAngle() - 2 * sweep.halfAngle() * frame / sweep.frames();
            double end = sweep.halfAngle() - 2 * sweep.halfAngle() * (frame + 1) / sweep.frames();
            for (double radius : radii) {
                SkillVisuals.arc(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                        radius * plan.reach() / sweep.referenceReach(), start, end, sweep.points(), Particle.CRIT);
            }
            var targets = cast.targeting().arc(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    plan.reach(), start, end, plan.maxTargets());
            for (var target : targets) {
                if (visited.size() >= plan.maxTargets()) break;
                if (!visited.add(target.getUuid())) continue;
                if (cast.hit(target, MELEE, NONE, plan.sweepDamage()))
                    cast.recoverEnergyRatio().accept(plan.energyRecoveryRatio());
                contactSound(cast, target, thrust);
                cast.later(thrust.delayTicks(), () -> thrust(cast, target, plan, thrust));
            }
        });
        cast.sound(cast.eye(), "entity.player.attack.sweep", sweep.startVolume(), sweep.startPitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void thrust(SkillEffects.Cast cast, LivingEntity target, AstralEdgeProgram.Tuning plan,
                               AstralEdgeProgram.Thrust cues) {
        if (!cast.targeting().canHit(cast.instance(), target)) return;
        var eye = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        var impact = SkillTargeting.center(target);
        SkillVisuals.line(cast.instance(), eye, impact, cues.spacing(), Particle.SWEEP_ATTACK);
        if (cast.hit(target, MELEE, NONE, plan.thrustDamage()))
            cast.recoverEnergyRatio().accept(plan.energyRecoveryRatio());
        cast.sound(impact, "entity.player.attack.crit", cues.contactVolume(), cues.contactPitch());
    }

    private static void contactSound(SkillEffects.Cast cast, LivingEntity target, AstralEdgeProgram.Thrust cues) {
        cast.sound(SkillTargeting.center(target), "entity.player.attack.crit", cues.contactVolume(), cues.contactPitch());
    }
}
