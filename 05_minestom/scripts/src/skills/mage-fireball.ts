import { defineSkill } from "@astralrecord/api";

// The host owns live targeting and effects; this tape is validated away from the game tick.
const definition = {
    version: 1,
    operation: "fireProjectileWithContactSplash",
    parameters: {
        range: { key: "range", fallback: 16 },
        radius: { key: "radius", fallback: 2.25 },
        ratio: { key: "damageRatio", fallback: 1.32 },
        maxTargets: { key: "maxTargets", fallback: 4 },
        speed: { key: "projectileSpeed", fallback: 1.45 },
        padding: { key: "projectileHitRadius", fallback: 0.45 },
    },
    projectile: { trail: "flame", contact: "flame" },
    launch: { sound: "entity.blaze.shoot", volume: 1, pitch: 1.05 },
    impact: {
        targetCenter: "contact",
        blockCenter: "lastVisiblePoint",
        rangeExhausted: "none",
        order: "explosionThenRingThenNearestFireDamageThenSound",
        points: 18,
        sound: "entity.generic.explode", volume: 0.50, pitch: 1.55,
    },
} as const;

const hooks = { compileFireball: () => definition };
export default defineSkill({ id: "mage_fireball", ...hooks });
