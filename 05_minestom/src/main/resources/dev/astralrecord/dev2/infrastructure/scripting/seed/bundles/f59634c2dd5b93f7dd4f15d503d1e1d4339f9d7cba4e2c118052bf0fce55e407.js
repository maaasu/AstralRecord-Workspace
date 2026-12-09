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

  // astral-content:src/skills/paladin-holy-smite.ts
  var paladin_holy_smite_exports = {};
  __export(paladin_holy_smite_exports, {
    default: () => paladin_holy_smite_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-holy-smite.ts
  var declaration = {
    version: 1,
    operation: "holySmitePillar",
    pillar: {
      durationTicks: 20,
      impactIntervalTicks: 20,
      maxTargets: 1,
      radius: 1.5,
      pillarHeight: 5,
      damageRatio: 0.5,
      slashRingRadius: 1
    },
    weakness: { weaknessChance: 5, weaknessDurationTicks: 100, weaknessStrength: 1 },
    cues: {
      idleInterval: 4,
      idleSpacing: 0.45,
      idleRingHeight: 0.08,
      idleRingRadius: 1.15,
      idleRingPoints: 24,
      hitSpacing: 0.3,
      slashRingPoints: 20
    }
  };
  var hooks = { compileHolySmite: () => declaration };
  var paladin_holy_smite_default = defineSkill({ id: "paladin_holy_smite", ...hooks });
  return __toCommonJS(paladin_holy_smite_exports);
})();

return __astral_content.default;
})()
