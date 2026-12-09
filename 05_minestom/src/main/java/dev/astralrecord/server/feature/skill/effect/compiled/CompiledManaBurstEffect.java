package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ManaBurstProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** マナ波の計画だけを受け取り、衝突・対象・効果は既存のサーバー処理に委ねる。 */
public final class CompiledManaBurstEffect {
    private static final double EPSILON = 1.0E-6;

    private CompiledManaBurstEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ManaBurstProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var rule = program.resolve(cast.params());
        var visual = program.visual();
        Vec origin = cast.eye().add(cast.forward().mul(visual.forwardOffset())).add(0, visual.verticalOffset(), 0);
        Vec path = cast.forward().mul(rule.range());
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), path);
        Vec end = block == null ? cast.eye().add(path) : block.position();
        double extent = Math.max(visual.minExtent(), origin.distance(end));
        double last = 0;
        for (double radius : new double[]{Math.min(visual.firstRing(), extent), Math.min(visual.secondRing(), extent), extent}) {
            if (radius <= last + EPSILON) continue;
            SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), radius,
                    -rule.angle() / 2, rule.angle() / 2, visual.points(), Particle.ENCHANT);
            last = radius;
        }
        for (LivingEntity target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                rule.range(), rule.angle(), rule.limit())) {
            cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, rule.ratio());
            SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.ENCHANTED_HIT);
        }
        cast.sound(origin, "block.amethyst_block.chime", visual.volume(), visual.pitch());
        return SkillEffects.Execution.ACCEPTED;
    }
}
