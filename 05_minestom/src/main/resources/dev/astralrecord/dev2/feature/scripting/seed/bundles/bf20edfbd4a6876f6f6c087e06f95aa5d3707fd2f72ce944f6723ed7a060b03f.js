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

  // astral-content:src/skills/melee-dual-crest.ts
  var melee_dual_crest_exports = {};
  __export(melee_dual_crest_exports, {
    accumulate: () => accumulate,
    default: () => melee_dual_crest_default,
    resetMarks: () => resetMarks,
    resolve: () => resolve,
    settle: () => settle
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/melee-dual-crest.ts
  var policy = Object.freeze({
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
    settlement: "resolvedEnergyAndCooldown"
  });
  function resolve(parameters, resourceType, energy, cooldown) {
    const { hitThreshold, hitIntervalTicks, crestDurationTicks, targetRange, damageRatio } = parameters;
    const positive = (value) => typeof value === "number" && Number.isFinite(value) && value > 0;
    const tick = (value) => positive(value) && Number.isInteger(value) && value <= 2147483647;
    if (!tick(hitThreshold) || hitThreshold < 2 || !tick(hitIntervalTicks) || !tick(crestDurationTicks) || !positive(targetRange) || !positive(damageRatio) || resourceType !== "ENERGY" || !positive(energy) || !tick(cooldown)) return null;
    return {
      threshold: hitThreshold,
      interval: hitIntervalTicks,
      duration: crestDurationTicks,
      range: targetRange,
      ratio: damageRatio,
      energy,
      cooldown
    };
  }
  function resetMarks(state) {
    return { marks: 0, expiry: 0, nextHit: 0, cooldown: state.cooldown, pending: null };
  }
  function accumulate(state, hit, now, plan) {
    if (!Number.isSafeInteger(now) || now < 0 || hit.target.length === 0 || !hit.eligible || hit.generation !== hit.currentGeneration || state.pending || now < state.cooldown || now < state.nextHit)
      return state;
    const marks = now >= state.expiry ? 0 : state.marks;
    const expiry = now + plan.duration;
    const nextHit = now + plan.interval;
    if (!Number.isSafeInteger(expiry) || !Number.isSafeInteger(nextHit)) return state;
    if (marks < plan.threshold - 1) return { ...state, marks: marks + 1, expiry, nextHit };
    return {
      ...state,
      marks,
      expiry,
      nextHit,
      pending: { target: hit.target, due: now + 1, plan, generation: hit.generation }
    };
  }
  function settle(state, pending, now, eligibility) {
    if (state.pending !== pending || now < pending.due) return { state, followup: null };
    if (!eligibility.owner || !eligibility.bound) return { state: resetMarks(state), followup: null };
    const marks = now >= state.expiry ? 0 : state.marks;
    const attempted = { ...state, marks, pending: null };
    if (marks === 0 || !eligibility.sameEligibleTarget || !Number.isFinite(eligibility.energy))
      return { state: attempted, followup: null };
    const rate = Number.isFinite(eligibility.reduction) ? Math.max(0, Math.min(100, eligibility.reduction)) : 0;
    const energy = pending.plan.energy * (1 - rate / 100);
    if (eligibility.energy + 1e-6 < energy)
      return { state: attempted, followup: null };
    return {
      state: { ...attempted, marks: 0, expiry: 0, cooldown: now + pending.plan.cooldown },
      followup: {
        due: pending.due,
        target: pending.target,
        generation: pending.generation,
        ratio: pending.plan.ratio,
        energy
      }
    };
  }
  var hooks = { compileDualCrest: () => policy };
  var melee_dual_crest_default = defineSkill({ id: "melee_dual_crest", ...hooks });
  return __toCommonJS(melee_dual_crest_exports);
})();

return __astral_content.default;
})()
