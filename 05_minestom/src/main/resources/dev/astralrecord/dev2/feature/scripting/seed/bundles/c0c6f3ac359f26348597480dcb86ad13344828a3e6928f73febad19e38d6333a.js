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

  // astral-content:src/skills/phantom-archer-wraith-step.ts
  var phantom_archer_wraith_step_exports = {};
  __export(phantom_archer_wraith_step_exports, {
    arm: () => arm,
    default: () => phantom_archer_wraith_step_default,
    invalidate: () => invalidate,
    release: () => release
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/phantom-archer-wraith-step.ts
  var followUpActions = Object.freeze([
    "phantom_archer_shadow_stitch",
    "phantom_archer_soul_pierce",
    "phantom_archer_eclipse_shot"
  ]);
  var plan = Object.freeze({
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
    impact: "singleUnmarkedRangedHit"
  });
  function arm(previous, event, now, generation, duration, multiplier) {
    if (!event.moved || !event.bound || !event.ownerPresent || !event.usableBow) return previous;
    if (!Number.isSafeInteger(now) || now < 0 || generation.length === 0 || typeof duration !== "number" || !Number.isInteger(duration) || duration < 1 || duration > 400 || typeof multiplier !== "number" || !Number.isFinite(multiplier) || multiplier <= 0 || !Number.isSafeInteger(now + duration)) return previous;
    return Object.freeze({ generation, expiresAt: now + duration, multiplier });
  }
  function invalidate(grant, bound, ownerPresent) {
    return bound && ownerPresent ? grant : null;
  }
  function release(grant, event, now, baseDamageRatio) {
    if (!event.launched || !followUpActions.some((id) => id === event.action)) return { remaining: grant, arrow: null };
    const damageRatio = grant === null ? 0 : baseDamageRatio * grant.multiplier;
    const fired = grant !== null && Number.isSafeInteger(now) && now >= 0 && now < grant.expiresAt && event.bound && event.ownerPresent && event.usableBow && Number.isFinite(damageRatio) && damageRatio > 0;
    return { remaining: null, arrow: fired ? { generation: grant.generation, damageRatio } : null };
  }
  var hooks = { compileWraithStep: () => plan };
  var phantom_archer_wraith_step_default = defineSkill({ id: "phantom_archer_wraith_step", ...hooks });
  return __toCommonJS(phantom_archer_wraith_step_exports);
})();

return __astral_content.default;
})()
