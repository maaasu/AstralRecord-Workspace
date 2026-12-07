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

  // astral-content:src/skills/hunter-crash-arrow.ts
  var hunter_crash_arrow_exports = {};
  __export(hunter_crash_arrow_exports, {
    default: () => hunter_crash_arrow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-crash-arrow.ts
  var definition = {
    version: 1,
    operation: "straightRangedShieldBreak",
    parameters: {
      range: { key: "range", fallback: 14 },
      speed: { key: "projectileSpeed", fallback: 1.35 },
      padding: { key: "projectileHitRadius", fallback: 0.45 },
      damage: { key: "damageRatio", fallback: 0.45 },
      shield: { key: "shieldBreakMultiplier", fallback: 3 },
      superCritical: { key: "superStarCriticalChance", fallback: 50 }
    },
    launch: { volume: 1.15, pitch: 0.75 }
  };
  var hooks = { compileCrashArrow: () => definition };
  var hunter_crash_arrow_default = defineSkill({ id: "hunter_crash_arrow", ...hooks });
  return __toCommonJS(hunter_crash_arrow_exports);
})();

return __astral_content.default;
})()
