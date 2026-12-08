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

  // astral-content:src/skills/swordmaster-blade-tempest.ts
  var swordmaster_blade_tempest_exports = {};
  __export(swordmaster_blade_tempest_exports, {
    default: () => swordmaster_blade_tempest_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-blade-tempest.ts
  var definition = {
    version: 1,
    operation: "followingRotatingMeleePulses",
    hit: { radius: "radius", limit: "maxTargets", damage: "damageRatio" },
    cadence: { count: "hitCount", interval: "intervalTicks" },
    motion: { centerHeight: 0.8, quarterTurns: 1, riseOn: "even" },
    cues: { sweepPoints: 24, criticalRadius: 0.7, criticalPoints: 12 },
    slash: {
      bands: 2,
      segments: 12,
      halfAngle: 65,
      bandHeight: 0.14,
      rise: 1.1,
      volume: 0.8,
      risingPitch: 1.4,
      flatPitch: 0.9
    }
  };
  var hooks = { compileBladeTempest: () => definition };
  var swordmaster_blade_tempest_default = defineSkill({ id: "swordmaster_blade_tempest", ...hooks });
  return __toCommonJS(swordmaster_blade_tempest_exports);
})();

return __astral_content.default;
})()
