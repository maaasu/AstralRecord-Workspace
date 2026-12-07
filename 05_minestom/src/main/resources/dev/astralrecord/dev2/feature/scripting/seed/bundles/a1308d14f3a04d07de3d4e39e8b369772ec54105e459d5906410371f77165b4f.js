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

  // astral-content:src/skills/swordmaster-crescent-duet.ts
  var swordmaster_crescent_duet_exports = {};
  __export(swordmaster_crescent_duet_exports, {
    default: () => swordmaster_crescent_duet_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-crescent-duet.ts
  var definition = {
    version: 1,
    operation: "twoLiveAimSlashes",
    hit: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio" },
    first: { delayTicks: 1, particle: "PORTAL", rise: 0, pitch: 0.9 },
    follow: {
      interval: "intervalTicks",
      multiplier: "criticalMultiplier",
      condition: "anyFirstStrikeCritical",
      normal: { particle: "PORTAL", rise: 1.1, pitch: 1.4 },
      empowered: { particle: "CRIT", rise: 1.1, pitch: 1.4 }
    },
    shape: { bands: 2, segments: 12, halfAngle: 65, bandHeight: 0.14, volume: 0.8 }
  };
  var hooks = { compileCrescentDuet: () => definition };
  var swordmaster_crescent_duet_default = defineSkill({ id: "swordmaster_crescent_duet", ...hooks });
  return __toCommonJS(swordmaster_crescent_duet_exports);
})();

return __astral_content.default;
})()
