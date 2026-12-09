package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.CrashArrowProgram;
import java.util.HashMap;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** 共有投射物、着弾判定、戦闘計算を使う型付き発動候補。継承の付与は共通の発動成立処理へ任せる。 */
public final class CompiledCrashArrowEffect {
    private CompiledCrashArrowEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, CrashArrowProgram program) {
        return execute(cast, program.resolve(cast.params()), program.launch());
    }

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, CrashArrowProgram.Values plan,
                                          CrashArrowProgram.Launch launch) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        // Crash Arrow is a neutral ranged shot and is not intercepted by magic prisms.
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                Particle.ELECTRIC_SPARK, Particle.CRIT);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> hit(cast, target, plan, 1), (block, visible) -> {});
        cast.sound(cast.eye(), "entity.arrow.shoot", launch.volume(), launch.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    public static void hit(SkillEffects.Cast cast, LivingEntity target, CrashArrowProgram.Values plan, double multiplier) {
        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", plan.shield());
        stats.put("SUPER_CRITICAL_RATE", plan.superCritical());
        RangedProjectiles.withStats(cast, stats).hit(target,
                SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage() * multiplier);
    }
}
