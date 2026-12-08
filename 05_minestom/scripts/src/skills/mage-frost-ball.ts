import { defineSkill } from "@astralrecord/api";

/** 当たり判定・プリズム・状態付与は既存戦闘側。宣言だけをティック外で検証する。 */
const declaration = {
    version: 1,
    operation: "iceProjectileWithContactFreezeSplash",
    parameters: {
        range: { key: "range", fallback: 16 },
        radius: { key: "radius", fallback: 2.25 },
        ratio: { key: "damageRatio", fallback: 0.45 },
        maxTargets: { key: "maxTargets", fallback: 4 },
        speed: { key: "projectileSpeed", fallback: 1.45 },
        padding: { key: "projectileHitRadius", fallback: 0.45 },
        chance: { key: "freezeChance", fallback: 75 },
        duration: { key: "freezeDurationTicks", fallback: 40 },
    },
    projectile: { trail: "snowflake", contact: "snowflake", prism: "ice" },
    launch: { sound: "block.glass.break", volume: 0.8, pitch: 1.25 },
    impact: {
        targetCenter: "contact",
        blockCenter: "lastVisiblePoint",
        rangeExhausted: "none",
        condition: "frozenAfterReportedDamage",
        order: "snowPointThenRingThenSoundThenNearestIceDamage",
        points: 24,
        sound: "block.glass.break", volume: 0.75, pitch: 0.85,
    },
} as const;

const hooks = { compileFrostBall: () => declaration };
export default defineSkill({ id: "mage_frost_ball", ...hooks });
