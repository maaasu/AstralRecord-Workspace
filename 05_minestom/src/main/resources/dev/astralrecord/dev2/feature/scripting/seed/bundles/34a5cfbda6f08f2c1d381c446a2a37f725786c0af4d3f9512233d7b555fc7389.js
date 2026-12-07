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

  // astral-content:src/skills/archer-air-shift.ts
  var archer_air_shift_exports = {};
  __export(archer_air_shift_exports, {
    default: () => archer_air_shift_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/archer-air-shift.ts
  var policy = Object.freeze({
    version: 1,
    direction: "inputOrBackwards",
    reuse: "untilLanding",
    horizontalParameter: "horizontalStrength",
    verticalParameter: "verticalStrength",
    soundParameter: "triggerSound",
    volumeParameter: "triggerSoundVolume",
    pitchParameter: "triggerSoundPitch",
    firstSound: "entity.wind_charge.wind_burst",
    firstVolume: 0.85,
    firstPitch: 1.15,
    deniedSound: "block.note_block.bass",
    deniedVolume: 0.5,
    deniedPitch: 0.7,
    lineSpacing: 0.28
  });
  var hooks = { compileAirShift: () => policy };
  var archer_air_shift_default = defineSkill({ id: "archer_air_shift", ...hooks });
  return __toCommonJS(archer_air_shift_exports);
})();

return __astral_content.default;
})()
