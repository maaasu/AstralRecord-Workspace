package dev.astralrecord.server.feature.skill.scripting;

import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.Objects;
import dev.astralrecord.server.feature.skill.scripting.program.HunterSpellStepProgram;

/** 1回のルール公開を表す。参照同一性で照合し、同じ文字列や同じ内容を再公開しても以前の権利は継がない。 */
public record HunterSpellStepPublication(MasterData.Snapshot master, String generation, HunterSpellStepProgram program) {
    public HunterSpellStepPublication {
        Objects.requireNonNull(master);
        Objects.requireNonNull(program);
        if (generation == null || generation.isBlank()) throw new IllegalArgumentException("Spell Step generation");
    }

    public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
        return master == expectedMaster && generation.equals(expectedGeneration);
    }
}
