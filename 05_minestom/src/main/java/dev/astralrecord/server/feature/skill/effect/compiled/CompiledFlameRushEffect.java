package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FlameRushProgram;
import net.minestom.server.particle.Particle;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.FIRE;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** パイロット専用。初回の選定・遅延時の有効判定・ダメージ・炎上を共通のJava経路で行う。 */
public final class CompiledFlameRushEffect {
    private CompiledFlameRushEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FlameRushProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var defaults = program.defaults();
        var sweep = program.sweep();
        var strike = program.strike();
        double range = cast.positive("range", defaults.range());
        var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range,
                cast.positive("targetAngle", defaults.targetAngle()), cast.positiveInt("maxTargets", defaults.maxTargets()));
        var origin = cast.eye().add(cast.forward().mul(sweep.originForward())).add(0, -sweep.originDown(), 0);
        double scale = Math.min(range, sweep.rangeForFullVisual()) / sweep.rangeForFullVisual();
        cast.sound(origin, "entity.player.attack.sweep", sweep.volume(), sweep.pitch());
        cast.repeat(sweep.frames(), frame -> {
            double start = sweep.maxAngle() - frame * (sweep.angleSpan() / sweep.frames());
            double end = sweep.maxAngle() - (frame + 1) * (sweep.angleSpan() / sweep.frames());
            for (double radius : sweep.radii()) {
                SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), radius * scale,
                        start, end, sweep.points(), Particle.FLAME);
            }
        });
        double first = cast.ratioAt("damageRatios", 0, defaults.firstRatio());
        targets.forEach(target -> cast.hit(target, MELEE, FIRE, first));
        cast.later(cast.nonnegativeInt("secondHitDelayTicks", defaults.secondHitDelayTicks()), () -> {
            double second = cast.ratioAt("damageRatios", 1, defaults.secondRatio());
            double burning = cast.nonnegative("burningChance", defaults.burningChance());
            for (var target : targets) {
                if (!cast.targeting().canHit(cast.instance(), target)) continue;
                var impact = SkillTargeting.center(target);
                SkillVisuals.line(cast.instance(), impact.add(0, -strike.down(), 0), impact.add(0, strike.up(), 0),
                        strike.spacing(), Particle.FLAME);
                cast.sound(impact, "entity.player.attack.strong", strike.volume(), strike.pitch());
                if (cast.hit(target, MELEE, FIRE, second) && burning > 0) {
                    cast.condition(target, SkillConditions.Type.BURNING, burning,
                            cast.positiveInt("burningDurationTicks", defaults.burningDurationTicks()), 0, MELEE);
                }
            }
        });
        return SkillEffects.Execution.ACCEPTED;
    }
}
