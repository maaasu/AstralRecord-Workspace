import { defineSkill } from "@astralrecord/api";

/** 詠唱時間の計算方針。レベル・シジル適用済みの割合は REST マスターから取得する。 */
type ArcaneFlowDeclaration = Readonly<{
    schemaVersion: 1;
    phase: "beforeMagicCastTiming";
    history: "lastAcceptedImplementation";
    condition: "differentImplementation";
    percentKey: "castTimeReductionPercent";
    missingOrNonNumeric: "legacyDefault";
    nonFinite: "noReduction";
    range: "legacyClamp";
}>;

const declaration = Object.freeze({
    schemaVersion: 1,
    phase: "beforeMagicCastTiming",
    history: "lastAcceptedImplementation",
    condition: "differentImplementation",
    percentKey: "castTimeReductionPercent",
    missingOrNonNumeric: "legacyDefault",
    nonFinite: "noReduction",
    range: "legacyClamp",
} satisfies ArcaneFlowDeclaration);

const hooks = {
    compileArcaneFlow: (): ArcaneFlowDeclaration => declaration,
};

export default defineSkill({ id: "mage_arcane_flow", ...hooks });
