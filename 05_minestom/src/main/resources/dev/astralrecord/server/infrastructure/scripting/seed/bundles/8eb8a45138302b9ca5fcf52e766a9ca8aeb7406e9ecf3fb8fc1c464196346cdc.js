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

  // astral-content:src/skills/wizard-self-heal.ts
  var wizard_self_heal_exports = {};
  __export(wizard_self_heal_exports, {
    default: () => wizard_self_heal_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-self-heal.ts
  var declarative = {
    compileSelfHeal: () => ({
      schemaVersion: 1,
      phase: "selfHealBeforeSettlement",
      target: "self",
      percentKey: "healPercent",
      fallbackPercent: 25,
      // Legacy fallback only. The normal value is read from the resolved API master.
      capPercent: 100,
      initialRingParticle: "end_rod",
      initialRingRadius: 0.8,
      initialRingPoints: 28,
      initialPointParticle: "heart",
      initialPointHeight: 1,
      recoveredLineParticle: "end_rod",
      recoveredLineHeight: 1.8,
      recoveredLineStep: 0.35,
      recoveredSound: "block.beacon.activate",
      recoveredSoundVolume: 0.4,
      recoveredSoundPitch: 1.45
    })
  };
  var wizard_self_heal_default = defineSkill({ id: "wizard_self_heal", ...declarative });
  return __toCommonJS(wizard_self_heal_exports);
})();

return __astral_content.default;
})()
