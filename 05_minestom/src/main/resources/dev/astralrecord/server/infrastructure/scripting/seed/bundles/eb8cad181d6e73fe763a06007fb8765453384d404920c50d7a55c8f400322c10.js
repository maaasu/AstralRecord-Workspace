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

  // astral-content:src/skills/sharpshooter-spreading-ambition.ts
  var sharpshooter_spreading_ambition_exports = {};
  __export(sharpshooter_spreading_ambition_exports, {
    default: () => sharpshooter_spreading_ambition_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-spreading-ambition.ts
  var policy = Object.freeze({
    version: 1,
    operation: "rangedSpreadExplosion",
    projectile: Object.freeze({
      range: "range",
      speed: "projectileSpeed",
      padding: "projectileHitRadius",
      count: "pelletCount",
      angle: "spreadAngle",
      trajectory: "straight",
      muzzleAdvance: 0.8
    }),
    impact: Object.freeze({
      trigger: "firstEntityOrBlockPerProjectile",
      onMiss: "none",
      recordDirectTarget: "excludeFromItsOwnSplash",
      separateProjectilesCanHitSameTarget: true,
      directDamage: "damageRatio",
      explosionDamage: "explosionDamageRatio",
      visibleRadius: "explosionRadius",
      maxSplashTargets: "maxExplosionTargets",
      attack: "RANGED",
      element: "NONE",
      anyConditionMultiplier: 2
    }),
    inherited: Object.freeze({
      grant: "commonGrantOnceOnAcceptedCast",
      normalProjectileCount: 5,
      normalSpreadAngle: 20,
      durationCost: "firstImpactIncludingBlockOrEvade",
      onMiss: "keepDuration",
      additionalResourceCost: false,
      inheritsExplosion: false
    }),
    presentation: "verdantBurst"
  });
  var hooks = { compileSpreadExplosion: () => policy };
  var sharpshooter_spreading_ambition_default = defineSkill({ id: "sharpshooter_spreading_ambition", ...hooks });
  return __toCommonJS(sharpshooter_spreading_ambition_exports);
})();

return __astral_content.default;
})()
