import { defineSkill } from "@astralrecord/api";

/** The Java owner keeps the actual one-use grant, clock, class/bind and resource decisions. */
const rule = Object.freeze({
    schemaVersion: 1,
    arm: "acceptedRangedCast",
    windowParam: "windowTicks",
    deadline: "exclusive",
    consume: "afterSuccessfulGroundSpend",
} as const);

type Eligibility = Readonly<{ bound: boolean; stateOwnerPresent: boolean; sourcePresent: boolean }>;
type Arm = Readonly<{ accepted: boolean; ranged: boolean; bound: boolean; sourcePresent: boolean }>;

/** Pure comparison model. Resolved master values and the existing legacy fallback come from the host. */
export function armedUntil(event: Arm, now: number, configuredWindow: unknown, legacyWindow: number): number | null {
    if (!event.accepted || !event.ranged || !event.bound || !event.sourcePresent || !Number.isSafeInteger(now) || now < 0) return null;
    const numeric = typeof configuredWindow === "number" && Number.isFinite(configuredWindow) ? configuredWindow : legacyWindow;
    const deadline = now + Math.trunc(numeric);
    // This model covers live master windows and encounter tick ranges, not overflowing Java long inputs.
    return Number.isSafeInteger(deadline) ? deadline : null;
}

export function quoteFree(until: number | null, now: number, eligibility: Eligibility): boolean {
    return until !== null && Number.isSafeInteger(now) && now >= 0 && until > now
        && eligibility.bound && eligibility.stateOwnerPresent && eligibility.sourcePresent;
}

export function consumeFree(until: number | null, now: number, eligibility: Eligibility,
                            quotedFree: boolean, groundSpendSucceeded: boolean): boolean {
    return quotedFree && groundSpendSucceeded && quoteFree(until, now, eligibility);
}

// A staged declaration, not a guest hook invoked by combat. Timer, sound, packets and ENG stay host-owned.
const hooks = { compileHunterSpellStep: () => rule };
export default defineSkill({ id: "hunter_spell_step", ...hooks });
