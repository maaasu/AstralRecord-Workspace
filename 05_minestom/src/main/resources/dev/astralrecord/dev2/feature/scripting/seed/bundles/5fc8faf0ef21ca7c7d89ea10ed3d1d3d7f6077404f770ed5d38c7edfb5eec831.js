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

  // astral-content:src/skills/wizard-mana-siphon.ts
  var wizard_mana_siphon_exports = {};
  __export(wizard_mana_siphon_exports, {
    default: () => wizard_mana_siphon_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-mana-siphon.ts
  var declaration = {
    version: 1,
    operation: "singleNeutralMagicProjectile",
    parameters: {
      range: { key: "range", fallback: 14 },
      ratio: { key: "damageRatio", fallback: 1.2 },
      speed: { key: "projectileSpeed", fallback: 1.2 },
      padding: { key: "hitRadius", fallback: 0.35 },
      mana: { key: "manaRecovery", fallback: 20 }
    },
    before: { particle: "snowflake", radius: 0.45 },
    projectile: { trail: "snowflake", contact: "enchanted_hit" },
    afterDamage: {
      result: "reportedDamage",
      resource: "fixedCasterMana",
      sound: "block.enchantment_table.use",
      volume: 0.55,
      pitch: 0.8
    }
  };
  var hooks = { compileManaSiphon: () => declaration };
  var wizard_mana_siphon_default = defineSkill({ id: "wizard_mana_siphon", ...hooks });
  return __toCommonJS(wizard_mana_siphon_exports);
})();

return __astral_content.default;
})()
