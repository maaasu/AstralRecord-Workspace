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

  // astral-content:src/skills/wizard-arcane-lance.ts
  var wizard_arcane_lance_exports = {};
  __export(wizard_arcane_lance_exports, {
    default: () => wizard_arcane_lance_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-arcane-lance.ts
  var definition = {
    version: 1,
    operation: "neutralMagicLineBeforeVisuals",
    parameters: {
      range: { key: "range", fallback: 20 },
      ratio: { key: "damageRatio", fallback: 3.2 },
      padding: { key: "hitRadius", fallback: 0.3 },
      maxTargets: { key: "maxTargets", fallback: 3 }
    },
    muzzle: { particle: "enchant", maximumAdvance: 0.5, radius: 0.48 },
    cadence: { interval: 2, travelFrames: 6, terminalFrames: 3 },
    helix: {
      strandOrder: "enchantElectricSparkEndRod",
      segments: 8,
      minimumDepth: 1,
      visibleLength: 5,
      taperLength: 0.85,
      amplitude: 0.46,
      period: 3
    },
    tip: { particle: "end_rod", maximumRetreat: 0.12, radius: 0.24, growth: 0.18 }
  };
  var hooks = { compileArcaneLance: () => definition };
  var wizard_arcane_lance_default = defineSkill({ id: "wizard_arcane_lance", ...hooks });
  return __toCommonJS(wizard_arcane_lance_exports);
})();

return __astral_content.default;
})()
