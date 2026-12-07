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

  // astral-content:src/skills/wizard-rime-nova.ts
  var wizard_rime_nova_exports = {};
  __export(wizard_rime_nova_exports, {
    default: () => wizard_rime_nova_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-rime-nova.ts
  var definition = {
    version: 1,
    operation: "fixedOriginRimeWaves",
    defaults: {
      radius: 8,
      ratio: 2.2,
      burningMultiplier: 1.4,
      conditionChance: 100,
      frozenTicks: 40,
      chilledTicks: 120,
      maxTargets: 8
    },
    waves: {
      centerHeight: 0.6,
      frames: 9,
      hitFrames: 5,
      interval: 2,
      snowPoints: 28,
      rodPoints: 18,
      rodHeight: 0.28
    },
    sigil: {
      spokes: 6,
      down: 0.52,
      length: 1.76,
      spacing: 0.2,
      branchAt: 1.3,
      branchLength: 0.5,
      branchSpacing: 0.18
    },
    crystals: {
      count: 6,
      width: 0.22,
      height: 0.68,
      baseLift: 0.15,
      lift: 0.45,
      yawStep: 0.2,
      tilt: 0.1
    },
    sounds: {
      startVolume: 1.2,
      startPitch: 0.65,
      waveVolume: 1,
      wavePitch: 1.65,
      steamVolume: 0.45,
      steamPitch: 1.6
    }
  };
  var hooks = { compileRimeNova: () => definition };
  var wizard_rime_nova_default = defineSkill({ id: "wizard_rime_nova", ...hooks });
  return __toCommonJS(wizard_rime_nova_exports);
})();

return __astral_content.default;
})()
