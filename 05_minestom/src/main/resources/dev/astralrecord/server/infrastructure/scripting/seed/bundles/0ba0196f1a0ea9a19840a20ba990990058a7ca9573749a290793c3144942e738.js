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

  // astral-content:src/skills/sharpshooter-phantom-shot.ts
  var sharpshooter_phantom_shot_exports = {};
  __export(sharpshooter_phantom_shot_exports, {
    default: () => sharpshooter_phantom_shot_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-phantom-shot.ts
  var policy = Object.freeze({
    version: 1,
    operation: "rangedSuccessiveHitVolley",
    parameters: Object.freeze({
      range: "range",
      speed: "projectileSpeed",
      padding: "projectileHitRadius",
      damage: "damageRatio",
      count: "shotCount",
      intervalTicks: "shotIntervalTicks",
      windowTicks: "successiveHitWindowTicks",
      recoveryRatio: "resourceRecoveryRatio"
    }),
    launch: Object.freeze({
      aim: "liveAtEachShot",
      owner: "sameActiveCastAndInstance",
      collision: "firstEntityOrBlock"
    }),
    hit: Object.freeze({
      attack: "RANGED",
      element: "NONE",
      recovery: "nonEvadedHpOrShieldDamage",
      scope: "sameCast",
      window: "inclusiveSincePreviousEffectiveHit",
      recoveryBase: "currentMaximum",
      resources: Object.freeze(["MP", "ENG"])
    }),
    accepted: Object.freeze({ inheritance: "commonGrantOnce" }),
    cooldown: Object.freeze({
      trigger: "anyActiveInheritanceAtCast",
      operation: "doubleBaseBeforeReduction"
    })
  });
  var hooks = { compilePhantomShot: () => policy };
  var sharpshooter_phantom_shot_default = defineSkill({ id: "sharpshooter_phantom_shot", ...hooks });
  return __toCommonJS(sharpshooter_phantom_shot_exports);
})();

return __astral_content.default;
})()
