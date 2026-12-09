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

  // astral-content:src/skills/phantom-archer-curse-weaving.ts
  var phantom_archer_curse_weaving_exports = {};
  __export(phantom_archer_curse_weaving_exports, {
    default: () => phantom_archer_curse_weaving_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/phantom-archer-curse-weaving.ts
  var actions = ["phantom_archer_soul_pierce", "phantom_archer_eclipse_shot"];
  var maxSharedMarks = 3;
  var hooks = {
    compileCurseWeaving: () => ({
      version: 1,
      phase: "beforeMarkedArrowDamage",
      parameter: { key: "markBonusRatio", fallback: 0.25 },
      order: "addToPerMarkBeforeConditionMultiplier",
      actions,
      maxSharedMarks,
      // Row index: action; then slots 0..3 for unbound and 0..3 for bound.
      eligible: actions.map((action) => Array.from({ length: (maxSharedMarks + 1) * 2 }, (_, index) => action === "phantom_archer_soul_pierce" && index > maxSharedMarks + 1))
    })
  };
  var phantom_archer_curse_weaving_default = defineSkill({ id: "phantom_archer_curse_weaving", ...hooks });
  return __toCommonJS(phantom_archer_curse_weaving_exports);
})();

return __astral_content.default;
})()
