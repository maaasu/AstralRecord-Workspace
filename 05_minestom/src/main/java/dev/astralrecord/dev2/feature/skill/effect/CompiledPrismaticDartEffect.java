package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.PrismaticDartProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

/** 検証用。ゲストやマスター参照を保持せず、既存の単発弾の境界で実行する。 */
final class CompiledPrismaticDartEffect {
    private CompiledPrismaticDartEffect() {}

    static SkillEffects.Execution execute(SkillEffects.Cast cast, PrismaticDartProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var first = program.first();
        var second = program.second();
        var after = program.impact();
        ring(cast, cast.eye().add(cast.forward().mul(first.forward())), first.radius(), Particle.ENCHANT);
        ring(cast, cast.eye().add(cast.forward().mul(second.forward())), second.radius(), Particle.END_ROD);
        SkillEffects.projectile(cast, plan.range(), plan.speed(), plan.padding(), Particle.ENCHANT, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, plan.ratio())) {
                        ring(cast, impact, after.radius(), Particle.ENCHANT);
                        cast.sound(impact, "block.amethyst_block.break", after.volume(), after.pitch());
                    }
                }, null);
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void ring(SkillEffects.Cast cast, Vec center, double radius, Particle particle) {
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int index = 0; index < 16; index++) {
            double angle = Math.PI * 2 * index / 16;
            SkillVisuals.point(cast.instance(), center.add(cast.right().mul(radius * Math.cos(angle)))
                    .add(up.mul(radius * Math.sin(angle))), particle);
        }
    }
}
