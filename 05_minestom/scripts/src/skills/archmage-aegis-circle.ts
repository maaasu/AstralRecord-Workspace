import { defineSkill } from "@astralrecord/api";

const recipe = { capability: "shared-ally-recovery-circle-v1", pool: "SHIELD", art: "ENCHANTED_HIT" } as const;
const hooks = { declareAllyRecoveryCircle: () => recipe };
export default defineSkill({ id: "archmage_aegis_circle", ...hooks });
