import { defineSkill } from "@astralrecord/api";

const recipe = { capability: "shared-ally-recovery-circle-v1", pool: "ENG", art: "END_ROD" } as const;
const hooks = { declareAllyRecoveryCircle: () => recipe };
export default defineSkill({ id: "archmage_vigor_circle", ...hooks });
