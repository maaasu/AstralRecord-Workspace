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

  // astral-content:src/skills/adventurer-quick-shot.ts
  var adventurer_quick_shot_exports = {};
  __export(adventurer_quick_shot_exports, {
    default: () => adventurer_quick_shot_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-quick-shot.ts
  var definition = {
    version: 1,
    operation: "fixedSingleRangedShot",
    shot: { range: 12, speed: 2.2, padding: 0.45, damage: 2.25 },
    sound: { volume: 0.8, pitch: 1.25 }
  };
  var hooks = { compileQuickShot: () => definition };
  var adventurer_quick_shot_default = defineSkill({ id: "adventurer_quick_shot", ...hooks });
  return __toCommonJS(adventurer_quick_shot_exports);
})();

return __astral_content.default;
})()
