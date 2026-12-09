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

  // astral-content:src/skills/hunter-fade-shot.ts
  var hunter_fade_shot_exports = {};
  __export(hunter_fade_shot_exports, {
    default: () => hunter_fade_shot_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-fade-shot.ts
  var definition = {
    version: 1,
    operation: "fanThenBackstep",
    parameters: {
      range: { key: "range", fallback: 9 },
      speed: { key: "projectileSpeed", fallback: 1.8 },
      padding: { key: "projectileHitRadius", fallback: 0.3 },
      damage: { key: "damageRatio", fallback: 0.384 },
      spread: { key: "spreadAngle", fallback: 30 },
      pellets: { key: "pelletCount", fallback: 9 },
      backstep: { key: "backstepVelocity", fallback: 1.35 }
    },
    fan: { maxSpread: 60, minPellets: 3, maxPellets: 9 },
    trail: { eyeOffset: 1.47, spacing: 0.35 },
    sound: { volume: 1, pitch: 0.85 }
  };
  var hooks = { compileFadeShot: () => definition };
  var hunter_fade_shot_default = defineSkill({ id: "hunter_fade_shot", ...hooks });
  return __toCommonJS(hunter_fade_shot_exports);
})();

return __astral_content.default;
})()
