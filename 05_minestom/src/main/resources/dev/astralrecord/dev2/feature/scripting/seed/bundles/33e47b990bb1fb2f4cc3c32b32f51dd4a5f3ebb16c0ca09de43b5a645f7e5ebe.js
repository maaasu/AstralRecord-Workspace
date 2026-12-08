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

  // astral-content:src/skills/sharpshooter-fire-arrow.ts
  var sharpshooter_fire_arrow_exports = {};
  __export(sharpshooter_fire_arrow_exports, {
    default: () => sharpshooter_fire_arrow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/shared/elemental-arrow.ts
  var shared = Object.freeze({
    version: 1,
    operation: "rangedElementalArrow",
    projectile: Object.freeze({
      attack: "RANGED",
      trajectory: "straight",
      collision: "firstEntityOrBlock",
      range: "range",
      speed: "projectileSpeed",
      padding: "projectileHitRadius",
      damage: "damageRatio"
    }),
    direct: Object.freeze({
      chance: "conditionChance",
      durationTicks: "conditionDurationTicks",
      gate: "nonEvadedHpOrShieldDamage"
    }),
    inherited: Object.freeze({
      grant: "commonGrantOnceOnAcceptedCast",
      damage: "addToNormalAttack",
      extraProjectile: false,
      durationCost: "firstImpactIncludingBlockOrEvade",
      onNoImpact: "keepDuration",
      additionalResourceCost: false,
      chance: "inheritedConditionChance",
      durationTicks: "conditionDurationTicks",
      gate: "nonEvadedHpOrShieldDamage"
    })
  });
  function elementalArrowHooks(variant) {
    const policy = Object.freeze({ ...shared, ...variant });
    return { compileElementalArrow: () => policy };
  }

  // astral-content:src/skills/sharpshooter-fire-arrow.ts
  var hooks = elementalArrowHooks({
    element: "FIRE",
    condition: "BURNING",
    presentation: "fireArrow"
  });
  var sharpshooter_fire_arrow_default = defineSkill({ id: "sharpshooter_fire_arrow", ...hooks });
  return __toCommonJS(sharpshooter_fire_arrow_exports);
})();

return __astral_content.default;
})()
