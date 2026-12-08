import { defineSkill } from "@astralrecord/api";

// 三つの斬撃は演出。ダメージは一回の火・氷・雷複合近接攻撃として処理する。
const declaration = {
    version: 1,
    operation: "instantCompoundMeleeCone",
    // 旧実装の欠損値互換。通常はレベル・シジル適用済みのマスターが優先される。
    tuning: { range: 5.5, angle: 80, maxTargets: 6, damageRatio: 1.6, conditionBonusRatio: 0.2 },
    damage: { first: "FIRE", second: "ICE", third: "LIGHTNING" },
    conditions: { first: "BURNING", second: "CHILLED", third: "SHOCKED" },
    slashes: {
        lower: { y: -0.35, scale: 1, particle: "FLAME", rising: true },
        middle: { y: 0, scale: 0.85, particle: "SNOWFLAKE", rising: false },
        upper: { y: 0.35, scale: 0.7, particle: "ELECTRIC_SPARK", rising: true },
    },
    ring: { radius: 1.2, points: 20 },
    sound: { volume: 0.8, pitch: 1.5 },
} as const;
const hooks = { compileTrinityEdge: () => declaration };
export default defineSkill({ id: "swordmaster_trinity_edge", ...hooks });
