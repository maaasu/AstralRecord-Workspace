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

  // astral-content:src/skills/administrator-shield-recharge.ts
  var administrator_shield_recharge_exports = {};
  __export(administrator_shield_recharge_exports, {
    default: () => administrator_shield_recharge_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/administrator-shield-recharge.ts
  var policy = Object.freeze({
    version: 1,
    behavior: "increaseMaxShieldAndConfigureIncrementalRecharge",
    maximumBonusParameter: "maxShield",
    delaySecondsParameter: "rechargeDelaySeconds",
    percentPerSecondParameter: "rechargePercentPerSecond"
  });
  var hooks = { compileShieldRecharge: () => policy };
  var administrator_shield_recharge_default = defineSkill({ id: "administrator_shield_recharge", ...hooks });
  return __toCommonJS(administrator_shield_recharge_exports);
})();

return __astral_content.default;
})()
