package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.PrismaticDartProgram;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** 検証用。ゲストやマスター参照を保持せず、既存の単発弾の境界で実行する。 */
public final class CompiledPrismaticDartEffect {
    private CompiledPrismaticDartEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, PrismaticDartProgram program, boolean prismTagged) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var first = program.first();
        var second = program.second();
        var after = program.impact();
        MagicSkillEffects.normalRing(cast, cast.eye().add(cast.forward().mul(first.forward())), first.radius(), Particle.ENCHANT);
        MagicSkillEffects.normalRing(cast, cast.eye().add(cast.forward().mul(second.forward())), second.radius(), Particle.END_ROD);
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                Particle.ENCHANT, Particle.ENCHANTED_HIT, prismTagged ? SkillDamage.Element.NONE : null);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, plan.ratio())) {
                        MagicSkillEffects.normalRing(cast, impact, after.radius(), Particle.ENCHANT);
                        cast.sound(impact, "block.amethyst_block.break", after.volume(), after.pitch());
                    }
                }, null);
        return SkillEffects.Execution.ACCEPTED;
    }
}
