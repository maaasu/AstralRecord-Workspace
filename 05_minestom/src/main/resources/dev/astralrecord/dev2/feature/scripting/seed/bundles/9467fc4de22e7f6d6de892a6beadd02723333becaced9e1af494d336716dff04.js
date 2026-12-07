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

  // astral-content:src/skills/hunter-build-up.ts
  var hunter_build_up_exports = {};
  __export(hunter_build_up_exports, {
    default: () => hunter_build_up_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-build-up.ts
  var declaration = Object.freeze({
    version: 1,
    operation: "timedRangedPowerWithEnergyRecovery",
    duration: Object.freeze({ key: "buffDurationTicks", fallback: 200 }),
    rangedRatio: Object.freeze({ key: "rangedAttackIncreaseRatio", fallback: 0.11 }),
    energyRatio: Object.freeze({ key: "energyRecoveryRatio", fallback: 0.01 }),
    pulseInterval: 20,
    energyBase: "castSnapshotMaximum",
    stacking: "replace",
    shotConsumption: "none"
  });
  var hooks = { compileHunterBuildUp: () => declaration };
  var hunter_build_up_default = defineSkill({ id: "hunter_build_up", ...hooks });
  return __toCommonJS(hunter_build_up_exports);
})();

return __astral_content.default;
})()
