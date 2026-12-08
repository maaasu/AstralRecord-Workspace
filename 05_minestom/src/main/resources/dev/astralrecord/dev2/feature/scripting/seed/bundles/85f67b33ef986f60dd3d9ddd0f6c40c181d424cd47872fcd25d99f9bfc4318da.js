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

  // astral-content:src/skills/mage-frost-ball.ts
  var mage_frost_ball_exports = {};
  __export(mage_frost_ball_exports, {
    default: () => mage_frost_ball_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/mage-frost-ball.ts
  var declaration = {
    version: 1,
    operation: "iceProjectileWithContactFreezeSplash",
    parameters: {
      range: { key: "range", fallback: 16 },
      radius: { key: "radius", fallback: 2.25 },
      ratio: { key: "damageRatio", fallback: 0.45 },
      maxTargets: { key: "maxTargets", fallback: 4 },
      speed: { key: "projectileSpeed", fallback: 1.45 },
      padding: { key: "projectileHitRadius", fallback: 0.45 },
      chance: { key: "freezeChance", fallback: 75 },
      duration: { key: "freezeDurationTicks", fallback: 40 }
    },
    projectile: { trail: "snowflake", contact: "snowflake", prism: "ice" },
    launch: { sound: "block.glass.break", volume: 0.8, pitch: 1.25 },
    impact: {
      targetCenter: "contact",
      blockCenter: "lastVisiblePoint",
      rangeExhausted: "none",
      condition: "frozenAfterReportedDamage",
      order: "snowPointThenRingThenSoundThenNearestIceDamage",
      points: 24,
      sound: "block.glass.break",
      volume: 0.75,
      pitch: 0.85
    }
  };
  var hooks = { compileFrostBall: () => declaration };
  var mage_frost_ball_default = defineSkill({ id: "mage_frost_ball", ...hooks });
  return __toCommonJS(mage_frost_ball_exports);
})();

return __astral_content.default;
})()
