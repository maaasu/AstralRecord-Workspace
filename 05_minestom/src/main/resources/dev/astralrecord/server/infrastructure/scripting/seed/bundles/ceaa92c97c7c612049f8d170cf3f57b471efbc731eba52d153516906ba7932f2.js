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

  // astral-content:src/skills/adventurer-meditation.ts
  var adventurer_meditation_exports = {};
  __export(adventurer_meditation_exports, {
    default: () => adventurer_meditation_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-meditation.ts
  var policy = Object.freeze({
    schemaVersion: 1,
    chargeTicks: "chargeTicks",
    durationTicks: "activeDurationTicks",
    initialMultiplier: "initialRegenMultiplier",
    multiplierIncrement: "regenMultiplierIncrement",
    stepTicks: 20,
    movementBonus: 1.2,
    refillMana: true,
    refillEnergy: true
  });
  var hooks = { compileMeditation: () => policy };
  var adventurer_meditation_default = defineSkill({ id: "adventurer_meditation", ...hooks });
  return __toCommonJS(adventurer_meditation_exports);
})();

return __astral_content.default;
})()
