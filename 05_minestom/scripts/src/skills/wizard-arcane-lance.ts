import { defineSkill } from "@astralrecord/api";

// Compile off tick. Damage is an immediate clipped line; only the visual frames are delayed.
const definition = {
    version: 1,
    operation: "neutralMagicLineBeforeVisuals",
    parameters: {
        range: { key: "range", fallback: 20 },
        ratio: { key: "damageRatio", fallback: 3.2 },
        padding: { key: "hitRadius", fallback: 0.3 },
        maxTargets: { key: "maxTargets", fallback: 3 },
    },
    muzzle: { particle: "enchant", maximumAdvance: 0.5, radius: 0.48 },
    cadence: { interval: 2, travelFrames: 6, terminalFrames: 3 },
    helix: {
        strandOrder: "enchantElectricSparkEndRod",
        segments: 8,
        minimumDepth: 1,
        visibleLength: 5,
        taperLength: 0.85,
        amplitude: 0.46,
        period: 3,
    },
    tip: { particle: "end_rod", maximumRetreat: 0.12, radius: 0.24, growth: 0.18 },
} as const;

const hooks = { compileArcaneLance: () => definition };
export default defineSkill({ id: "wizard_arcane_lance", ...hooks });
