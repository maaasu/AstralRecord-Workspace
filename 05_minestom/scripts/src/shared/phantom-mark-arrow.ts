type Action = "shadowStitch" | "soulPierce";

export function phantomMarkArrow(action: Action) {
    const shadow = action === "shadowStitch";
    const policy = Object.freeze({
        version: 1,
        operation: "phantomMarkArrow",
        action,
        projectile: Object.freeze({
            range: "range",
            speed: "projectileSpeed",
            padding: "projectileHitRadius",
            trajectory: "straight",
            maxHits: shadow ? 1 : "maxHits",
            stopAtBlock: true,
        }),
        damage: Object.freeze({
            attack: "RANGED",
            element: "NONE",
            base: "damageRatio",
            reaction: shadow ? "none" : "markedAndWeakenedOrBlinded",
            markBase: shadow ? null : "markDamageRatio",
            conditionBonus: shadow ? null : "conditionBonusRatio",
            cursePassive: shadow ? null : "currentBoundCurseWeaving",
        }),
        onEffectiveHit: Object.freeze(shadow ? {
            mark: "addOneForOwner",
            condition: "WEAKNESS",
            conditionChance: "conditionChance",
            conditionDuration: "conditionTicks",
        } : { mark: "consumeOwnerMarks", condition: null }),
        phantom: Object.freeze({
            source: "boundWraithStep",
            trigger: "consumeEligibleReadyOnce",
            multiplier: "pinnedWraithStep",
            lateralOffset: .35,
            projectileLimit: 1,
            modifiesMarks: false,
            usesConditionBonus: false,
        }),
        lifecycle: Object.freeze({ mode: "ownerAndBowRetained", blockImpact: "visualOnly" }),
    });
    return { compilePhantomMarkArrow: () => policy };
}
