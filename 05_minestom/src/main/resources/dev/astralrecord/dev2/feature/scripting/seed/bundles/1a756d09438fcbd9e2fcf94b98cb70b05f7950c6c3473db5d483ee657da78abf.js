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

  // astral-content:src/skills/swordmaster-flame-lotus.ts
  var swordmaster_flame_lotus_exports = {};
  __export(swordmaster_flame_lotus_exports, {
    default: () => swordmaster_flame_lotus_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-flame-lotus.ts
  var definition = {
    version: 1,
    operation: "anchoredBurningPulses",
    pulse: { radius: "radius", limit: "maxTargets", damage: "damageRatio", count: "hitCount", interval: "intervalTicks" },
    condition: { type: "BURNING", chance: "conditionChance", duration: "conditionTicks" },
    rings: { centerHeight: 0.2, openingPoints: 40, pulsePoints: 28, pulseHeight: 0.3, heightStep: 0.25 },
    sound: { volume: 0.65, basePitch: 0.85, pitchStep: 0.2 }
  };
  var hooks = { compileFlameLotus: () => definition };
  var swordmaster_flame_lotus_default = defineSkill({ id: "swordmaster_flame_lotus", ...hooks });
  return __toCommonJS(swordmaster_flame_lotus_exports);
})();

return __astral_content.default;
})()
