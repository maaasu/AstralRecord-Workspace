package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ArcaneOverloadProgram;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.WizardMigrationSpells;

/** 検証用。発動直前のMPと座標を固定し、効果と消費は既存の境界が所有する。 */
public final class CompiledArcaneOverloadEffect {
    private CompiledArcaneOverloadEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ArcaneOverloadProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        boolean empowered = plan.empowered(cast.manaRatio());
        double ratio = plan.appliedRatio(empowered);
        var center = WizardMigrationSpells.groundTarget(cast, plan.range());
        var blast = program.blast();
        SkillVisuals.point(cast.instance(), center.add(0, blast.height(), 0), Particle.EXPLOSION);
        cast.sound(center, "block.amethyst_block.resonate", blast.volume(),
                empowered ? blast.empoweredPitch() : blast.normalPitch());
        cast.targeting().sphere(cast.instance(), center, plan.radius(), plan.limit()).forEach(target ->
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio));

        var waves = program.waves();
        cast.repeat(waves.frames(), waves.interval(), frame -> {
            double wave = plan.radius() * (frame + 1) / waves.frames();
            SkillVisuals.ring(cast.instance(), center, wave, waves.primaryPoints(), empowered ? Particle.END_ROD : Particle.ENCHANT);
            SkillVisuals.ring(cast.instance(), center.add(0, waves.secondaryHeight(), 0), wave * waves.secondaryScale(),
                    waves.secondaryPoints(), Particle.ENCHANTED_HIT);
        });
        return SkillEffects.Execution.ACCEPTED;
    }
}
