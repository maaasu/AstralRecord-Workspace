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

  // astral-content:src/skills/adventurer-astral-edge.ts
  var adventurer_astral_edge_exports = {};
  __export(adventurer_astral_edge_exports, {
    default: () => adventurer_astral_edge_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/adventurer-astral-edge.ts
  var declaration = {
    version: 1,
    operation: "sweepWithDelayedLiveThrust",
    tuning: { reach: 5.5, maxTargets: 5, sweepDamage: 1.2, thrustDamage: 0.6, energyRecoveryRatio: 0.05 },
    sweep: {
      frames: 6,
      halfAngle: 55,
      innerRadius: 2.4,
      middleRadius: 3.9,
      outerRadius: 5.4,
      referenceReach: 5.5,
      points: 5,
      startVolume: 1,
      startPitch: 1.05
    },
    thrust: { delayTicks: 4, spacing: 0.38, contactVolume: 0.85, contactPitch: 1.2 }
  };
  var hooks = { compileAstralEdge: () => declaration };
  var adventurer_astral_edge_default = defineSkill({ id: "adventurer_astral_edge", ...hooks });
  return __toCommonJS(adventurer_astral_edge_exports);
})();

return __astral_content.default;
})()
