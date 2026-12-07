import { defineSkill } from "@astralrecord/api";

const recipe = {
    version: 1,
    operation: "rangedRicochet",
    shot: { range: "range", speed: "projectileSpeed", padding: "projectileHitRadius", volume: 0.9, pitch: 1.2 },
    bounce: { damage: "damageRatio", radius: "bounceRadius", count: "bounceCount", decay: "bounceDecay" },
    direct: { delay: 3, candidates: 10, anchor: "FEET_PLUS_ONE", visibility: "DESTINATION",
        maxBounces: 4, capDecay: "ONE", spacing: 0.25, impact: "PARTICLE_AND_SOUND", volume: 0.7, pitchStep: 0.15 },
    inherited: { delay: 3, candidates: 24, anchor: "BODY_CENTER", visibility: "SPHERE",
        spacing: 0.3, impact: "NONE" },
} as const;
const hooks = { compileRicochetArrow: () => recipe };
export default defineSkill({ id: "sharpshooter_ricochet_arrow", ...hooks });
