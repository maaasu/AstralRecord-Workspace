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

  // astral-content:src/skills/adventurer-smash.ts
  var adventurer_smash_exports = {};
  __export(adventurer_smash_exports, {
    default: () => adventurer_smash_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-smash.ts
  var declaration = {
    version: 1,
    operation: "aimedSmashWithDelayedFixedImpact",
    tuning: {
      primaryRadius: 6,
      impactRadius: 3,
      damageRatio: 3.6,
      secondaryRatio: 0.576,
      secondaryKnockback: 1,
      impactDelayTicks: 8,
      maxSecondaryTargets: 8
    },
    ground: {
      originHeight: 0.85,
      forwardRange: 3,
      backstep: 0.5,
      probeDepth: 2.85,
      fallbackDepth: 8,
      contactLift: 0.05
    },
    cues: {
      swingSide: 1.8,
      swingHeight: 3,
      swingSpacing: 1.25,
      hitHeight: 0.5,
      ringFrames: 3,
      ringPoints: 8,
      swingVolume: 1,
      swingPitch: 0.65,
      hitVolume: 1.1,
      hitPitch: 0.7,
      knockbackLift: 0.25
    }
  };
  var hooks = { compileSmash: () => declaration };
  var adventurer_smash_default = defineSkill({ id: "adventurer_smash", ...hooks });
  return __toCommonJS(adventurer_smash_exports);
})();

return __astral_content.default;
})()
