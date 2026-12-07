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

  // astral-content:src/skills/paladin-defense-conversion.ts
  var paladin_defense_conversion_exports = {};
  __export(paladin_defense_conversion_exports, {
    default: () => paladin_defense_conversion_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-defense-conversion.ts
  var declarative = {
    compileDefense: () => ({
      schemaVersion: 1,
      phase: "incomingDefenseBeforeModifiers",
      sourceStat: "ATTACK",
      targetStat: "DEFENSE",
      operation: "add_nonnegative_scaled",
      multiplier: 0.2
      // The legacy mechanic, not a duplicate of an API-master value.
    })
  };
  var paladin_defense_conversion_default = defineSkill({ id: "paladin_defense_conversion", ...declarative });
  return __toCommonJS(paladin_defense_conversion_exports);
})();

return __astral_content.default;
})()
