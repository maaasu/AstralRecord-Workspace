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

  // astral-content:src/skills/swordmaster-serene-mend.ts
  var swordmaster_serene_mend_exports = {};
  __export(swordmaster_serene_mend_exports, {
    default: () => swordmaster_serene_mend_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-serene-mend.ts
  var definition = {
    version: 1,
    operation: "healAndPrepareRiposte",
    recovery: { health: "healHpRatio", bonusHealth: "riposteHealHpRatio", energy: "energyRecovery", gain: "riposteGain" },
    rings: { centerHeight: 0.3, frames: 4, interval: 3, heightStep: 0.35, baseRadius: 1.2, radiusStep: 0.18, points: 28 },
    sound: { volume: 1, reinforcedPitch: 1.5, normalPitch: 0.9 }
  };
  var hooks = { compileSereneMend: () => definition };
  var swordmaster_serene_mend_default = defineSkill({ id: "swordmaster_serene_mend", ...hooks });
  return __toCommonJS(swordmaster_serene_mend_exports);
})();

return __astral_content.default;
})()
