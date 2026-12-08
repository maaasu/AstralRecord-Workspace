import { defineSkill } from "@astralrecord/api";

const plan = Object.freeze({
    schemaVersion: 1,
    operation: "scheduleSecondaryHomingArrow",
    trigger: "effectiveNormalBowHit",
    binding: "strongestEquippedPassive",
    target: "originalManagedMob",
    selectionOrigin: "ownerEye",
    launchOffset: 0.35,
    frameIntervalTicks: 2,
    collision: "previousFrameToNext",
    bonus: "ownedMarkOrActiveInheritanceOnce",
    cooldown: "atLaunchKeepOnCancellation",
    energy: "noAdditionalCost",
    damage: "rangedNeutralWithoutSecondaryTriggers",
    fireGeneration: "sameMasterAndOwnerShotEpoch",
    update: "flightPinsApprovedPlan",
    rangeParam: "range",
    flightParam: "flightTicks",
    ratioParam: "followupRatio",
    bonusParam: "comboBonusRatio",
} as const);

type Resolved = Readonly<{ range: number; flightTicks: number; ratio: number; bonus: number; cooldown: number }>;
function numberIn(value: unknown, min: number, max: number): value is number {
    return typeof value === "number" && Number.isFinite(value) && value >= min && value <= max;
}
export function resolve(params: Readonly<Record<string, unknown>>, cooldown: unknown, resourceCost: unknown): Resolved | null {
    const { range, flightTicks, followupRatio: ratio, comboBonusRatio: bonus } = params;
    if (!numberIn(range, 1, 40) || flightTicks !== 6 || cooldown !== 120 || resourceCost !== 0
        || !numberIn(ratio, 0, 2) || !numberIn(bonus, 0, 1)) return null;
    return { range, flightTicks, ratio, bonus, cooldown };
}

type Epoch = Readonly<{ master: string; owner: string }>;
type Hit = Readonly<{ target: string; effective: boolean; normalBow: boolean; authorized: boolean;
    targetable: boolean; distanceSquared: number; ownedMark: boolean; inherited: boolean }>;
type Flight = Readonly<{ target: string; epoch: Epoch; plan: Resolved; ratio: number; frame: number }>;
type State = Readonly<{ cooldownUntil: number; flight: Flight | null }>;
const sameEpoch = (a: Epoch, b: Epoch) => a.master.length > 0 && a.owner.length > 0
    && a.master === b.master && a.owner === b.owner;
const inRange = (distanceSquared: number, range: number) => numberIn(distanceSquared, 0, range * range);

/** 比較用の純粋モデル。ホスト側は攻撃許可・エンティティ状態・タイマーの正本を持つ。 */
export function admit(state: State, hit: Hit, policy: Resolved, now: number, source: Epoch, current: Epoch): State {
    if (!hit.effective || !hit.normalBow || !hit.authorized || !hit.targetable || hit.target.length === 0
        || !sameEpoch(source, current) || !inRange(hit.distanceSquared, policy.range)
        || state.flight !== null || !Number.isSafeInteger(now) || now < 0 || now < state.cooldownUntil
        || !Number.isSafeInteger(now + policy.cooldown)) return state;
    const ratio = policy.ratio + (hit.ownedMark || hit.inherited ? policy.bonus : 0);
    return { cooldownUntil: now + policy.cooldown, flight: { target: hit.target, epoch: source, plan: policy, ratio, frame: 0 } };
}

export function step(state: State, expected: Flight, live: Readonly<{
    target: string; authorized: boolean; targetable: boolean; distanceSquared: number; segmentClear: boolean; epoch: Epoch;
}>): Readonly<{ state: State; impact: Readonly<{ target: string; ratio: number }> | null }> {
    if (state.flight !== expected) return { state, impact: null };
    const cleared = { ...state, flight: null };
    if (!live.authorized || !live.targetable || !live.segmentClear || live.target !== expected.target
        || !sameEpoch(live.epoch, expected.epoch) || !inRange(live.distanceSquared, expected.plan.range))
        return { state: cleared, impact: null };
    const frame = expected.frame + 1;
    if (frame < expected.plan.flightTicks / plan.frameIntervalTicks)
        return { state: { ...state, flight: { ...expected, frame } }, impact: null };
    return { state: cleared, impact: { target: expected.target, ratio: expected.ratio } };
}

const hooks = { compileStarweaveFollowup: () => plan };
export default defineSkill({ id: "archer_starweave_followup", ...hooks });
