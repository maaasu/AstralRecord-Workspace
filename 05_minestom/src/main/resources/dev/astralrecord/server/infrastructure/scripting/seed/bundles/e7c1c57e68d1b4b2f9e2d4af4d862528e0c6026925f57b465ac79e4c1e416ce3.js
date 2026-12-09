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

  // astral-content:src/skills/swordmaster-thunder-line.ts
  var swordmaster_thunder_line_exports = {};
  __export(swordmaster_thunder_line_exports, {
    default: () => swordmaster_thunder_line_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-thunder-line.ts
  var declaration = {
    version: 1,
    operation: "instantClippedThunderLine",
    tuning: {
      range: 8,
      hitRadius: 1,
      maxTargets: 5,
      damageRatio: 4,
      conditionChance: 70,
      conditionTicks: 100
    },
    cues: { spacing: 0.22, impactVolume: 0.55, impactPitch: 1.6 }
  };
  var hooks = { compileThunderLine: () => declaration };
  var swordmaster_thunder_line_default = defineSkill({ id: "swordmaster_thunder_line", ...hooks });
  return __toCommonJS(swordmaster_thunder_line_exports);
})();

return __astral_content.default;
})()
