import { defineSkill } from "@astralrecord/api";

const policy = Object.freeze({
    schemaVersion: 1,
    operation: "reserveMeleeFollowup",
    accumulateOn: "effectiveDirectMeleeMobHit",
    target: "thresholdHitOriginalMob",
    clock: "exclusiveOwnerTicks",
    settle: "oneTickAfterPrimarySpend",
    reset: "clearMarksKeepCooldownInOwnerSession",
    failure: "keepPriorUnexpiredMarksNoSpend",
    secondary: "noSkillbookHitNotification",
    thresholdParameter: "hitThreshold",
    hitIntervalParameter: "hitIntervalTicks",
    durationParameter: "crestDurationTicks",
    rangeParameter: "targetRange",
    ratioParameter: "damageRatio",
    settlement: "resolvedEnergyAndCooldown",
} as const);

type Input = Readonly<Record<string, unknown>>;
type Resolved = Readonly<{ threshold: number; interval: number; duration: number; range: number; ratio: number;
    energy: number; cooldown: number }>;
type Pending = Readonly<{ target: string; due: number; plan: Resolved; generation: string }>;
type CrestState = Readonly<{ marks: number; expiry: number; nextHit: number; cooldown: number; pending: Pending | null }>;
type Hit = Readonly<{ target: string; eligible: boolean; generation: string; currentGeneration: string }>;
type Followup = Readonly<{ due: number; target: string; generation: string; ratio: number; energy: number }>;

/** Pure fixture model; gameplay uses a Java plan compiled from the declaration, not a guest per hit. */
export function resolve(parameters: Input, resourceType: string, energy: number, cooldown: number): Resolved | null {
    const { hitThreshold, hitIntervalTicks, crestDurationTicks, targetRange, damageRatio } = parameters;
    const positive = (value: unknown): value is number => typeof value === "number" && Number.isFinite(value) && value > 0;
    const tick = (value: unknown): value is number => positive(value) && Number.isInteger(value) && value <= 2147483647;
    if (!tick(hitThreshold) || hitThreshold < 2 || !tick(hitIntervalTicks) || !tick(crestDurationTicks)
        || !positive(targetRange) || !positive(damageRatio)
        || resourceType !== "ENERGY" || !positive(energy) || !tick(cooldown)) return null;
    return { threshold: hitThreshold, interval: hitIntervalTicks, duration: crestDurationTicks, range: targetRange,
        ratio: damageRatio, energy, cooldown };
}

export function resetMarks(state: CrestState): CrestState {
    return { marks: 0, expiry: 0, nextHit: 0, cooldown: state.cooldown, pending: null };
}

export function accumulate(state: CrestState, hit: Hit, now: number, plan: Resolved): CrestState {
    if (!Number.isSafeInteger(now) || now < 0 || hit.target.length === 0 || !hit.eligible
        || hit.generation !== hit.currentGeneration || state.pending || now < state.cooldown || now < state.nextHit)
        return state;
    const marks = now >= state.expiry ? 0 : state.marks;
    const expiry = now + plan.duration;
    const nextHit = now + plan.interval;
    if (!Number.isSafeInteger(expiry) || !Number.isSafeInteger(nextHit)) return state;
    if (marks < plan.threshold - 1) return { ...state, marks: marks + 1, expiry, nextHit };
    return { ...state, marks, expiry, nextHit,
        pending: { target: hit.target, due: now + 1, plan, generation: hit.generation } };
}

export function settle(state: CrestState, pending: Pending, now: number,
    eligibility: Readonly<{ owner: boolean; bound: boolean; sameEligibleTarget: boolean; energy: number; reduction: number }>):
    Readonly<{ state: CrestState; followup: Followup | null }> {
    if (state.pending !== pending || now < pending.due) return { state, followup: null };
    if (!eligibility.owner || !eligibility.bound) return { state: resetMarks(state), followup: null };
    const marks = now >= state.expiry ? 0 : state.marks;
    const attempted = { ...state, marks, pending: null };
    if (marks === 0 || !eligibility.sameEligibleTarget || !Number.isFinite(eligibility.energy))
        return { state: attempted, followup: null };
    const rate = Number.isFinite(eligibility.reduction) ? Math.max(0, Math.min(100, eligibility.reduction)) : 0;
    const energy = pending.plan.energy * (1 - rate / 100);
    if (eligibility.energy + 0.000001 < energy)
        return { state: attempted, followup: null };
    return { state: { ...attempted, marks: 0, expiry: 0, cooldown: now + pending.plan.cooldown },
        followup: { due: pending.due, target: pending.target, generation: pending.generation,
            ratio: pending.plan.ratio, energy } };
}

// Publication-only. A closed operation is validated and the guest is discarded before normal/skill hit dispatch.
const hooks = { compileDualCrest: () => policy };
export default defineSkill({ id: "melee_dual_crest", ...hooks });
