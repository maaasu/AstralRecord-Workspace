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

  // astral-content:src/skills/swordmaster-riposte.ts
  var swordmaster_riposte_exports = {};
  __export(swordmaster_riposte_exports, {
    default: () => swordmaster_riposte_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-riposte.ts
  var definition = {
    version: 1,
    operation: "spendRiposteThenCone",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio", multiplier: "riposteMultiplier" },
    cooldown: { policy: "none" },
    finish: { radius: 0.8, points: 16 },
    sound: { volume: 0.8, empoweredPitch: 1.6, normalPitch: 1.1 }
  };
  var hooks = { compileRiposte: () => definition };
  var swordmaster_riposte_default = defineSkill({ id: "swordmaster_riposte", ...hooks });
  return __toCommonJS(swordmaster_riposte_exports);
})();

return __astral_content.default;
})()
