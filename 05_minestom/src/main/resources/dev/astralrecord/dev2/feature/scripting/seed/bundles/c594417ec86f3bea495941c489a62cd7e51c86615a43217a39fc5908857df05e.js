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

  // astral-content:src/skills/hunter-arrow-rain.ts
  var hunter_arrow_rain_exports = {};
  __export(hunter_arrow_rain_exports, {
    default: () => hunter_arrow_rain_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-arrow-rain.ts
  var definition = {
    version: 1,
    operation: "openingAndInheritedRain",
    parameters: {
      openingSpeed: { key: "openingSpeed", fallback: 1.6 },
      range: { key: "range", fallback: 18 },
      openingPadding: { key: "openingHitRadius", fallback: 0.45 },
      radius: { key: "radius", fallback: 3 },
      arrows: { key: "arrowCount", fallback: 45 },
      padding: { key: "rainHitRadius", fallback: 0.75 },
      ratios: { key: "damageRatios", opening: 0.84, rain: 0.36 }
    },
    opening: { gravity: 0.05, ticks: 24, volume: 1, pitch: 0.8 },
    rain: {
      gravity: 0.14,
      arrowsPerTick: 3,
      maximumArrows: 96,
      sourceHeight: 5,
      sourceRadius: 1.25,
      minJitter: -0.45,
      maxJitter: 0.46,
      minFlight: 10,
      maxFlightExclusive: 15,
      groundAbove: 6,
      groundBelow: 32,
      ringHeight: 0.08,
      ringMinimum: 16,
      ringDensity: 8
    },
    shieldMultiplier: 0.1
  };
  var hooks = { compileArrowRain: () => definition };
  var hunter_arrow_rain_default = defineSkill({ id: "hunter_arrow_rain", ...hooks });
  return __toCommonJS(hunter_arrow_rain_exports);
})();

return __astral_content.default;
})()
