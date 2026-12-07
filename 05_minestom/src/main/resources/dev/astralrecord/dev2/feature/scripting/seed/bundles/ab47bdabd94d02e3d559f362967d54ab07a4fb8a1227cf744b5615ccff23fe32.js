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

  // astral-content:src/skills/wizard-prism-condition.ts
  var wizard_prism_condition_exports = {};
  __export(wizard_prism_condition_exports, {
    default: () => wizard_prism_condition_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-prism-condition.ts
  var policy = Object.freeze({
    version: 1,
    trigger: "conditionApplied",
    targetPolicy: "firstEffectiveByUuid",
    radiusParameter: "radius",
    durationParameter: "durationTicks",
    recoveryParameter: "manaRecoveryRatio",
    centerY: 0.08,
    height: 2,
    ringEvery: 4,
    ringPoints: 22,
    sparkleY: 1,
    openVolume: 0.45,
    openPitch: 1.3,
    recoverVolume: 0.5,
    recoverPitch: 1.55
  });
  var hooks = { compilePrismCondition: () => policy };
  var wizard_prism_condition_default = defineSkill({ id: "wizard_prism_condition", ...hooks });
  return __toCommonJS(wizard_prism_condition_exports);
})();

return __astral_content.default;
})()
