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

  // astral-content:src/skills/wizard-storm-chain.ts
  var wizard_storm_chain_exports = {};
  __export(wizard_storm_chain_exports, {
    default: () => wizard_storm_chain_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-storm-chain.ts
  var declaration = {
    version: 1,
    operation: "aimedSequentialStormChain",
    tuning: {
      range: 16,
      hitRadius: 0.5,
      chainRadius: 4,
      damageRatio: 2,
      conditionChance: 70,
      conditionTicks: 120,
      maxTargets: 4
    },
    cues: {
      delayTicks: 1,
      missSpacing: 0.3,
      hopSpacing: 0.25,
      ringRadius: 0.42,
      ringPoints: 10,
      hitVolume: 0.55,
      hitPitch: 1.35
    }
  };
  var hooks = { compileStormChain: () => declaration };
  var wizard_storm_chain_default = defineSkill({ id: "wizard_storm_chain", ...hooks });
  return __toCommonJS(wizard_storm_chain_exports);
})();

return __astral_content.default;
})()
