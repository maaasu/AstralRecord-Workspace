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

  // astral-content:src/skills/swordsman-exept-stamp.ts
  var swordsman_exept_stamp_exports = {};
  __export(swordsman_exept_stamp_exports, {
    default: () => swordsman_exept_stamp_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-exept-stamp.ts
  var definition = {
    version: 1,
    operation: "launchSneakDiveThenImpact",
    movement: {
      horizontal: "launchHorizontalVelocity",
      vertical: "launchVerticalVelocity",
      dive: "diveVelocity",
      timeout: "maxFlightTicks"
    },
    flight: { trigger: "airborneSneakPressed", impact: "groundAfterDive", timeoutWins: true },
    impact: {
      radius: "radius",
      damage: "damageRatio",
      slow: "movementSpeedReduction",
      slowTicks: "movementSpeedDebuffDurationTicks"
    },
    trail: { groundRise: 2, groundDrop: 4, floorGap: 0.05, cloudPoints: 20, critPoints: 12, critScale: 0.65 },
    diveSound: { volume: 1, pitch: 0.55 },
    impactSound: { volume: 0.9, pitch: 0.67 }
  };
  var hooks = { compileExeptStamp: () => definition };
  var swordsman_exept_stamp_default = defineSkill({ id: "swordsman_exept_stamp", ...hooks });
  return __toCommonJS(swordsman_exept_stamp_exports);
})();

return __astral_content.default;
})()
