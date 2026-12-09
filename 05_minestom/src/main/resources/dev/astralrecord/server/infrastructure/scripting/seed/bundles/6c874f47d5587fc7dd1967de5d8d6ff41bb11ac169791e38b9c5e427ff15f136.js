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

  // astral-content:src/skills/wizard-burn-meteor-strike.ts
  var wizard_burn_meteor_strike_exports = {};
  __export(wizard_burn_meteor_strike_exports, {
    default: () => wizard_burn_meteor_strike_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-burn-meteor-strike.ts
  var plan = Object.freeze({
    version: 1,
    on: "BURNING",
    effect: "compactMeteorAtApplication",
    range: 30,
    ratio: 1.5,
    radius: 2.5,
    delayTicks: 20,
    scale: 0.75
  });
  var hooks = { compileConditionStrike: () => plan };
  var wizard_burn_meteor_strike_default = defineSkill({ id: "wizard_burn_meteor_strike", ...hooks });
  return __toCommonJS(wizard_burn_meteor_strike_exports);
})();

return __astral_content.default;
})()
