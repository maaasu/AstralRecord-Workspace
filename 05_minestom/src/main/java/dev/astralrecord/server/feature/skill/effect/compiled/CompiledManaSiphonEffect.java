package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ManaSiphonProgram;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** 隔離比較用。飛翔・耐性判定・戦闘報告・MPの実際の加算は既存ホストが担当。 */
public final class CompiledManaSiphonEffect {
    private CompiledManaSiphonEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ManaSiphonProgram program) {
        if (!cast.present() || cast.recoverMana() == null) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var impactSound = program.impact();
        MagicSkillEffects.normalRing(cast, cast.eye(), program.castRadius(), Particle.SNOWFLAKE);
        // 現行は非プリズム弾、接触1回。壁や射程切れには独自処理を登録しない。
        SkillEffects.projectile(cast, plan.range(), plan.speed(), plan.padding(), Particle.SNOWFLAKE, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, plan.ratio())) {
                        cast.sound(impact, "block.enchantment_table.use", impactSound.volume(), impactSound.pitch());
                        // 回収する瞬間の発動者を判定する。着弾のダメージと音は回復阻害で取り消さない。
                        if (!SkillConditions.healingBlocked(cast.player()))
                            cast.recoverMana().accept(plan.mana());
                    }
                }, null);
        return SkillEffects.Execution.ACCEPTED;
    }
}
