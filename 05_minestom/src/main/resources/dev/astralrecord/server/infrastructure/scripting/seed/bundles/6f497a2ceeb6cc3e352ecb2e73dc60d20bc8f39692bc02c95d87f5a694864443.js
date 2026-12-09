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

  // astral-content:src/skills/swordsman-challenging-roar.ts
  var swordsman_challenging_roar_exports = {};
  __export(swordsman_challenging_roar_exports, {
    default: () => swordsman_challenging_roar_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordsman-challenging-roar.ts
  var definition = {
    version: 1,
    operation: "repeatedAreaTaunt",
    parameters: {
      radius: { key: "radius", fallback: 8 },
      height: { key: "height", fallback: 8 },
      limit: { key: "maxTargets", fallback: 24 },
      duration: { key: "durationTicks", fallback: 80 },
      visualInterval: { key: "visualIntervalTicks", fallback: 5 },
      tauntInterval: { key: "tauntIntervalTicks", fallback: 20 },
      hold: { key: "tauntHoldTicks", fallback: 21 }
    },
    visuals: { centerOffset: 1, viewerDistance: 32 },
    sound: { volume: 1.35, pitch: 0.85 }
  };
  var hooks = { compileChallengingRoar: () => definition };
  var swordsman_challenging_roar_default = defineSkill({ id: "swordsman_challenging_roar", ...hooks });
  return __toCommonJS(swordsman_challenging_roar_exports);
})();

return __astral_content.default;
})()
