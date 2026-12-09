package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HeartseekerProgram;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 不発を共有詠唱へ返し、成立後の命中・撃破・回復は共通戦闘基盤へ委譲する。 */
public final class CompiledHeartseekerEffect {
    private CompiledHeartseekerEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, HeartseekerProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(plan.range()));
        double distance = wall == null ? plan.range() : wall.clearDistance();
        var candidate = cast.targeting().firstHit(cast.instance(), cast.eye(), cast.forward(), distance,
                plan.padding(), wall != null);
        if (candidate == null) return SkillEffects.Execution.FAILED;
        var target = candidate.entity();
        double healthRatio = target.getHealth() / Math.max(1, target.getAttributeValue(Attribute.MAX_HEALTH));
        double ratio = healthRatio <= plan.threshold() ? plan.damage() * plan.multiplier() : plan.damage();
        var visual = plan.impact();
        var impact = target.getPosition().asVec().add(0, visual.height(), 0);
        SkillVisuals.line(cast.instance(), cast.eye(), impact, visual.spacing(), Particle.CRIT);
        cast.sound(impact, "entity.player.attack.strong", visual.volume(), visual.pitch());
        if (cast.strike(target, MELEE, NONE, ratio).killed()) {
            double maximum = cast.player().getAttributeValue(Attribute.MAX_HEALTH);
            MagicSkillEffects.heal(cast, cast.player(), maximum * plan.healRatio(), cast.stats());
        }
        return SkillEffects.Execution.ACCEPTED;
    }
}
