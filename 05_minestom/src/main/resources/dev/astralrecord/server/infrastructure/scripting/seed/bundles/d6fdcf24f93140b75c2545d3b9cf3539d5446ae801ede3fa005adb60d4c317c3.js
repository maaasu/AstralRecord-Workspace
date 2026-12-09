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

  // astral-content:src/skills/mage-arcane-flow.ts
  var mage_arcane_flow_exports = {};
  __export(mage_arcane_flow_exports, {
    default: () => mage_arcane_flow_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/mage-arcane-flow.ts
  var declaration = Object.freeze({
    schemaVersion: 1,
    phase: "beforeMagicCastTiming",
    history: "lastAcceptedImplementation",
    condition: "differentImplementation",
    percentKey: "castTimeReductionPercent",
    missingOrNonNumeric: "legacyDefault",
    nonFinite: "noReduction",
    range: "legacyClamp"
  });
  var hooks = {
    compileArcaneFlow: () => declaration
  };
  var mage_arcane_flow_default = defineSkill({ id: "mage_arcane_flow", ...hooks });
  return __toCommonJS(mage_arcane_flow_exports);
})();

return __astral_content.default;
})()
