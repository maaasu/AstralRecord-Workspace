import { defineSkill } from "@astralrecord/api";

const followUpActions = Object.freeze([
    "phantom_archer_shadow_stitch",
    "phantom_archer_soul_pierce",
    "phantom_archer_eclipse_shot",
] as const);

const plan = Object.freeze({
    schemaVersion: 1,
    operation: "reserveOnePhantomArrow",
    armOn: "phantom_archer_mist_retreat",
    armPhase: "successfulBackstep",
    releaseOn: followUpActions,
    releasePhase: "afterPrimaryProjectileLaunch",
    deadline: "exclusive",
    replace: "one",
    clearOn: "passiveDeactivationOrOwnerInvalidation",
    weaponAtRelease: "usableBow",
    durationParam: "readyDurationTicks",
    ratioParam: "phantomDamageRatio",
    impact: "singleUnmarkedRangedHit",
} as const);

type Grant = Readonly<{ generation: string; expiresAt: number; multiplier: number }>;
type Arm = Readonly<{ moved: boolean; bound: boolean; ownerPresent: boolean; usableBow: boolean }>;
type Release = Readonly<{ action: string; launched: boolean; bound: boolean; ownerPresent: boolean; usableBow: boolean }>;

/** Comparison model only; the host owns the stored grant, tick clock, and authorization. */
export function arm(previous: Grant | null, event: Arm, now: number, generation: string,
                    duration: unknown, multiplier: unknown): Grant | null {
    if (!event.moved || !event.bound || !event.ownerPresent || !event.usableBow) return previous;
    if (!Number.isSafeInteger(now) || now < 0 || generation.length === 0
        || typeof duration !== "number" || !Number.isInteger(duration) || duration < 1 || duration > 400
        || typeof multiplier !== "number" || !Number.isFinite(multiplier) || multiplier <= 0
        || !Number.isSafeInteger(now + duration)) return previous;
    return Object.freeze({ generation, expiresAt: now + duration, multiplier });
}

export function invalidate(grant: Grant | null, bound: boolean, ownerPresent: boolean): Grant | null {
    return bound && ownerPresent ? grant : null;
}

export function release(grant: Grant | null, event: Release, now: number, baseDamageRatio: number):
Readonly<{ remaining: Grant | null; arrow: Readonly<{ generation: string; damageRatio: number }> | null }> {
    if (!event.launched || !followUpActions.some(id => id === event.action)) return { remaining: grant, arrow: null };
    const damageRatio = grant === null ? 0 : baseDamageRatio * grant.multiplier;
    const fired = grant !== null && Number.isSafeInteger(now) && now >= 0 && now < grant.expiresAt
        && event.bound && event.ownerPresent && event.usableBow && Number.isFinite(damageRatio) && damageRatio > 0;
    return { remaining: null, arrow: fired ? { generation: grant.generation, damageRatio } : null };
}

// Build-time declaration only. The validated immutable result can be used on the combat thread.
const hooks = { compileWraithStep: () => plan };
export default defineSkill({ id: "phantom_archer_wraith_step", ...hooks });
