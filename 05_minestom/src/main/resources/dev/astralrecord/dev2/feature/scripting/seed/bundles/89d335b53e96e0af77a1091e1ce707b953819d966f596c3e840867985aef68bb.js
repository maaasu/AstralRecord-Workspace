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

  // astral-content:src/skills/wizard-prismatic-dart.ts
  var wizard_prismatic_dart_exports = {};
  __export(wizard_prismatic_dart_exports, {
    default: () => wizard_prismatic_dart_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-prismatic-dart.ts
  var declaration = {
    version: 1,
    operation: "singleNeutralMagicProjectile",
    parameters: {
      range: { key: "range", fallback: 16 },
      ratio: { key: "damageRatio", fallback: 1.4 },
      speed: { key: "projectileSpeed", fallback: 1.6 },
      padding: { key: "hitRadius", fallback: 0.3 }
    },
    before: [
      { particle: "enchant", forward: 0, radius: 0.4 },
      { particle: "end_rod", forward: 0.25, radius: 0.23 }
    ],
    projectile: { trail: "enchant", contact: "enchanted_hit" },
    afterDamage: {
      particle: "enchant",
      radius: 0.45,
      sound: "block.amethyst_block.break",
      volume: 0.6,
      pitch: 1.55
    }
  };
  var hooks = { compilePrismaticDart: () => declaration };
  var wizard_prismatic_dart_default = defineSkill({
    id: "wizard_prismatic_dart",
    ...hooks
  });
  return __toCommonJS(wizard_prismatic_dart_exports);
})();

return __astral_content.default;
})()
