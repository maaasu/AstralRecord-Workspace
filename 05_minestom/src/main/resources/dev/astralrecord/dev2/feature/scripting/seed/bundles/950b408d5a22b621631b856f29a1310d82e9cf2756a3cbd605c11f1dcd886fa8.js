(() => {
"use strict";
var __astral_content = (() => {
  var __defProp = Object.defineProperty;
  var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
  var __getOwnPropNames = Object.getOwnPropertyNames;
  var __hasOwnProp = Object.prototype.hasOwnProperty;
  var __export = (target, all) => {
    for (var name in all)
      __defProp(target, name, { get: all[name], enumerable: true });
  };
  var __copyProps = (to, from, except, desc) => {
    if (from && typeof from === "object" || typeof from === "function") {
      for (let key of __getOwnPropNames(from))
        if (!__hasOwnProp.call(to, key) && key !== except)
          __defProp(to, key, { get: () => from[key], enumerable: !(desc = __getOwnPropDesc(from, key)) || desc.enumerable });
    }
    return to;
  };
  var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);

  // astral-content:src/skills/archer-starweave-followup.ts
  var archer_starweave_followup_exports = {};
  __export(archer_starweave_followup_exports, {
    admit: () => admit,
    default: () => archer_starweave_followup_default,
    resolve: () => resolve,
    step: () => step
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/archer-starweave-followup.ts
  var plan = Object.freeze({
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
    bonusParam: "comboBonusRatio"
  });
  function numberIn(value, min, max) {
    return typeof value === "number" && Number.isFinite(value) && value >= min && value <= max;
  }
  function resolve(params, cooldown, resourceCost) {
    const { range, flightTicks, followupRatio: ratio, comboBonusRatio: bonus } = params;
    if (!numberIn(range, 1, 40) || flightTicks !== 6 || cooldown !== 120 || resourceCost !== 0 || !numberIn(ratio, 0, 2) || !numberIn(bonus, 0, 1)) return null;
    return { range, flightTicks, ratio, bonus, cooldown };
  }
  var sameEpoch = (a, b) => a.master.length > 0 && a.owner.length > 0 && a.master === b.master && a.owner === b.owner;
  var inRange = (distanceSquared, range) => numberIn(distanceSquared, 0, range * range);
  function admit(state, hit, policy, now, source, current) {
    if (!hit.effective || !hit.normalBow || !hit.authorized || !hit.targetable || hit.target.length === 0 || !sameEpoch(source, current) || !inRange(hit.distanceSquared, policy.range) || state.flight !== null || !Number.isSafeInteger(now) || now < 0 || now < state.cooldownUntil || !Number.isSafeInteger(now + policy.cooldown)) return state;
    const ratio = policy.ratio + (hit.ownedMark || hit.inherited ? policy.bonus : 0);
    return { cooldownUntil: now + policy.cooldown, flight: { target: hit.target, epoch: source, plan: policy, ratio, frame: 0 } };
  }
  function step(state, expected, live) {
    if (state.flight !== expected) return { state, impact: null };
    const cleared = { ...state, flight: null };
    if (!live.authorized || !live.targetable || !live.segmentClear || live.target !== expected.target || !sameEpoch(live.epoch, expected.epoch) || !inRange(live.distanceSquared, expected.plan.range))
      return { state: cleared, impact: null };
    const frame = expected.frame + 1;
    if (frame < expected.plan.flightTicks / plan.frameIntervalTicks)
      return { state: { ...state, flight: { ...expected, frame } }, impact: null };
    return { state: cleared, impact: { target: expected.target, ratio: expected.ratio } };
  }
  var hooks = { compileStarweaveFollowup: () => plan };
  var archer_starweave_followup_default = defineSkill({ id: "archer_starweave_followup", ...hooks });
  return __toCommonJS(archer_starweave_followup_exports);
})();

return __astral_content.default;
})()
