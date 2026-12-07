import { defineSkill } from "@astralrecord/api";

const recipe = { capability: "shared-ally-recovery-circle-v1", pool: "HP", art: "HEART" } as const;
const hooks = { declareAllyRecoveryCircle: () => recipe };
export default defineSkill({ id: "archmage_renewal_circle", ...hooks });
