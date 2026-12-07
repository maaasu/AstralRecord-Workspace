import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "meleeShieldDrainCone",
    targets: { range: "range", angle: "targetAngle", limit: "maxTargets" },
    strike: { ratio: "damageRatio", multiplier: "shieldBreakMultiplier", absorb: "shieldAbsorbRatio" },
    fan: { forwardOffset: 0.35, height: -0.25, near: 0.25, inner: 0.5, outer: 0.75, far: 1, points: 18 },
    transfer: { frames: 4, height: 1, ringRadius: 0.85, ringPoints: 18 },
    sounds: { sweepVolume: 1, sweepPitch: 1.1, arrivalVolume: 0.8, arrivalPitch: 1.2 },
} as const;
const hooks = { compileShieldDrain: () => definition };
export default defineSkill({ id: "swordsman_shield_drain", ...hooks });
