import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "sweepWithDelayedLiveThrust",
    tuning: { reach: 5.5, maxTargets: 5, sweepDamage: 1.2, thrustDamage: 0.6, energyRecoveryRatio: 0.05 },
    sweep: { frames: 6, halfAngle: 55, innerRadius: 2.4, middleRadius: 3.9, outerRadius: 5.4,
        referenceReach: 5.5, points: 5, startVolume: 1, startPitch: 1.05 },
    thrust: { delayTicks: 4, spacing: 0.38, contactVolume: 0.85, contactPitch: 1.2 },
} as const;
const hooks = { compileAstralEdge: () => declaration };
export default defineSkill({ id: "adventurer_astral_edge", ...hooks });
