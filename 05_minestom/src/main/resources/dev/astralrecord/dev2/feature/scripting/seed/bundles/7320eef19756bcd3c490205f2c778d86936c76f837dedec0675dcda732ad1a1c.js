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

  // astral-content:src/skills/paladin-divine-chaser.ts
  var paladin_divine_chaser_exports = {};
  __export(paladin_divine_chaser_exports, {
    default: () => paladin_divine_chaser_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-divine-chaser.ts
  var recipe = {
    version: 1,
    operation: "holyHitHomingChaser",
    trigger: { delayTicks: 1, resource: "BOUND_MANA", attackPower: "PALADIN_DEFENSE_STRENGTH" },
    parameters: {
      ratio: "damageRatio",
      sphereRadius: "sphereRadius",
      points: "spherePoints",
      speed: "projectileSpeed",
      padding: "projectileHitRadius"
    },
    flight: { aboveEye: 2, minimumRange: 0.1, trailSpacing: 0.3 }
  };
  var hooks = { compileDivineChaser: () => recipe };
  var paladin_divine_chaser_default = defineSkill({ id: "paladin_divine_chaser", ...hooks });
  return __toCommonJS(paladin_divine_chaser_exports);
})();

return __astral_content.default;
})()
