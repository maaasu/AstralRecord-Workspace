import { defineSkill } from "@astralrecord/api";

const field = Object.freeze({
    attack: "RANGED",
    element: "ICE",
    selection: "visibleSphere",
    radius: "radius",
    maxTargets: "maxTargets",
    damage: "damageRatio",
    armTicks: 12,
    condition: Object.freeze({
        type: "FROZEN",
        chance: "conditionChance",
        durationTicks: "conditionTicks",
        gate: "nonEvadedHpOrShieldDamage",
    }),
});

const policy = Object.freeze({
    version: 1,
    operation: "delayedGroundTrap",
    direct: Object.freeze({ anchor: "groundUnderAim", range: "range" }),
    inherited: Object.freeze({
        anchor: "effectiveMobImpact",
        multiplier: "inheritanceMastery",
        grant: "commonGrantOnceOnAcceptedCast",
    }),
    field,
    lifecycle: Object.freeze({ anchor: "fixedInCapturedInstance", cancel: "ownerLeavesOrDies" }),
    presentation: "frostTrap",
});

const hooks = { compileGroundTrap: () => policy };
export default defineSkill({ id: "sharpshooter_glacial_trap", ...hooks });
