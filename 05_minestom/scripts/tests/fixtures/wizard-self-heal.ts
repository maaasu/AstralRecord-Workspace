/** Detached parity fixture; not part of the production catalog or Script API. */
export const id = "wizard_self_heal";

export interface CastInput {
    readonly maxHealth: number;
    readonly resolvedHealPercent?: number | null;
}

type InitialVisual =
    | { readonly effect: "ring"; readonly particle: "end_rod"; readonly radius: number; readonly points: number }
    | { readonly effect: "point"; readonly particle: "heart"; readonly y: number };
type SuccessfulHealVisual =
    | { readonly effect: "line"; readonly particle: "end_rod"; readonly toY: number; readonly step: number }
    | { readonly effect: "sound"; readonly sound: "block.beacon.activate"; readonly volume: number; readonly pitch: number };

export interface CastPlan {
    readonly accepted: true;
    readonly initial: readonly InitialVisual[];
    readonly heal: { readonly target: "self"; readonly baseAmount: number };
    readonly afterAppliedHeal: readonly SuccessfulHealVisual[];
}

export function plan(input: CastInput): CastPlan {
    if (!Number.isFinite(input.maxHealth) || input.maxHealth < 0) throw new Error("Invalid maximum health");
    // Java's fallback is used only when the resolved master value is unavailable/nonpositive.
    const value = input.resolvedHealPercent;
    const percent = typeof value === "number" && Number.isFinite(value) && value > 0 ? value : 25;
    return {
        accepted: true,
        initial: [
            { effect: "ring", particle: "end_rod", radius: 0.8, points: 28 },
            { effect: "point", particle: "heart", y: 1 }
        ],
        heal: { target: "self", baseAmount: input.maxHealth * (Math.min(100, percent) / 100) },
        afterAppliedHeal: [
            { effect: "line", particle: "end_rod", toY: 1.8, step: 0.35 },
            { effect: "sound", sound: "block.beacon.activate", volume: 0.40, pitch: 1.45 }
        ]
    };
}
