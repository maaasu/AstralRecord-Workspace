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

  // astral-content:src/skills/paladin-shield-impact.ts
  var paladin_shield_impact_exports = {};
  __export(paladin_shield_impact_exports, {
    default: () => paladin_shield_impact_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-shield-impact.ts
  var definition = {
    version: 1,
    operation: "shieldImpactDefenseDown",
    keys: { radius: "radius", damage: "damageRatio", reduction: "defenseReductionRatio", duration: "defenseDebuffDurationTicks" },
    flash: { height: 1, ringHeight: -0.85, rings: 5, ringBasePoints: 12, ringStepPoints: 4 },
    debuff: { top: 0.9, bottom: -0.4, spacing: 0.2 },
    sounds: { strikeVolume: 0.85, strikePitch: 0.85, shieldVolume: 0.75, shieldPitch: 0.8 }
  };
  var hooks = { compileShieldImpact: () => definition };
  var paladin_shield_impact_default = defineSkill({ id: "paladin_shield_impact", ...hooks });
  return __toCommonJS(paladin_shield_impact_exports);
})();

return __astral_content.default;
})()
