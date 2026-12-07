import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "followingRotatingMeleePulses",
    hit: { radius: "radius", limit: "maxTargets", damage: "damageRatio" },
    cadence: { count: "hitCount", interval: "intervalTicks" },
    motion: { centerHeight: 0.8, quarterTurns: 1, riseOn: "even" },
    cues: { sweepPoints: 24, criticalRadius: 0.7, criticalPoints: 12 },
    slash: { bands: 2, segments: 12, halfAngle: 65, bandHeight: 0.14,
        rise: 1.1, volume: 0.8, risingPitch: 1.4, flatPitch: 0.9 },
} as const;
const hooks = { compileBladeTempest: () => definition };
export default defineSkill({ id: "swordmaster_blade_tempest", ...hooks });
