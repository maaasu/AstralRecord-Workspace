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

  // astral-content:src/skills/phantom-archer-spectral-attunement.ts
  var phantom_archer_spectral_attunement_exports = {};
  __export(phantom_archer_spectral_attunement_exports, {
    default: () => phantom_archer_spectral_attunement_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/phantom-archer-spectral-attunement.ts
  var declaration = {
    version: 1,
    operation: "addSharedSpectralMark",
    phase: "effectiveNormalBowHit",
    presentation: "spectralResonance"
  };
  var hooks = { compileSpectralAttunement: () => declaration };
  var phantom_archer_spectral_attunement_default = defineSkill({ id: "phantom_archer_spectral_attunement", ...hooks });
  return __toCommonJS(phantom_archer_spectral_attunement_exports);
})();

return __astral_content.default;
})()
