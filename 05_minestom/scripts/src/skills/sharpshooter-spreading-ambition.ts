import { defineSkill } from "@astralrecord/api";

const policy = Object.freeze({
    version: 1,
    operation: "rangedSpreadExplosion",
    projectile: Object.freeze({
        range: "range",
        speed: "projectileSpeed",
        padding: "projectileHitRadius",
        count: "pelletCount",
        angle: "spreadAngle",
        trajectory: "straight",
        muzzleAdvance: .8,
    }),
    impact: Object.freeze({
        trigger: "firstEntityOrBlockPerProjectile",
        onMiss: "none",
        recordDirectTarget: "excludeFromItsOwnSplash",
        separateProjectilesCanHitSameTarget: true,
        directDamage: "damageRatio",
        explosionDamage: "explosionDamageRatio",
        visibleRadius: "explosionRadius",
        maxSplashTargets: "maxExplosionTargets",
        attack: "RANGED",
        element: "NONE",
        anyConditionMultiplier: 2,
    }),
    inherited: Object.freeze({
        grant: "commonGrantOnceOnAcceptedCast",
        normalProjectileCount: 5,
        normalSpreadAngle: 20,
        durationCost: "firstImpactIncludingBlockOrEvade",
        onMiss: "keepDuration",
        additionalResourceCost: false,
        inheritsExplosion: false,
    }),
    presentation: "verdantBurst",
});

const hooks = { compileSpreadExplosion: () => policy };
export default defineSkill({ id: "sharpshooter_spreading_ambition", ...hooks });
