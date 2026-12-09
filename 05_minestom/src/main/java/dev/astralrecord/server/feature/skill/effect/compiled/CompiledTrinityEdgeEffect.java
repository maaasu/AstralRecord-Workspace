package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.TrinityEdgeProgram;
import java.util.Map;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 三色の演出と、一回の複合近接命中。エンジンの壁判定と共通紋を維持する。 */
public final class CompiledTrinityEdgeEffect {
    private CompiledTrinityEdgeEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, TrinityEdgeProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        for (var slash : program.slashes()) {
            var particle = switch (slash.particle()) {
                case FLAME -> Particle.FLAME;
                case SNOWFLAKE -> Particle.SNOWFLAKE;
                case ELECTRIC_SPARK -> Particle.ELECTRIC_SPARK;
            };
            arc(cast, cast.eye().add(0, slash.y(), 0), plan.range() * slash.scale(), particle, slash.rising());
        }
        var conditions = program.conditions().stream()
                .map(condition -> SkillConditions.Type.valueOf(condition.name())).toList();
        var elements = program.damage().stream()
                .map(element -> SkillDamage.Element.valueOf(element.name())).toList();
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                plan.range(), plan.angle(), plan.maxTargets())) {
            int count = 0;
            for (var condition : conditions) if (cast.hasCondition(target, condition)) count++;
            double ratio = plan.damageRatio() * (1 + count * plan.conditionBonusRatio());
            cast.strike(target, MELEE, Map.of(elements.get(0), ratio, elements.get(1), ratio, elements.get(2), ratio));
            if (count > 0) SkillVisuals.ring(cast.instance(), SkillTargeting.center(target),
                    program.ring().radius(), program.ring().points(), Particle.END_ROD);
        }
        cast.sound(cast.eye(), "block.respawn_anchor.deplete", program.sound().volume(), program.sound().pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void arc(SkillEffects.Cast cast, Vec center, double radius, Particle particle, boolean rising) {
        Vec horizontal = cast.forward().withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i = 0; i <= 24; i++) {
            double step = i / 24d;
            Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(radius);
            SkillVisuals.point(cast.instance(), center.add(arm).add(0, (step - 0.5) * (rising ? 0.9 : -0.9), 0), particle);
        }
    }
}
