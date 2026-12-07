import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "aimedSmashWithDelayedFixedImpact",
    tuning: { primaryRadius: 6, impactRadius: 3, damageRatio: 3.6, secondaryRatio: 0.576,
        secondaryKnockback: 1, impactDelayTicks: 8, maxSecondaryTargets: 8 },
    ground: { originHeight: 0.85, forwardRange: 3, backstep: 0.5, probeDepth: 2.85, fallbackDepth: 8,
        contactLift: 0.05 },
    cues: { swingSide: 1.8, swingHeight: 3, swingSpacing: 1.25, hitHeight: 0.5, ringFrames: 3,
        ringPoints: 8, swingVolume: 1, swingPitch: 0.65, hitVolume: 1.1, hitPitch: 0.7, knockbackLift: 0.25 },
} as const;
const hooks = { compileSmash: () => declaration };
export default defineSkill({ id: "adventurer_smash", ...hooks });
