package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.FrostBlizzardProgram;

/** 承認された値を既存の単一ライフサイクル所有者へ橋渡しする。 */
final class CompiledFrostBlizzardEffect {
    private CompiledFrostBlizzardEffect() {}

    static SkillEffects.Execution execute(SkillEffects.Cast cast, FrostBlizzardProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        return SkillEffects.Execution.of(FrostBlizzard.cast(cast, program.resolve(cast.params())));
    }
}
