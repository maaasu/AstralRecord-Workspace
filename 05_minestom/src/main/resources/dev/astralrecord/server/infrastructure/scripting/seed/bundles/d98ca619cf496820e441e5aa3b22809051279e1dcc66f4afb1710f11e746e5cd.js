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

  // astral-content:src/skills/swordmaster-star-cleave.ts
  var swordmaster_star_cleave_exports = {};
  __export(swordmaster_star_cleave_exports, {
    default: () => swordmaster_star_cleave_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-star-cleave.ts
  var definition = {
    version: 1,
    operation: "firstCriticalAnchoredBurst",
    strike: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio" },
    burst: {
      radius: "burstRadius",
      damage: "burstRatio",
      trigger: "firstCriticalOnly",
      delay: 1,
      anchorHeight: 0.8,
      rayCount: 8,
      tipHeight: 0.2,
      raySpacing: 0.5,
      ringPoints: 22
    },
    sound: { volume: 1, pitch: 1.5 }
  };
  var hooks = { compileStarCleave: () => definition };
  var swordmaster_star_cleave_default = defineSkill({ id: "swordmaster_star_cleave", ...hooks });
  return __toCommonJS(swordmaster_star_cleave_exports);
})();

return __astral_content.default;
})()
