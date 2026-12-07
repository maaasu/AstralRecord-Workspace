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

  // astral-content:src/skills/paladin-holy-smash.ts
  var paladin_holy_smash_exports = {};
  __export(paladin_holy_smash_exports, {
    default: () => paladin_holy_smash_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-holy-smash.ts
  var definition = {
    version: 1,
    operation: "meleeConeWithOwnFieldBonus",
    target: "nearestVisibleHostiles",
    hit: "meleeNoneWithDivineChaserOnDamage",
    fieldBonus: "ownFieldNonEvadedEachRecoverOnceAndOverrideCooldown",
    parameters: {
      range: { key: "range", fallback: 6 },
      angle: { key: "targetAngle", fallback: 60 },
      limit: { key: "maxTargets", fallback: 5 },
      hitRatio: { key: "damageRatio", fallback: 0.025 },
      defense: { key: "defenseReductionRatio", fallback: 30 },
      defenseTicks: { key: "defenseDebuffDurationTicks", fallback: 20 },
      energy: { key: "energyRecoveryAmount", fallback: 35 },
      cooldown: { key: "reducedCooldownTicks", fallback: 60 }
    },
    slash: { height: -0.25, rangeScale: 0.9, angleScale: 0.42, points: 22, particle: "endRod" },
    defenseRing: { radius: 0.7, points: 16, particle: "smoke" }
  };
  var hooks = { compileHolySmash: () => definition };
  var paladin_holy_smash_default = defineSkill({ id: "paladin_holy_smash", ...hooks });
  return __toCommonJS(paladin_holy_smash_exports);
})();

return __astral_content.default;
})()
