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

  // astral-content:src/skills/swordmaster-heartseeker.ts
  var swordmaster_heartseeker_exports = {};
  __export(swordmaster_heartseeker_exports, {
    default: () => swordmaster_heartseeker_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-heartseeker.ts
  var definition = {
    version: 1,
    operation: "nearestVisibleExecute",
    strike: {
      range: "range",
      padding: "hitRadius",
      damage: "damageRatio",
      threshold: "executeThreshold",
      multiplier: "executeMultiplier"
    },
    heal: { trigger: "directDefeat", ratio: "healHpRatio" },
    impact: { height: 0.9, trailSpacing: 0.23, volume: 0.85, pitch: 1.3 }
  };
  var hooks = { compileHeartseeker: () => definition };
  var swordmaster_heartseeker_default = defineSkill({ id: "swordmaster_heartseeker", ...hooks });
  return __toCommonJS(swordmaster_heartseeker_exports);
})();

return __astral_content.default;
})()
