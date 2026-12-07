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

  // astral-content:src/skills/wizard-arcane-overload.ts
  var wizard_arcane_overload_exports = {};
  __export(wizard_arcane_overload_exports, {
    default: () => wizard_arcane_overload_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-arcane-overload.ts
  var definition = {
    version: 1,
    operation: "immediateNeutralMagicGroundBurst",
    manaPolicy: "atLeastThresholdBeforeSettlement",
    parameters: {
      threshold: { key: "manaThreshold", fallback: 0.6 },
      ratio: { key: "damageRatio", fallback: 3.8 },
      multiplier: { key: "empoweredMultiplier", fallback: 1.4 },
      radius: { key: "radius", fallback: 3.5 },
      limit: { key: "maxTargets", fallback: 5 },
      range: { key: "range", fallback: 16 }
    },
    blast: {
      particle: "explosion",
      height: 0.45,
      sound: "block.amethyst_block.resonate",
      volume: 1.1,
      normalPitch: 0.8,
      empoweredPitch: 1.3
    },
    waves: {
      frames: 4,
      interval: 2,
      primaryPoints: 24,
      secondaryPoints: 18,
      secondaryHeight: 0.24,
      secondaryScale: 0.78,
      normal: "enchant",
      empowered: "end_rod",
      secondary: "enchanted_hit"
    }
  };
  var hooks = { compileArcaneOverload: () => definition };
  var wizard_arcane_overload_default = defineSkill({ id: "wizard_arcane_overload", ...hooks });
  return __toCommonJS(wizard_arcane_overload_exports);
})();

return __astral_content.default;
})()
