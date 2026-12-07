import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "holySmitePillar",
    pillar: { durationTicks: 20, impactIntervalTicks: 20, maxTargets: 1, radius: 1.5,
        pillarHeight: 5, damageRatio: 0.5, slashRingRadius: 1 },
    weakness: { weaknessChance: 5, weaknessDurationTicks: 100, weaknessStrength: 1 },
    cues: { idleInterval: 4, idleSpacing: 0.45, idleRingHeight: 0.08, idleRingRadius: 1.15,
        idleRingPoints: 24, hitSpacing: 0.30, slashRingPoints: 20 },
} as const;
const hooks = { compileHolySmite: () => declaration };
export default defineSkill({ id: "paladin_holy_smite", ...hooks });
