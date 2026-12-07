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

  // astral-content:src/skills/swordsman-shield-activate.ts
  var swordsman_shield_activate_exports = {};
  __export(swordsman_shield_activate_exports, {
    default: () => swordsman_shield_activate_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-shield-activate.ts
  var declaration = Object.freeze({
    schemaVersion: 1,
    id: "swordsman_shield_activate",
    phase: "normalShieldMaximum",
    targetStat: "MAX_SHIELD",
    operation: "eligibleNonnegativeOrZero"
  });
  var hooks = {
    // Resolving MAX_SHIELD and eligibility stays in the host. No master value is copied here.
    compileShieldActivation: () => declaration
  };
  var swordsman_shield_activate_default = defineSkill({ id: "swordsman_shield_activate", ...hooks });
  return __toCommonJS(swordsman_shield_activate_exports);
})();

return __astral_content.default;
})()
