import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "spendRiposteThenCone",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio", multiplier: "riposteMultiplier" },
    cooldown: { policy: "onEmpoweredDamage", first: "swordmaster_gale_reaper", second: "swordmaster_crimson_drive" },
    finish: { radius: 0.8, points: 16 },
    sound: { volume: 0.8, empoweredPitch: 1.6, normalPitch: 1.1 },
} as const;
const hooks = { compileRiposte: () => definition };
export default defineSkill({ id: "swordmaster_revenge_accel", ...hooks });
