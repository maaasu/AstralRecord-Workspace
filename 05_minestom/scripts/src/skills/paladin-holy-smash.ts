import { defineSkill } from "@astralrecord/api";

// A verified declaration, not a guest running on player/mob ticks.
// Values in parameters are fallbacks for already resolved master fields.
const definition = {
    version: 1,
    operation: "meleeConeWithOwnFieldBonus",
    target: "nearestVisibleHostiles",
    hit: "meleeNoneWithDivineChaserOnDamage",
    fieldBonus: "ownFieldNonEvadedEachRecoverOnceAndOverrideCooldown",
    parameters: {
        range: { key: "range", fallback: 6 },
        angle: { key: "targetAngle", fallback: 60 },
        limit: { key: "maxTargets", fallback: 5 },
        hitRatio: { key: "damageRatio", fallback: 0.025 },
        defense: { key: "defenseReductionRatio", fallback: 30 },
        defenseTicks: { key: "defenseDebuffDurationTicks", fallback: 20 },
        energy: { key: "energyRecoveryAmount", fallback: 35 },
        cooldown: { key: "reducedCooldownTicks", fallback: 60 },
    },
    slash: { height: -0.25, rangeScale: 0.9, angleScale: 0.42, points: 22, particle: "endRod" },
    defenseRing: { radius: 0.7, points: 16, particle: "smoke" },
} as const;

const hooks = { compileHolySmash: () => definition };
export default defineSkill({ id: "paladin_holy_smash", ...hooks });
