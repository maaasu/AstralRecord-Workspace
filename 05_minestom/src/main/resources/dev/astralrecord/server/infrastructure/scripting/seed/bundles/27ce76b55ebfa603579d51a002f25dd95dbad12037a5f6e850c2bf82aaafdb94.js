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

  // astral-content:src/skills/hunter-spell-step.ts
  var hunter_spell_step_exports = {};
  __export(hunter_spell_step_exports, {
    armedUntil: () => armedUntil,
    consumeFree: () => consumeFree,
    default: () => hunter_spell_step_default,
    quoteFree: () => quoteFree
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-spell-step.ts
  var rule = Object.freeze({
    schemaVersion: 1,
    arm: "acceptedRangedCast",
    windowParam: "windowTicks",
    deadline: "exclusive",
    consume: "afterSuccessfulGroundSpend"
  });
  function armedUntil(event, now, configuredWindow, legacyWindow) {
    if (!event.accepted || !event.ranged || !event.bound || !event.sourcePresent || !Number.isSafeInteger(now) || now < 0) return null;
    const numeric = typeof configuredWindow === "number" && Number.isFinite(configuredWindow) ? configuredWindow : legacyWindow;
    const deadline = now + Math.trunc(numeric);
    return Number.isSafeInteger(deadline) ? deadline : null;
  }
  function quoteFree(until, now, eligibility) {
    return until !== null && Number.isSafeInteger(now) && now >= 0 && until > now && eligibility.bound && eligibility.stateOwnerPresent && eligibility.sourcePresent;
  }
  function consumeFree(until, now, eligibility, quotedFree, groundSpendSucceeded) {
    return quotedFree && groundSpendSucceeded && quoteFree(until, now, eligibility);
  }
  var hooks = { compileHunterSpellStep: () => rule };
  var hunter_spell_step_default = defineSkill({ id: "hunter_spell_step", ...hooks });
  return __toCommonJS(hunter_spell_step_exports);
})();

return __astral_content.default;
})()
