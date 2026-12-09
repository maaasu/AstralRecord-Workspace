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

  // astral-content:src/skills/sharpshooter-ricochet-arrow.ts
  var sharpshooter_ricochet_arrow_exports = {};
  __export(sharpshooter_ricochet_arrow_exports, {
    default: () => sharpshooter_ricochet_arrow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-ricochet-arrow.ts
  var recipe = {
    version: 1,
    operation: "rangedRicochet",
    shot: { range: "range", speed: "projectileSpeed", padding: "projectileHitRadius", volume: 0.9, pitch: 1.2 },
    bounce: { damage: "damageRatio", radius: "bounceRadius", count: "bounceCount", decay: "bounceDecay" },
    direct: {
      delay: 3,
      candidates: 10,
      anchor: "FEET_PLUS_ONE",
      visibility: "DESTINATION",
      maxBounces: 4,
      capDecay: "ONE",
      spacing: 0.25,
      impact: "PARTICLE_AND_SOUND",
      volume: 0.7,
      pitchStep: 0.15
    },
    inherited: {
      delay: 3,
      candidates: 24,
      anchor: "BODY_CENTER",
      visibility: "SPHERE",
      spacing: 0.3,
      impact: "NONE"
    }
  };
  var hooks = { compileRicochetArrow: () => recipe };
  var sharpshooter_ricochet_arrow_default = defineSkill({ id: "sharpshooter_ricochet_arrow", ...hooks });
  return __toCommonJS(sharpshooter_ricochet_arrow_exports);
})();

return __astral_content.default;
})()
