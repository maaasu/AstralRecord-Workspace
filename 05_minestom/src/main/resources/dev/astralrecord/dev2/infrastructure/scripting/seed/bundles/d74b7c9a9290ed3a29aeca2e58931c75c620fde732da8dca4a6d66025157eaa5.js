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

  // astral-content:src/skills/adventurer-mana-burst.ts
  var adventurer_mana_burst_exports = {};
  __export(adventurer_mana_burst_exports, {
    default: () => adventurer_mana_burst_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-mana-burst.ts
  var declaration = {
    version: 1,
    operation: "wallClippedWaveThenVisibleCone",
    damage: "magicNeutral",
    parameters: {
      range: { key: "range", fallback: 7 },
      angle: { key: "angle", fallback: 60 },
      ratio: { key: "damageRatio", fallback: 1.32 },
      limit: { key: "maxTargets", fallback: 6 }
    },
    visual: {
      forwardOffset: 0.35,
      verticalOffset: -0.25,
      minExtent: 0.5,
      firstRing: 1.8,
      secondRing: 3.6,
      points: 12,
      wave: "enchant",
      hit: "enchanted_hit",
      sound: "block.amethyst_block.chime",
      volume: 0.9,
      pitch: 1.35
    }
  };
  var hooks = { compileManaBurst: () => declaration };
  var adventurer_mana_burst_default = defineSkill({ id: "adventurer_mana_burst", ...hooks });
  return __toCommonJS(adventurer_mana_burst_exports);
})();

return __astral_content.default;
})()
