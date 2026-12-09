package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.CrimsonDriveProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillConditions.Type.BURNING;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.FIRE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 安全移動と命中・近接紋は共用し、演出と討伐時の発動結果を固有計画から作る。 */
public final class CompiledCrimsonDriveEffect {
    private CompiledCrimsonDriveEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, CrimsonDriveProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var tune = program.resolve(cast.params());
        var cues = program.cues();
        var from = cast.feet().add(0, cues.groundLift(), 0);
        var landing = SkillMovement.dash(cast, tune.range());
        if (landing == null) return SkillEffects.Execution.FAILED;
        var to = landing.add(0, cues.groundLift(), 0);
        var line = to.sub(from);
        var direction = line.normalize();
        boolean killed = false;
        for (var contact : cast.targeting().line(cast.instance(), from, direction, line.length(), tune.hitRadius(), true)
                .limit(tune.maxTargets()).toList()) {
            var target = contact.entity();
            var hit = cast.strike(target, MELEE, FIRE, tune.damageRatio());
            if (hit.damaged()) cast.condition(target, BURNING, tune.conditionChance(), tune.conditionTicks(), 1d, MELEE);
            killed |= hit.killed();
        }
        SkillVisuals.line(cast.instance(), from, to, cues.lineSpacing(), Particle.FLAME);
        slash(cast, to, direction, cues);
        if (!killed) return SkillEffects.Execution.ACCEPTED;
        cast.sound(to, "block.amethyst_block.chime", cues.killVolume(), cues.killPitch());
        SkillVisuals.ring(cast.instance(), to, cues.killRingRadius(), cues.killRingPoints(), Particle.END_ROD);
        return new SkillEffects.Execution(true, cues.killCooldownTicks());
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, CrimsonDriveProgram.Cues cues) {
        var horizontal = direction.withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i = 0; i <= cues.slashSteps(); i++) {
            double step = i / (double) cues.slashSteps();
            var arm = horizontal.rotateAroundY(Math.toRadians(-cues.slashHalfAngle() + 2 * cues.slashHalfAngle() * step))
                    .mul(cues.slashRadius());
            double y = (step - 0.5) * cues.slashHeight();
            SkillVisuals.point(cast.instance(), center.add(arm).add(0, y, 0), Particle.FLAME);
        }
    }
}
