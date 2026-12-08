import { defineSkill } from "@astralrecord/api";

const policy = Object.freeze({
    version: 1,
    operation: "rangedSplitElementImpact",
    projectile: Object.freeze({
        range: "range", speed: "projectileSpeed", padding: "projectileHitRadius",
        trajectory: "straight", collision: "firstEntityOrBlock",
    }),
    damage: Object.freeze({
        attack: "RANGED", base: "damageRatio", conditionBonus: "statusBonusRatio",
        matchAny: Object.freeze(["BURNING", "FROZEN"]),
        split: Object.freeze({ FIRE: .5, ICE: .5 }),
    }),
    inherited: Object.freeze({
        anchor: "effectiveMobImpact", target: "sameLivingTarget", multiplier: "inheritanceMastery",
        grant: "commonGrantOnceOnAcceptedCast",
    }),
    presentation: Object.freeze({ style: "thermalParadox", impact: "entityOrBlock" }),
});

const hooks = { compileSplitElementImpact: () => policy };
export default defineSkill({ id: "sharpshooter_thermal_break", ...hooks });
