import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "damageThenPullSurvivors",
    parameters: { radius: "radius", limit: "maxTargets", damage: "damageRatio", pull: "pullStrength", stop: "stopDistance" },
    pull: { cap: 1.5, convergence: 0.5, lift: 0.08, trailSpacing: 0.3 },
    vortex: { centerHeight: 0.8, arms: 3, intervals: 12, turns: 1.5, taper: 0.85, lift: 0.45, ringPoints: 24 },
    sound: { volume: 1, pitch: 0.65 },
} as const;
const hooks = { compileVortexEdge: () => definition };
export default defineSkill({ id: "swordmaster_vortex_edge", ...hooks });
