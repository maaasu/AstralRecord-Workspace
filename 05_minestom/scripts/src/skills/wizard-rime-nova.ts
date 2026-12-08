import { defineSkill } from "@astralrecord/api";

// Java owns the fixed cast center, target budget, hit/condition checks and display cleanup.
const definition = {
    version: 1,
    operation: "fixedOriginRimeWaves",
    defaults: { radius: 8, ratio: 2.2, burningMultiplier: 1.4, conditionChance: 100,
        frozenTicks: 40, chilledTicks: 120, maxTargets: 8 },
    waves: { centerHeight: 0.6, frames: 9, hitFrames: 5, interval: 2,
        snowPoints: 28, rodPoints: 18, rodHeight: 0.28 },
    sigil: { spokes: 6, down: 0.52, length: 1.76, spacing: 0.20, branchAt: 1.3,
        branchLength: 0.5, branchSpacing: 0.18 },
    crystals: { count: 6, width: 0.22, height: 0.68, baseLift: 0.15, lift: 0.45,
        yawStep: 0.2, tilt: 0.1 },
    sounds: { startVolume: 1.2, startPitch: 0.65, waveVolume: 1, wavePitch: 1.65,
        steamVolume: 0.45, steamPitch: 1.6 },
} as const;

const hooks = { compileRimeNova: () => definition };
export default defineSkill({ id: "wizard_rime_nova", ...hooks });
