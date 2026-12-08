import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "spendRiposteThenCone",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio", multiplier: "riposteMultiplier" },
    cooldown: { policy: "none" },
    finish: { radius: 0.8, points: 16 },
    sound: { volume: 0.8, empoweredPitch: 1.6, normalPitch: 1.1 },
} as const;
const hooks = { compileRiposte: () => definition };
export default defineSkill({ id: "swordmaster_riposte", ...hooks });
