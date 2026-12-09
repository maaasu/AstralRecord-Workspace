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

  // astral-content:src/skills/swordmaster-revenge-accel.ts
  var swordmaster_revenge_accel_exports = {};
  __export(swordmaster_revenge_accel_exports, {
    default: () => swordmaster_revenge_accel_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-revenge-accel.ts
  var definition = {
    version: 1,
    operation: "spendRiposteThenCone",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio", multiplier: "riposteMultiplier" },
    cooldown: { policy: "onEmpoweredDamage", first: "swordmaster_gale_reaper", second: "swordmaster_crimson_drive" },
    finish: { radius: 0.8, points: 16 },
    sound: { volume: 0.8, empoweredPitch: 1.6, normalPitch: 1.1 }
  };
  var hooks = { compileRiposte: () => definition };
  var swordmaster_revenge_accel_default = defineSkill({ id: "swordmaster_revenge_accel", ...hooks });
  return __toCommonJS(swordmaster_revenge_accel_exports);
})();

return __astral_content.default;
})()
