/** 状態異常の成立時に発火する、ティック外で検証するコンテンツ計画。 */
export type ConditionStrike = Readonly<{
    version: 1;
    on: "BURNING";
    effect: "compactMeteorAtApplication";
    range: number;
    ratio: number;
    radius: number;
    delayTicks: number;
    scale: number;
}> | Readonly<{
    version: 1;
    on: "SHOCKED";
    effect: "lightningOnApplicationTarget";
    rangeKey: "range";
    ratioKey: "damageRatio";
    missingRange: number;
    missingRatio: number;
}>;
