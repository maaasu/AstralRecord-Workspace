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

  // astral-content:src/skills/wizard-mana-veil.ts
  var wizard_mana_veil_exports = {};
  __export(wizard_mana_veil_exports, {
    default: () => wizard_mana_veil_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-mana-veil.ts
  var declaration = {
    version: 1,
    operation: "replacePositiveCasterBuff",
    parameters: {
      duration: { key: "durationTicks", fallback: 100 },
      incoming: { key: "incomingMultiplier", fallback: 0.8 },
      outgoing: { key: "outgoingMultiplier", fallback: 0.8 },
      recovery: { key: "manaRegenBonus", fallback: 40 }
    },
    modifiers: "incomingPercentHalfUp8OutgoingFinalScalarManaRegenFlat",
    visual: {
      interval: 5,
      points: 30,
      rodEvery: 3,
      baseHeight: 0.32,
      height: 1.5,
      baseRadius: 0.75,
      bulge: 0.24,
      anglePerFrame: 0.35,
      sound: "block.amethyst_block.resonate",
      volume: 0.65,
      pitch: 1.5
    }
  };
  var hooks = { compileManaVeil: () => declaration };
  var wizard_mana_veil_default = defineSkill({ id: "wizard_mana_veil", ...hooks });
  return __toCommonJS(wizard_mana_veil_exports);
})();

return __astral_content.default;
})()
