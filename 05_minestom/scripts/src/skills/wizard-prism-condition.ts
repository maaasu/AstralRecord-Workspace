import { defineSkill } from "@astralrecord/api";

type PrismRecoveryCircle = Readonly<{
    version: 1;
    trigger: "conditionApplied";
    targetPolicy: "firstEffectiveByUuid";
    radiusParameter: string;
    durationParameter: string;
    recoveryParameter: string;
    centerY: number;
    height: number;
    ringEvery: number;
    ringPoints: number;
    sparkleY: number;
    openVolume: number;
    openPitch: number;
    recoverVolume: number;
    recoverPitch: number;
}>;

// REST が解決したレベル別パラメータに、陣の配置とひとり分だけ回復する演出を組み合わせる。
const policy = Object.freeze({
    version: 1,
    trigger: "conditionApplied",
    targetPolicy: "firstEffectiveByUuid",
    radiusParameter: "radius",
    durationParameter: "durationTicks",
    recoveryParameter: "manaRecoveryRatio",
    centerY: 0.08,
    height: 2,
    ringEvery: 4,
    ringPoints: 22,
    sparkleY: 1,
    openVolume: 0.45,
    openPitch: 1.3,
    recoverVolume: 0.5,
    recoverPitch: 1.55,
} satisfies PrismRecoveryCircle);

const hooks = { compilePrismCondition: () => policy };
export default defineSkill({ id: "wizard_prism_condition", ...hooks });
