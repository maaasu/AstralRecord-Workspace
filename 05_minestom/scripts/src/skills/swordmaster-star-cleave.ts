import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "firstCriticalAnchoredBurst",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio" },
    burst: { radius: "burstRadius", damage: "burstRatio", trigger: "firstCriticalOnly", delay: 1,
        anchorHeight: 0.8, rayCount: 8, tipHeight: 0.2, raySpacing: 0.5, ringPoints: 22 },
    sound: { volume: 1, pitch: 1.5 },
} as const;
const hooks = { compileStarCleave: () => definition };
export default defineSkill({ id: "swordmaster_star_cleave", ...hooks });
