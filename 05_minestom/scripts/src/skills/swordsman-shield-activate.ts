import { defineSkill } from "@astralrecord/api";

type ShieldActivationDeclaration = Readonly<{
    schemaVersion: 1;
    id: "swordsman_shield_activate";
    phase: "normalShieldMaximum";
    targetStat: "MAX_SHIELD";
    operation: "eligibleNonnegativeOrZero";
}>;

const declaration = Object.freeze({
    schemaVersion: 1,
    id: "swordsman_shield_activate",
    phase: "normalShieldMaximum",
    targetStat: "MAX_SHIELD",
    operation: "eligibleNonnegativeOrZero",
} satisfies ShieldActivationDeclaration);

const hooks = {
    // Resolving MAX_SHIELD and eligibility stays in the host. No master value is copied here.
    compileShieldActivation: (): ShieldActivationDeclaration => declaration,
};

export default defineSkill({ id: "swordsman_shield_activate", ...hooks });
