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

  // astral-content:src/skills/phantom-archer-shadow-stitch.ts
  var phantom_archer_shadow_stitch_exports = {};
  __export(phantom_archer_shadow_stitch_exports, {
    default: () => phantom_archer_shadow_stitch_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/shared/phantom-mark-arrow.ts
  function phantomMarkArrow(action) {
    const shadow = action === "shadowStitch";
    const policy = Object.freeze({
      version: 1,
      operation: "phantomMarkArrow",
      action,
      projectile: Object.freeze({
        range: "range",
        speed: "projectileSpeed",
        padding: "projectileHitRadius",
        trajectory: "straight",
        maxHits: shadow ? 1 : "maxHits",
        stopAtBlock: true
      }),
      damage: Object.freeze({
        attack: "RANGED",
        element: "NONE",
        base: "damageRatio",
        reaction: shadow ? "none" : "markedAndWeakenedOrBlinded",
        markBase: shadow ? null : "markDamageRatio",
        conditionBonus: shadow ? null : "conditionBonusRatio",
        cursePassive: shadow ? null : "currentBoundCurseWeaving"
      }),
      onEffectiveHit: Object.freeze(shadow ? {
        mark: "addOneForOwner",
        condition: "WEAKNESS",
        conditionChance: "conditionChance",
        conditionDuration: "conditionTicks"
      } : { mark: "consumeOwnerMarks", condition: null }),
      phantom: Object.freeze({
        source: "boundWraithStep",
        trigger: "consumeEligibleReadyOnce",
        multiplier: "pinnedWraithStep",
        lateralOffset: 0.35,
        projectileLimit: 1,
        modifiesMarks: false,
        usesConditionBonus: false
      }),
      lifecycle: Object.freeze({ mode: "ownerAndBowRetained", blockImpact: "visualOnly" })
    });
    return { compilePhantomMarkArrow: () => policy };
  }

  // astral-content:src/skills/phantom-archer-shadow-stitch.ts
  var hooks = phantomMarkArrow("shadowStitch");
  var phantom_archer_shadow_stitch_default = defineSkill({ id: "phantom_archer_shadow_stitch", ...hooks });
  return __toCommonJS(phantom_archer_shadow_stitch_exports);
})();

return __astral_content.default;
})()
