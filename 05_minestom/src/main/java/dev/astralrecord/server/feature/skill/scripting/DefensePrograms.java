package dev.astralrecord.server.feature.skill.scripting;

import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.Map;
import java.util.Objects;
import dev.astralrecord.server.feature.skill.scripting.program.PassiveDefenseProgram;

/** 受け側の戦闘計算が、検証済み世代を一度だけ読み取るための入口。 */
@FunctionalInterface
public interface DefensePrograms {
    /** I/O や待機をせず、公開済みの不変な組を返す。 */
    Snapshot current();

    record Snapshot(MasterData.Snapshot masters, Map<String, PassiveDefenseProgram.Published<MasterData.Snapshot>> programs) {
        public Snapshot {
            Objects.requireNonNull(masters);
            programs = Map.copyOf(programs);
            programs.forEach((id, plan) -> {
                if (id.isBlank() || plan.masterSnapshot() != masters || !plan.hasSkill(id))
                    throw new IllegalArgumentException("Defense program does not match the published master and implementation");
            });
        }

        public PassiveDefenseProgram.Published<MasterData.Snapshot> required(String implementationId) {
            var program = programs.get(implementationId);
            if (program == null) throw new IllegalStateException("Required defense program is not published: " + implementationId);
            return program;
        }
    }
}
