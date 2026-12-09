package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import java.util.Set;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 着弾点と壁の手前の遮蔽判定点を区別し、範囲打撃を共通戦闘基盤へ渡す。 */
public final class CompiledBlastArrowEffect {
    private CompiledBlastArrowEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, BlastArrowProgram.DirectPlan plan) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        SkillEffects.projectile(cast, plan.range(), plan.speed(), plan.padding(), Particle.FLAME, Particle.EXPLOSION,
                (target, impact) -> detonate(cast, impact, impact, plan, false),
                (impact, inside) -> detonate(cast, impact, inside, plan, true));
        sound(cast, cast.eye(), "entity.arrow.shoot", plan.launch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void detonate(SkillEffects.Cast cast, Vec display, Vec center, BlastArrowProgram.DirectPlan plan,
                                 boolean wall) {
        var dedicated = wall ? cast.resources().showBlastArrowWallImpact(cast.player(), display) : Set.<Player>of();
        SkillVisuals.point(cast.instance(), display, Particle.EXPLOSION, dedicated);
        SkillVisuals.ring(cast.instance(), display, plan.explosion().radius(), plan.presentation().points(), Particle.FLAME);
        damage(cast, center, plan.explosion(), 1);
        sound(cast, display, "entity.arrow.hit", plan.impact());
        sound(cast, display, "entity.generic.explode", plan.presentation().blast());
    }

    /** 共通の通常矢が付与元の有効期限、所持者、支払いを判定した後に呼ぶ。 */
    public static void inherited(SkillEffects.Cast cast, Vec point, double multiplier, BlastArrowProgram.InheritedPlan plan) {
        if (!cast.present()) return;
        SkillVisuals.ring(cast.instance(), point, plan.explosion().radius(), plan.presentation().points(), Particle.FLAME);
        sound(cast, point, "entity.generic.explode", plan.presentation().blast());
        damage(cast, point, plan.explosion(), multiplier);
    }

    private static void damage(SkillEffects.Cast cast, Vec center, BlastArrowProgram.Explosion plan, double multiplier) {
        cast.targeting().radius(cast.instance(), center, plan.radius(), plan.maxTargets())
                .forEach(target -> cast.hit(target, RANGED, NONE, plan.damage() * multiplier));
    }

    private static void sound(SkillEffects.Cast cast, Vec point, String id, BlastArrowProgram.Sound sound) {
        cast.sound(point, id, sound.volume(), sound.pitch());
    }
}
