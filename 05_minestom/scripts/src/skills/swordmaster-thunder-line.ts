import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "instantClippedThunderLine",
    tuning: { range: 8, hitRadius: 1, maxTargets: 5, damageRatio: 4,
        conditionChance: 70, conditionTicks: 100 },
    cues: { spacing: 0.22, impactVolume: 0.55, impactPitch: 1.6 },
} as const;
const hooks = { compileThunderLine: () => declaration };
export default defineSkill({ id: "swordmaster_thunder_line", ...hooks });
