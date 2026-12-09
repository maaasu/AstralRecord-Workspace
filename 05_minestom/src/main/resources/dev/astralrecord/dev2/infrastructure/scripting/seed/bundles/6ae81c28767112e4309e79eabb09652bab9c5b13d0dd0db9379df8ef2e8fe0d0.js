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

  // astral-content:src/skills/swordmaster-mirage-retreat.ts
  var swordmaster_mirage_retreat_exports = {};
  __export(swordmaster_mirage_retreat_exports, {
    default: () => swordmaster_mirage_retreat_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-mirage-retreat.ts
  var definition = {
    version: 1,
    operation: "retreatThenAnchoredEcho",
    parameters: {
      movement: "range",
      radius: "radius",
      limit: "maxTargets",
      damage: "damageRatio",
      count: "hitCount",
      interval: "intervalTicks"
    },
    echo: { height: 0.8, trailSpacing: 0.35, stepsPerTurn: 3, ringPoints: 32 },
    sound: { volume: 0.45, pitch: 1.7 }
  };
  var hooks = { compileMirageRetreat: () => definition };
  var swordmaster_mirage_retreat_default = defineSkill({ id: "swordmaster_mirage_retreat", ...hooks });
  return __toCommonJS(swordmaster_mirage_retreat_exports);
})();

return __astral_content.default;
})()
