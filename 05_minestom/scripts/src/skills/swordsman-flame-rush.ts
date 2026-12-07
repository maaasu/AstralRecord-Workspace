import { defineSkill } from "@astralrecord/api";

// Only the authored plan crosses the guest boundary. Targets, lifecycle, and effects are owned by Java.
const definition = {
    version: 1,
    operation: "flameRushTwoHitsOnInitialTargets",
    defaults: {
        range: 6, targetAngle: 60, maxTargets: 5, firstRatio: 0.78, secondRatio: 0.90,
        secondHitDelayTicks: 4, burningChance: 0, burningDurationTicks: 100,
    },
    sweep: {
        originForward: 0.4, originDown: 0.3, rangeForFullVisual: 6,
        maxAngle: 55, angleSpan: 110, frames: 6, points: 6, radii: [1.6, 2.7, 3.8],
        volume: 1.1, pitch: 1.2,
    },
    strike: { down: 1.2, up: 1.8, spacing: 0.2, volume: 1, pitch: 1.35 },
} as const;

const hooks = { compileFlameRush: () => definition };
export default defineSkill({ id: "swordsman_flame_rush", ...hooks });
