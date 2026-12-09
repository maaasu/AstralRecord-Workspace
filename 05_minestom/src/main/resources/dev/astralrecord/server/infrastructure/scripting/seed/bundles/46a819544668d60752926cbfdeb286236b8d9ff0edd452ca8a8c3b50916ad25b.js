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

  // astral-content:src/skills/mage-fireball.ts
  var mage_fireball_exports = {};
  __export(mage_fireball_exports, {
    default: () => mage_fireball_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/mage-fireball.ts
  var definition = {
    version: 1,
    operation: "fireProjectileWithContactSplash",
    parameters: {
      range: { key: "range", fallback: 16 },
      radius: { key: "radius", fallback: 2.25 },
      ratio: { key: "damageRatio", fallback: 1.32 },
      maxTargets: { key: "maxTargets", fallback: 4 },
      speed: { key: "projectileSpeed", fallback: 1.45 },
      padding: { key: "projectileHitRadius", fallback: 0.45 }
    },
    projectile: { trail: "flame", contact: "flame" },
    launch: { sound: "entity.blaze.shoot", volume: 1, pitch: 1.05 },
    impact: {
      targetCenter: "contact",
      blockCenter: "lastVisiblePoint",
      rangeExhausted: "none",
      order: "explosionThenRingThenNearestFireDamageThenSound",
      points: 18,
      sound: "entity.generic.explode",
      volume: 0.5,
      pitch: 1.55
    }
  };
  var hooks = { compileFireball: () => definition };
  var mage_fireball_default = defineSkill({ id: "mage_fireball", ...hooks });
  return __toCommonJS(mage_fireball_exports);
})();

return __astral_content.default;
})()
