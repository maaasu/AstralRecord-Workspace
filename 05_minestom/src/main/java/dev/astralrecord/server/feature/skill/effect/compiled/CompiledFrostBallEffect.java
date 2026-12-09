package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FrostBallProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 隔離候補。照準・地形・プリズム・対象・状態付与は従来のゲーム側サービスを通す。 */
public final class CompiledFrostBallEffect {
    private CompiledFrostBallEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FrostBallProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                Particle.SNOWFLAKE, Particle.SNOWFLAKE, SkillDamage.Element.ICE);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> splash(cast, impact, impact, plan, program),
                (impact, safe) -> splash(cast, impact, safe, plan, program));
        cast.sound(cast.eye(), "block.glass.break", program.launch().volume(), program.launch().pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void splash(SkillEffects.Cast cast, Vec display, Vec center, FrostBallProgram.Resolved plan,
                               FrostBallProgram program) {
        SkillVisuals.point(cast.instance(), display, Particle.SNOWFLAKE);
        SkillVisuals.ring(cast.instance(), display, plan.radius(), program.ringPoints(), Particle.SNOWFLAKE);
        cast.sound(display, "block.glass.break", program.impact().volume(), program.impact().pitch());
        for (var target : cast.targeting().radius(cast.instance(), center, plan.radius(), plan.maxTargets())) {
            if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.ICE, plan.ratio()))
                cast.frostBallFreeze(target, plan.chance(), plan.duration());
        }
    }
}
