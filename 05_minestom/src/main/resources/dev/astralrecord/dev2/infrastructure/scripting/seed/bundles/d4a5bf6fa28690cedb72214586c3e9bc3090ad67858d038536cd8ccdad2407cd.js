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

  // astral-content:src/skills/swordsman-bastion-strike.ts
  var swordsman_bastion_strike_exports = {};
  __export(swordsman_bastion_strike_exports, {
    default: () => swordsman_bastion_strike_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-bastion-strike.ts
  var plan = Object.freeze({
    version: 1,
    trigger: "livingSourceShieldBreak",
    operation: "negateAndRefillOnAimedHit",
    target: "nearestOnAim",
    masterRange: "range",
    masterDamageRatio: "damageRatio",
    masterManaThreshold: "levelFiveRequiredManaRatio",
    masterConsumeAllMana: "consumeAllCurrentMana",
    reducedManaFromLevel: 5,
    earlierManaRatio: 1,
    manaEpsilon: 1e-6,
    legacyRange: 6,
    legacyDamageRatio: 1.875,
    legacyReducedManaRatio: 0.8,
    trailSpacing: 0.2,
    soundVolume: 0.9,
    soundPitch: 0.85
  });
  var hooks = { compileBastionStrike: () => plan };
  var swordsman_bastion_strike_default = defineSkill({ id: "swordsman_bastion_strike", ...hooks });
  return __toCommonJS(swordsman_bastion_strike_exports);
})();

return __astral_content.default;
})()
