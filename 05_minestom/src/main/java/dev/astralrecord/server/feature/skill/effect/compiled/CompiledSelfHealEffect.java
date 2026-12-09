package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SelfHealProgram;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** SkillCasting の発動成立時にだけ、戦闘スレッド上で事前検証済みの自己回復を適用する。 */
public final class CompiledSelfHealEffect {
    private CompiledSelfHealEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, SelfHealProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var player = cast.player();
        double amount = program.baseAmount(player.getAttributeValue(Attribute.MAX_HEALTH), cast.params());
        var opening = program.opening();
        SkillVisuals.ring(cast.instance(), cast.feet(), opening.radius(), opening.points(), Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, opening.heartHeight(), 0), Particle.HEART);
        if (MagicSkillEffects.heal(cast, player, amount, cast.stats())) {
            var cue = program.recoveryCue();
            SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(0, cue.lineHeight(), 0),
                    cue.lineStep(), Particle.END_ROD);
            cast.sound(cast.feet(), "block.beacon.activate", cue.volume(), cue.pitch());
        }
        // 満タンや回復阻害でも旧版と同様に発動は成立する。消費とクールタイムは SkillCasting が処理する。
        return SkillEffects.Execution.ACCEPTED;
    }
}
