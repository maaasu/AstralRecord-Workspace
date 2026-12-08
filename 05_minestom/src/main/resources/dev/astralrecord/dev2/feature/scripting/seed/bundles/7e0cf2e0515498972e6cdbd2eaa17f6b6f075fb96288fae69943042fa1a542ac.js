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

  // astral-content:src/skills/swordsman-flame-rush.ts
  var swordsman_flame_rush_exports = {};
  __export(swordsman_flame_rush_exports, {
    default: () => swordsman_flame_rush_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-flame-rush.ts
  var definition = {
    version: 1,
    operation: "flameRushTwoHitsOnInitialTargets",
    defaults: {
      range: 6,
      targetAngle: 60,
      maxTargets: 5,
      firstRatio: 0.78,
      secondRatio: 0.9,
      secondHitDelayTicks: 4,
      burningChance: 0,
      burningDurationTicks: 100
    },
    sweep: {
      originForward: 0.4,
      originDown: 0.3,
      rangeForFullVisual: 6,
      maxAngle: 55,
      angleSpan: 110,
      frames: 6,
      points: 6,
      radii: [1.6, 2.7, 3.8],
      volume: 1.1,
      pitch: 1.2
    },
    strike: { down: 1.2, up: 1.8, spacing: 0.2, volume: 1, pitch: 1.35 }
  };
  var hooks = { compileFlameRush: () => definition };
  var swordsman_flame_rush_default = defineSkill({ id: "swordsman_flame_rush", ...hooks });
  return __toCommonJS(swordsman_flame_rush_exports);
})();

return __astral_content.default;
})()
