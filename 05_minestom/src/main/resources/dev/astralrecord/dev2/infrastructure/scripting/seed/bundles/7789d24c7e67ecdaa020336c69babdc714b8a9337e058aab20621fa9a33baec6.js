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

  // astral-content:src/skills/sharpshooter-inheritance-mastery.ts
  var sharpshooter_inheritance_mastery_exports = {};
  __export(sharpshooter_inheritance_mastery_exports, {
    default: () => sharpshooter_inheritance_mastery_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-inheritance-mastery.ts
  var policy = Object.freeze({
    version: 2,
    normalBowDamageMultiplierParameter: "normalAttackDamageMultiplier",
    inheritedSkillDamageMultiplierParameter: "inheritedSkillDamageMultiplier",
    inheritanceRulesParameter: "inheritanceBuffs",
    consumeSourceSkillResourcesByDefault: true,
    inheritanceOrder: "masterOrder",
    impactGates: Object.freeze({
      hunter_crash_arrow: "liveTarget",
      sharpshooter_piercing_line: "effectiveLiveTarget",
      sharpshooter_thermal_break: "effectiveLiveTarget",
      sharpshooter_ricochet_arrow: "effectiveLiveTarget",
      sharpshooter_glacial_trap: "effectiveLiveTarget"
    })
  });
  var hooks = { compileInheritanceMastery: () => policy };
  var sharpshooter_inheritance_mastery_default = defineSkill({ id: "sharpshooter_inheritance_mastery", ...hooks });
  return __toCommonJS(sharpshooter_inheritance_mastery_exports);
})();

return __astral_content.default;
})()
