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

  // astral-content:src/skills/swordmaster-gale-reaper.ts
  var swordmaster_gale_reaper_exports = {};
  __export(swordmaster_gale_reaper_exports, {
    default: () => swordmaster_gale_reaper_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-gale-reaper.ts
  var definition = {
    version: 1,
    operation: "safeDashWithNeutralLineAndDirectKillReceipt",
    strike: { range: "range", padding: "hitRadius", limit: "maxTargets", damage: "damageRatio" },
    track: { height: 0.9, spacing: 0.23 },
    slash: { radius: 2.2, halfAngle: 65, segments: 12, bands: 2, bandHeight: 0.14 },
    finish: { policy: "directKill", cooldownTicks: 1, ringRadius: 1.1, ringPoints: 24 },
    sound: {
      arrivalVolume: 0.85,
      arrivalPitch: 1.3,
      slashVolume: 0.8,
      slashPitch: 0.9,
      killVolume: 0.9,
      killPitch: 1.8
    }
  };
  var hooks = { compileGaleReaper: () => definition };
  var swordmaster_gale_reaper_default = defineSkill({ id: "swordmaster_gale_reaper", ...hooks });
  return __toCommonJS(swordmaster_gale_reaper_exports);
})();

return __astral_content.default;
})()
