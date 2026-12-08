import { defineSkill } from "@astralrecord/api";

/** 承認時に一度だけ読み込むデータ。処理とプレイヤーの状態は実行側が保持する。 */
export type PhantomShotPolicy = Readonly<{
    version: 1;
    operation: "rangedSuccessiveHitVolley";
    parameters: Readonly<{
        range: "range";
        speed: "projectileSpeed";
        padding: "projectileHitRadius";
        damage: "damageRatio";
        count: "shotCount";
        intervalTicks: "shotIntervalTicks";
        windowTicks: "successiveHitWindowTicks";
        recoveryRatio: "resourceRecoveryRatio";
    }>;
    launch: Readonly<{
        aim: "liveAtEachShot";
        owner: "sameActiveCastAndInstance";
        collision: "firstEntityOrBlock";
    }>;
    hit: Readonly<{
        attack: "RANGED";
        element: "NONE";
        recovery: "nonEvadedHpOrShieldDamage";
        scope: "sameCast";
        window: "inclusiveSincePreviousEffectiveHit";
        recoveryBase: "currentMaximum";
        resources: readonly ["MP", "ENG"];
    }>;
    accepted: Readonly<{ inheritance: "commonGrantOnce" }>;
    cooldown: Readonly<{
        trigger: "anyActiveInheritanceAtCast";
        operation: "doubleBaseBeforeReduction";
    }>;
}>;

// 数値は REST マスタの解決済み値。資源の支払い・CT 確定・継承付与は共通層に委ねる。
const policy = Object.freeze({
    version: 1,
    operation: "rangedSuccessiveHitVolley",
    parameters: Object.freeze({
        range: "range",
        speed: "projectileSpeed",
        padding: "projectileHitRadius",
        damage: "damageRatio",
        count: "shotCount",
        intervalTicks: "shotIntervalTicks",
        windowTicks: "successiveHitWindowTicks",
        recoveryRatio: "resourceRecoveryRatio",
    }),
    launch: Object.freeze({
        aim: "liveAtEachShot",
        owner: "sameActiveCastAndInstance",
        collision: "firstEntityOrBlock",
    }),
    hit: Object.freeze({
        attack: "RANGED",
        element: "NONE",
        recovery: "nonEvadedHpOrShieldDamage",
        scope: "sameCast",
        window: "inclusiveSincePreviousEffectiveHit",
        recoveryBase: "currentMaximum",
        resources: Object.freeze(["MP", "ENG"] as const),
    }),
    accepted: Object.freeze({ inheritance: "commonGrantOnce" }),
    cooldown: Object.freeze({
        trigger: "anyActiveInheritanceAtCast",
        operation: "doubleBaseBeforeReduction",
    }),
} satisfies PhantomShotPolicy);

const hooks = { compilePhantomShot: () => policy };
export default defineSkill({ id: "sharpshooter_phantom_shot", ...hooks });
