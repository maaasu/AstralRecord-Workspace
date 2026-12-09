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

  // astral-content:src/skills/sharpshooter-thermal-break.ts
  var sharpshooter_thermal_break_exports = {};
  __export(sharpshooter_thermal_break_exports, {
    default: () => sharpshooter_thermal_break_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-thermal-break.ts
  var policy = Object.freeze({
    version: 1,
    operation: "rangedSplitElementImpact",
    projectile: Object.freeze({
      range: "range",
      speed: "projectileSpeed",
      padding: "projectileHitRadius",
      trajectory: "straight",
      collision: "firstEntityOrBlock"
    }),
    damage: Object.freeze({
      attack: "RANGED",
      base: "damageRatio",
      conditionBonus: "statusBonusRatio",
      matchAny: Object.freeze(["BURNING", "FROZEN"]),
      split: Object.freeze({ FIRE: 0.5, ICE: 0.5 })
    }),
    inherited: Object.freeze({
      anchor: "effectiveMobImpact",
      target: "sameLivingTarget",
      multiplier: "inheritanceMastery",
      grant: "commonGrantOnceOnAcceptedCast"
    }),
    presentation: Object.freeze({ style: "thermalParadox", impact: "entityOrBlock" })
  });
  var hooks = { compileSplitElementImpact: () => policy };
  var sharpshooter_thermal_break_default = defineSkill({ id: "sharpshooter_thermal_break", ...hooks });
  return __toCommonJS(sharpshooter_thermal_break_exports);
})();

return __astral_content.default;
})()
