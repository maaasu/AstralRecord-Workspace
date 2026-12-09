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

  // astral-content:src/skills/swordmaster-crimson-drive.ts
  var swordmaster_crimson_drive_exports = {};
  __export(swordmaster_crimson_drive_exports, {
    default: () => swordmaster_crimson_drive_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-crimson-drive.ts
  var declaration = {
    version: 1,
    operation: "safeDashWithFireLineAndKillReceipt",
    tuning: {
      range: 6,
      hitRadius: 1.4,
      maxTargets: 6,
      damageRatio: 4,
      conditionChance: 50,
      conditionTicks: 80
    },
    cues: {
      groundLift: 0.9,
      lineSpacing: 0.25,
      slashRadius: 2.2,
      slashHalfAngle: 45,
      slashSteps: 24,
      slashHeight: -0.9,
      killRingRadius: 1.1,
      killRingPoints: 20,
      killVolume: 0.9,
      killPitch: 1.8,
      killCooldownTicks: 1
    }
  };
  var hooks = { compileCrimsonDrive: () => declaration };
  var swordmaster_crimson_drive_default = defineSkill({ id: "swordmaster_crimson_drive", ...hooks });
  return __toCommonJS(swordmaster_crimson_drive_exports);
})();

return __astral_content.default;
})()
