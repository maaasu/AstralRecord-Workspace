import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "shieldImpactDefenseDown",
    keys: { radius: "radius", damage: "damageRatio", reduction: "defenseReductionRatio", duration: "defenseDebuffDurationTicks" },
    flash: { height: 1, ringHeight: -0.85, rings: 5, ringBasePoints: 12, ringStepPoints: 4 },
    debuff: { top: 0.9, bottom: -0.4, spacing: 0.2 },
    sounds: { strikeVolume: 0.85, strikePitch: 0.85, shieldVolume: 0.75, shieldPitch: 0.8 },
} as const;

const hooks = { compileShieldImpact: () => definition };
export default defineSkill({ id: "paladin_shield_impact", ...hooks });
