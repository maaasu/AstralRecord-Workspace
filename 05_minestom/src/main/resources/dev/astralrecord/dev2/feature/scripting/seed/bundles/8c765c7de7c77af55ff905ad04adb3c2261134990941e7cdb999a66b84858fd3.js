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

  // astral-content:src/skills/swordmaster-frost-bloom.ts
  var swordmaster_frost_bloom_exports = {};
  __export(swordmaster_frost_bloom_exports, {
    default: () => swordmaster_frost_bloom_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-frost-bloom.ts
  var definition = {
    version: 1,
    operation: "instantFrostAndShockBurst",
    strike: { radius: "radius", limit: "maxTargets", damage: "damageRatio", bonus: "shockBonusRatio" },
    condition: { apply: "CHILLED", trigger: "SHOCKED", chance: "conditionChance", duration: "conditionTicks" },
    bloom: { height: 0.6, points: 36, volume: 0.9, pitch: 0.7 },
    bonus: { radius: 0.8, points: 16 }
  };
  var hooks = { compileFrostBloom: () => definition };
  var swordmaster_frost_bloom_default = defineSkill({ id: "swordmaster_frost_bloom", ...hooks });
  return __toCommonJS(swordmaster_frost_bloom_exports);
})();

return __astral_content.default;
})()
