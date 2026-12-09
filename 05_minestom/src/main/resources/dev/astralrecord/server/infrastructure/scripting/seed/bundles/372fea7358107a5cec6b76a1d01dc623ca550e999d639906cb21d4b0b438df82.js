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

  // astral-content:src/skills/swordmaster-trinity-edge.ts
  var swordmaster_trinity_edge_exports = {};
  __export(swordmaster_trinity_edge_exports, {
    default: () => swordmaster_trinity_edge_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-trinity-edge.ts
  var declaration = {
    version: 1,
    operation: "instantCompoundMeleeCone",
    // 旧実装の欠損値互換。通常はレベル・シジル適用済みのマスターが優先される。
    tuning: { range: 5.5, angle: 80, maxTargets: 6, damageRatio: 1.6, conditionBonusRatio: 0.2 },
    damage: { first: "FIRE", second: "ICE", third: "LIGHTNING" },
    conditions: { first: "BURNING", second: "CHILLED", third: "SHOCKED" },
    slashes: {
      lower: { y: -0.35, scale: 1, particle: "FLAME", rising: true },
      middle: { y: 0, scale: 0.85, particle: "SNOWFLAKE", rising: false },
      upper: { y: 0.35, scale: 0.7, particle: "ELECTRIC_SPARK", rising: true }
    },
    ring: { radius: 1.2, points: 20 },
    sound: { volume: 0.8, pitch: 1.5 }
  };
  var hooks = { compileTrinityEdge: () => declaration };
  var swordmaster_trinity_edge_default = defineSkill({ id: "swordmaster_trinity_edge", ...hooks });
  return __toCommonJS(swordmaster_trinity_edge_exports);
})();

return __astral_content.default;
})()
