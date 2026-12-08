import { defineSkill } from "@astralrecord/api";
import type { ConditionStrike } from "../shared/condition-strike.ts";

// 実際の射程・倍率は解決済みRESTマスターから取得。旧実装と同じ不正値の既定値だけ宣言する。
const plan = Object.freeze({
    version: 1, on: "SHOCKED", effect: "lightningOnApplicationTarget",
    rangeKey: "range", ratioKey: "damageRatio", missingRange: 30, missingRatio: 1.5,
} satisfies ConditionStrike);
const hooks = { compileConditionStrike: (): ConditionStrike => plan };
export default defineSkill({ id: "wizard_lightning_strike", ...hooks });
