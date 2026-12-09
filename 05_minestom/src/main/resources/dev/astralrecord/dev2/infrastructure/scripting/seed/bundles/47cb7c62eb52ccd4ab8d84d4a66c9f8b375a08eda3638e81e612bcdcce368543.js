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

  // astral-content:src/skills/sharpshooter-glacial-trap.ts
  var sharpshooter_glacial_trap_exports = {};
  __export(sharpshooter_glacial_trap_exports, {
    default: () => sharpshooter_glacial_trap_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-glacial-trap.ts
  var field = Object.freeze({
    attack: "RANGED",
    element: "ICE",
    selection: "visibleSphere",
    radius: "radius",
    maxTargets: "maxTargets",
    damage: "damageRatio",
    armTicks: 12,
    condition: Object.freeze({
      type: "FROZEN",
      chance: "conditionChance",
      durationTicks: "conditionTicks",
      gate: "nonEvadedHpOrShieldDamage"
    })
  });
  var policy = Object.freeze({
    version: 1,
    operation: "delayedGroundTrap",
    direct: Object.freeze({ anchor: "groundUnderAim", range: "range" }),
    inherited: Object.freeze({
      anchor: "effectiveMobImpact",
      multiplier: "inheritanceMastery",
      grant: "commonGrantOnceOnAcceptedCast"
    }),
    field,
    lifecycle: Object.freeze({ anchor: "fixedInCapturedInstance", cancel: "ownerLeavesOrDies" }),
    presentation: "frostTrap"
  });
  var hooks = { compileGroundTrap: () => policy };
  var sharpshooter_glacial_trap_default = defineSkill({ id: "sharpshooter_glacial_trap", ...hooks });
  return __toCommonJS(sharpshooter_glacial_trap_exports);
})();

return __astral_content.default;
})()
