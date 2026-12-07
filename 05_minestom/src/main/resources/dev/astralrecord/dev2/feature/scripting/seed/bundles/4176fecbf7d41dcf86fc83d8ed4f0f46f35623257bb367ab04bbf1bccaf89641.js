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

  // astral-content:src/skills/swordsman-shield-drain.ts
  var swordsman_shield_drain_exports = {};
  __export(swordsman_shield_drain_exports, {
    default: () => swordsman_shield_drain_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-shield-drain.ts
  var definition = {
    version: 1,
    operation: "meleeShieldDrainCone",
    targets: { range: "range", angle: "targetAngle", limit: "maxTargets" },
    strike: { ratio: "damageRatio", multiplier: "shieldBreakMultiplier", absorb: "shieldAbsorbRatio" },
    fan: { forwardOffset: 0.35, height: -0.25, near: 0.25, inner: 0.5, outer: 0.75, far: 1, points: 18 },
    transfer: { frames: 4, height: 1, ringRadius: 0.85, ringPoints: 18 },
    sounds: { sweepVolume: 1, sweepPitch: 1.1, arrivalVolume: 0.8, arrivalPitch: 1.2 }
  };
  var hooks = { compileShieldDrain: () => definition };
  var swordsman_shield_drain_default = defineSkill({ id: "swordsman_shield_drain", ...hooks });
  return __toCommonJS(swordsman_shield_drain_exports);
})();

return __astral_content.default;
})()
