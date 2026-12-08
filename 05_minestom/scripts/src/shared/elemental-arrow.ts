/** 両属性に共通する承認方針。戦闘値や付与済みの状態は保持しない。 */
type Element = Readonly<{
    element: "FIRE";
    condition: "BURNING";
    presentation: "fireArrow";
}> | Readonly<{
    element: "ICE";
    condition: "FROZEN";
    presentation: "iceArrow";
}>;

const shared = Object.freeze({
    version: 1,
    operation: "rangedElementalArrow",
    projectile: Object.freeze({
        attack: "RANGED",
        trajectory: "straight",
        collision: "firstEntityOrBlock",
        range: "range",
        speed: "projectileSpeed",
        padding: "projectileHitRadius",
        damage: "damageRatio",
    }),
    direct: Object.freeze({
        chance: "conditionChance",
        durationTicks: "conditionDurationTicks",
        gate: "nonEvadedHpOrShieldDamage",
    }),
    inherited: Object.freeze({
        grant: "commonGrantOnceOnAcceptedCast",
        damage: "addToNormalAttack",
        extraProjectile: false,
        durationCost: "firstImpactIncludingBlockOrEvade",
        onNoImpact: "keepDuration",
        additionalResourceCost: false,
        chance: "inheritedConditionChance",
        durationTicks: "conditionDurationTicks",
        gate: "nonEvadedHpOrShieldDamage",
    }),
} as const);

export type ElementalArrowPolicy = typeof shared & Element;

export function elementalArrowHooks(variant: Element) {
    const policy: ElementalArrowPolicy = Object.freeze({ ...shared, ...variant });
    return { compileElementalArrow: () => policy };
}
