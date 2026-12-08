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

  // astral-content:src/skills/hunter-heal-arrow.ts
  var hunter_heal_arrow_exports = {};
  __export(hunter_heal_arrow_exports, {
    default: () => hunter_heal_arrow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/hunter-heal-arrow.ts
  var definition = {
    version: 1,
    operation: "piercingHealingArrow",
    healing: { mode: "flat", parameter: "healAmount", receivedBuffTicks: 0 },
    flight: { gravity: 0.14, ticks: 80, range: 48 },
    area: { ringInterval: 5, ringPoints: 20 },
    launch: { volume: 1, pitch: 0.78 },
    landing: { volume: 0.8, pitch: 1.35 }
  };
  var hooks = { compileHealArrow: () => definition };
  var hunter_heal_arrow_default = defineSkill({ id: "hunter_heal_arrow", ...hooks });
  return __toCommonJS(hunter_heal_arrow_exports);
})();

return __astral_content.default;
})()
