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

  // astral-content:src/skills/sharpshooter-piercing-line.ts
  var sharpshooter_piercing_line_exports = {};
  __export(sharpshooter_piercing_line_exports, {
    default: () => sharpshooter_piercing_line_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/sharpshooter-piercing-line.ts
  var definition = {
    version: 1,
    operation: "directAndInheritedPiercingLine",
    parameters: {
      range: { key: "range", fallback: 23 },
      speed: { key: "projectileSpeed", fallback: 2 },
      padding: { key: "projectileHitRadius", fallback: 0.55 },
      damage: { key: "damageRatio", fallback: 1.5 },
      decay: { key: "pierceDecay", fallback: 0.8 },
      maxHits: { key: "maxHits", fallback: 3 }
    },
    direct: { volume: 1, pitch: 0.8, impactRadius: 0.55, impactPoints: 12, impactVolume: 0.8, pitchStep: 0.13 },
    inherited: { advance: 0.1, impactRadius: 0.3, impactPoints: 8 }
  };
  var hooks = { compilePiercingLine: () => definition };
  var sharpshooter_piercing_line_default = defineSkill({ id: "sharpshooter_piercing_line", ...hooks });
  return __toCommonJS(sharpshooter_piercing_line_exports);
})();

return __astral_content.default;
})()
