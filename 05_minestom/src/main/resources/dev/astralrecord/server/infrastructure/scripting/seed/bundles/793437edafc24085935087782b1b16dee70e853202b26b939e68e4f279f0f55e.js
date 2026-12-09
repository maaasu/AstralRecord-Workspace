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

  // astral-content:src/skills/adventurer-lightning-bolt.ts
  var adventurer_lightning_bolt_exports = {};
  __export(adventurer_lightning_bolt_exports, {
    default: () => adventurer_lightning_bolt_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-lightning-bolt.ts
  var declaration = {
    version: 1,
    operation: "lightningProjectileAndShockedChain",
    tuning: {
      range: 14,
      damageRatio: 1.74,
      chainRadius: 5,
      chainDamageRatio: 0.48,
      maxChainTargets: 2,
      projectileSpeed: 2.8,
      projectileHitRadius: 0.45
    },
    cues: { primaryVolume: 0.75, primaryPitch: 1.15, chainVolume: 0.55, chainPitch: 1.55, lineSpacing: 0.22 }
  };
  var hooks = { compileLightningBolt: () => declaration };
  var adventurer_lightning_bolt_default = defineSkill({ id: "adventurer_lightning_bolt", ...hooks });
  return __toCommonJS(adventurer_lightning_bolt_exports);
})();

return __astral_content.default;
})()
