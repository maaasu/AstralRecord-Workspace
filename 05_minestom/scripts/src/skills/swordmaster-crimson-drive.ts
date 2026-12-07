import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "safeDashWithFireLineAndKillReceipt",
    tuning: { range: 6, hitRadius: 1.4, maxTargets: 6, damageRatio: 4,
        conditionChance: 50, conditionTicks: 80 },
    cues: { groundLift: 0.9, lineSpacing: 0.25, slashRadius: 2.2, slashHalfAngle: 45,
        slashSteps: 24, slashHeight: -0.9, killRingRadius: 1.1, killRingPoints: 20,
        killVolume: 0.9, killPitch: 1.8, killCooldownTicks: 1 },
} as const;
const hooks = { compileCrimsonDrive: () => declaration };
export default defineSkill({ id: "swordmaster_crimson_drive", ...hooks });
