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

  // astral-content:src/skills/adventurer-blast-arrow.ts
  var adventurer_blast_arrow_exports = {};
  __export(adventurer_blast_arrow_exports, {
    default: () => adventurer_blast_arrow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-blast-arrow.ts
  var definition = {
    version: 1,
    operation: "impactAndInheritedBlast",
    parameters: {
      range: { key: "range", fallback: 14 },
      speed: { key: "projectileSpeed", fallback: 1.35 },
      padding: { key: "projectileHitRadius", fallback: 0.45 },
      radius: { key: "radius", fallback: 4.5 },
      damage: { key: "damageRatio", fallback: 1.74 },
      limit: { key: "maxTargets", fallback: 6 }
    },
    launch: { volume: 1.15, pitch: 0.9 },
    direct: { points: 18, hitVolume: 0.9, hitPitch: 0.85, blastVolume: 0.55, blastPitch: 1.65 },
    inherited: { points: 24, blastVolume: 0.9, blastPitch: 1 }
  };
  var hooks = { compileBlastArrow: () => definition };
  var adventurer_blast_arrow_default = defineSkill({ id: "adventurer_blast_arrow", ...hooks });
  return __toCommonJS(adventurer_blast_arrow_exports);
})();

return __astral_content.default;
})()
