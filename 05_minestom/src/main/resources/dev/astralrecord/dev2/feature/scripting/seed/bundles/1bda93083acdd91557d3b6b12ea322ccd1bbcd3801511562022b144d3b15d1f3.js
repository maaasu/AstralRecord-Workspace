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

  // astral-content:src/skills/swordmaster-overdrive.ts
  var swordmaster_overdrive_exports = {};
  __export(swordmaster_overdrive_exports, {
    default: () => swordmaster_overdrive_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/swordmaster-overdrive.ts
  var definition = {
    version: 1,
    operation: "selfFinalDamageBuffWithFollowingCues",
    buff: { duration: "durationTicks", outgoing: "outgoingMultiplier", incoming: "incomingMultiplier" },
    interval: 10,
    ring: { height: 0.35, radius: 0.75, points: 24 },
    slash: { height: 0.5, radius: 1, sweep: 90, rise: 0.9, segments: 24, quarterTurns: 1 },
    sound: { height: 0.7, volume: 0.6, pitch: 1.3 }
  };
  var hooks = { compileOverdrive: () => definition };
  var swordmaster_overdrive_default = defineSkill({ id: "swordmaster_overdrive", ...hooks });
  return __toCommonJS(swordmaster_overdrive_exports);
})();

return __astral_content.default;
})()
