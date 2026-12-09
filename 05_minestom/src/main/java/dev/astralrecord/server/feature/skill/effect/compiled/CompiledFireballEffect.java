package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FireballProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 検証用接続。既存の単発弾と敵対対象の判定を使い、発射時点の設定だけを保持する。 */
public final class CompiledFireballEffect {
    private CompiledFireballEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FireballProgram program) {
        return execute(cast, program, false);
    }

    /** prismTagged はゲストやシジルでなく、受付時点のスキル定義だけから渡す。 */
    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FireballProgram program, boolean prismTagged) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var launch = program.launch();
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(), Particle.FLAME,
                Particle.FLAME, prismTagged ? SkillDamage.Element.FIRE : null);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> splash(cast, impact, impact, plan, program),
                (impact, visible) -> splash(cast, impact, visible, plan, program));
        cast.sound(cast.eye(), "entity.blaze.shoot", launch.volume(), launch.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void splash(SkillEffects.Cast cast, Vec display, Vec center, FireballProgram.Resolved plan,
                               FireballProgram program) {
        SkillVisuals.point(cast.instance(), display, Particle.EXPLOSION);
        SkillVisuals.ring(cast.instance(), display, plan.radius(), program.ringPoints(), Particle.FLAME);
        cast.targeting().radius(cast.instance(), center, plan.radius(), plan.maxTargets()).forEach(target ->
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.FIRE, plan.ratio()));
        var sound = program.explosion();
        cast.sound(display, "entity.generic.explode", sound.volume(), sound.pitch());
    }
}
