/** Detached parity fixture; not part of the production catalog or Script API. */
export const id = "paladin_defense_conversion";

export interface DefenseInput {
    readonly phase: "incomingDefenseBeforeModifiers";
    readonly eligible: boolean; // Set by Java from the current learned/bound passive and character state.
    readonly attack: number;
}

export interface DefensePlan {
    readonly generalDefenseAddition: number;
}

export function plan(input: DefenseInput): DefensePlan {
    if (input.phase !== "incomingDefenseBeforeModifiers") throw new Error("Invalid defense phase");
    if (!Number.isFinite(input.attack)) throw new Error("Invalid attack");
    // The existing Minestom branch uses a fixed coefficient, not a resolved master field.
    return { generalDefenseAddition: input.eligible ? Math.max(0, input.attack) * 0.2 : 0 };
}
