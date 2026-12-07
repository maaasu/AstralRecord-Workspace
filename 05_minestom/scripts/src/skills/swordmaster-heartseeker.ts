import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "nearestVisibleExecute",
    strike: { range: "range", padding: "hitRadius", damage: "damageRatio",
        threshold: "executeThreshold", multiplier: "executeMultiplier" },
    heal: { trigger: "directDefeat", ratio: "healHpRatio" },
    impact: { height: 0.9, trailSpacing: 0.23, volume: 0.85, pitch: 1.3 },
} as const;
const hooks = { compileHeartseeker: () => definition };
export default defineSkill({ id: "swordmaster_heartseeker", ...hooks });
