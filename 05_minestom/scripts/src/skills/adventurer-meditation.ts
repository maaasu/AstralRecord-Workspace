import { defineSkill } from "@astralrecord/api";

type MeditationPolicy = Readonly<{
    schemaVersion: 1;
    chargeTicks: string;
    durationTicks: string;
    initialMultiplier: string;
    multiplierIncrement: string;
    stepTicks: number;
    movementBonus: number;
    refillMana: boolean;
    refillEnergy: boolean;
}>;

// 数値パラメータは REST の解決済みスキルから取得。移動変化は現行 Minestom の属性演出。
const policy = Object.freeze({
    schemaVersion: 1,
    chargeTicks: "chargeTicks",
    durationTicks: "activeDurationTicks",
    initialMultiplier: "initialRegenMultiplier",
    multiplierIncrement: "regenMultiplierIncrement",
    stepTicks: 20,
    movementBonus: 1.2,
    refillMana: true,
    refillEnergy: true,
} satisfies MeditationPolicy);

// 公開時にだけ安全な計画を生成し、ゲーム tick 上ではゲストを起動しない。
const hooks = { compileMeditation: () => policy };
export default defineSkill({ id: "adventurer_meditation", ...hooks });
