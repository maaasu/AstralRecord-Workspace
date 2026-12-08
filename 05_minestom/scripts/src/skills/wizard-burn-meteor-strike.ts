import { defineSkill } from "@astralrecord/api";
import type { ConditionStrike } from "../shared/condition-strike.ts";

// 現行マスターには数値パラメータがないため、既存の小隕石の仕様をここに定義する。
const plan = Object.freeze({
    version: 1, on: "BURNING", effect: "compactMeteorAtApplication",
    range: 30, ratio: 1.5, radius: 2.5, delayTicks: 20, scale: 0.75,
} satisfies ConditionStrike);
const hooks = { compileConditionStrike: (): ConditionStrike => plan };
export default defineSkill({ id: "wizard_burn_meteor_strike", ...hooks });
