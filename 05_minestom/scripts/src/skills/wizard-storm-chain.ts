import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "aimedSequentialStormChain",
    tuning: { range: 16, hitRadius: 0.5, chainRadius: 4, damageRatio: 2,
        conditionChance: 70, conditionTicks: 120, maxTargets: 4 },
    cues: { delayTicks: 1, missSpacing: 0.30, hopSpacing: 0.25, ringRadius: 0.42,
        ringPoints: 10, hitVolume: 0.55, hitPitch: 1.35 },
} as const;
const hooks = { compileStormChain: () => declaration };
export default defineSkill({ id: "wizard_storm_chain", ...hooks });
