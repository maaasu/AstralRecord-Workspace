package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.QuickShotProgram;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** 固定値で一発だけ発射し、通常矢の継承付与は共通の発動成立処理に任せる。 */
public final class CompiledQuickShotEffect {
    private CompiledQuickShotEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, QuickShotProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.values();
        SkillEffects.projectile(cast, plan.range(), plan.speed(), plan.padding(), Particle.CRIT, Particle.CRIT,
                (target, impact) -> cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage()), null);
        cast.sound(cast.eye(), "entity.arrow.shoot", plan.volume(), plan.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }
}
