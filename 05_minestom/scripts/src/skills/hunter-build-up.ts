import { defineSkill } from "@astralrecord/api";

/** 移行比較用。承認済みマスターで解決した値を使用し、以下の数値は既存の異常値フォールバック。 */
const declaration = Object.freeze({
    version: 1,
    operation: "timedRangedPowerWithEnergyRecovery",
    duration: Object.freeze({ key: "buffDurationTicks", fallback: 200 }),
    rangedRatio: Object.freeze({ key: "rangedAttackIncreaseRatio", fallback: 0.11 }),
    energyRatio: Object.freeze({ key: "energyRecoveryRatio", fallback: 0.01 }),
    pulseInterval: 20,
    energyBase: "castSnapshotMaximum",
    stacking: "replace",
    shotConsumption: "none",
} as const);

// 準備時だけ評価。発動・回復・演出の処理と所有者の監視は Java が行う。
const hooks = { compileHunterBuildUp: () => declaration };
export default defineSkill({ id: "hunter_build_up", ...hooks });
