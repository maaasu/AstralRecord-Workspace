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

  // astral-content:src/skills/mage-frost-blizzard.ts
  var mage_frost_blizzard_exports = {};
  __export(mage_frost_blizzard_exports, {
    default: () => mage_frost_blizzard_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/mage-frost-blizzard.ts
  var definition = {
    version: 1,
    operation: "advancingIceVortex",
    parameters: {
      damage: "damageRatio",
      radius: "radius",
      height: "height",
      speed: "movementSpeed",
      orbit: "orbitVelocity",
      inward: "inwardVelocity",
      vertical: "verticalVelocity",
      limit: "maxTargets",
      damageInterval: "damageIntervalTicks",
      duration: "durationTicks"
    },
    pattern: {
      startDistance: 2,
      clearance: 0.55,
      minSpawnDistance: 0.3,
      displays: 7,
      spiralEvery: 2,
      motionEvery: 4,
      floorOffset: -0.85,
      ringPoints: 16
    },
    sound: { volume: 0.8, pitch: 0.65 }
  };
  var hooks = { compileFrostBlizzard: () => definition };
  var mage_frost_blizzard_default = defineSkill({ id: "mage_frost_blizzard", ...hooks });
  return __toCommonJS(mage_frost_blizzard_exports);
})();

return __astral_content.default;
})()
