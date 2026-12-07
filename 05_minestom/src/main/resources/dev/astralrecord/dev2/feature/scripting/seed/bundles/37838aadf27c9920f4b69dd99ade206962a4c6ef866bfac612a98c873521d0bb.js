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

  // astral-content:src/skills/swordmaster-vortex-edge.ts
  var swordmaster_vortex_edge_exports = {};
  __export(swordmaster_vortex_edge_exports, {
    default: () => swordmaster_vortex_edge_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-vortex-edge.ts
  var definition = {
    version: 1,
    operation: "damageThenPullSurvivors",
    parameters: { radius: "radius", limit: "maxTargets", damage: "damageRatio", pull: "pullStrength", stop: "stopDistance" },
    pull: { cap: 1.5, convergence: 0.5, lift: 0.08, trailSpacing: 0.3 },
    vortex: { centerHeight: 0.8, arms: 3, intervals: 12, turns: 1.5, taper: 0.85, lift: 0.45, ringPoints: 24 },
    sound: { volume: 1, pitch: 0.65 }
  };
  var hooks = { compileVortexEdge: () => definition };
  var swordmaster_vortex_edge_default = defineSkill({ id: "swordmaster_vortex_edge", ...hooks });
  return __toCommonJS(swordmaster_vortex_edge_exports);
})();

return __astral_content.default;
})()
