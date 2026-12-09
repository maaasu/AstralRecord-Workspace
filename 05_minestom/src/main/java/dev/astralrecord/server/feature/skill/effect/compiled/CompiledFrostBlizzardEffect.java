package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.FrostBlizzardProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.FrostBlizzard;

/** 承認された値を既存の単一ライフサイクル所有者へ橋渡しする。 */
public final class CompiledFrostBlizzardEffect {
    private CompiledFrostBlizzardEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, FrostBlizzardProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        return SkillEffects.Execution.of(FrostBlizzard.cast(cast, program.resolve(cast.params())));
    }
}
