import { defineSkill } from "@astralrecord/api";

type ShieldRechargePolicy = Readonly<{
    version: 1;
    behavior: "increaseMaxShieldAndConfigureIncrementalRecharge";
    maximumBonusParameter: string;
    delaySecondsParameter: string;
    percentPerSecondParameter: string;
}>;

// 装備と解決済み値はREST・既存パッシブ管理から取得する。盾の残量、時計、被弾は共通Javaの所有。
const policy = Object.freeze({
    version: 1,
    behavior: "increaseMaxShieldAndConfigureIncrementalRecharge",
    maximumBonusParameter: "maxShield",
    delaySecondsParameter: "rechargeDelaySeconds",
    percentPerSecondParameter: "rechargePercentPerSecond",
} satisfies ShieldRechargePolicy);

const hooks = { compileShieldRecharge: () => policy };
export default defineSkill({ id: "administrator_shield_recharge", ...hooks });
