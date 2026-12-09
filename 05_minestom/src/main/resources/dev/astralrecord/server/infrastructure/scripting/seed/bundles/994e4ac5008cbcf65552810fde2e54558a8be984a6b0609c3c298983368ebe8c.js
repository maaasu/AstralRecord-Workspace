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

  // astral-content:src/skills/wizard-spectral-orrery.ts
  var wizard_spectral_orrery_exports = {};
  __export(wizard_spectral_orrery_exports, {
    default: () => wizard_spectral_orrery_default
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/wizard-spectral-orrery.ts
  var elements = ["FIRE", "ICE", "LIGHTNING"];
  var fullMask = (1 << elements.length) - 1;
  function compileTransitions() {
    const transitions = [];
    for (let previous = 0; previous < fullMask; previous++) {
      for (let incoming = 0; incoming <= fullMask; incoming++) {
        const added = incoming & ~previous;
        const combined = previous | incoming;
        const ready = added !== 0 && combined === fullMask;
        const retained = ready ? 0 : combined;
        transitions.push(retained | added << 3 | (ready ? 1 << 6 : 0));
      }
    }
    return transitions;
  }
  var hooks = {
    compileSpectralOrrery: () => ({
      version: 1,
      phase: "effectiveDirectMagicMobHit",
      elements,
      transitions: compileTransitions(),
      chain: { expiry: "afterWindow", start: "firstNewElement", delayedReleaseTicks: 1 },
      parameters: {
        window: { key: "chainWindowTicks", fallback: 200 },
        range: { key: "range", fallback: 24 },
        radius: { key: "radius", fallback: 2.5 },
        maxTargets: { key: "maxTargets", fallback: 3 },
        ratio: { key: "damageRatio", fallback: 0.4 }
      },
      settlement: { cost: "resolvedPassive", cooldown: "onSuccessfulSettlement", recursion: "suppress" },
      standardEffects: {
        charge: {
          y: -0.12,
          startRadius: 0.42,
          stepRadius: 0.15,
          points: 14,
          particles: ["FLAME", "SNOWFLAKE", "ELECTRIC_SPARK"]
        },
        release: {
          lowPoints: 26,
          highPoints: 18,
          highY: 0.45,
          highRadiusMultiplier: 0.7,
          particles: ["END_ROD", "ELECTRIC_SPARK"],
          sound: "block.amethyst_block.resonate",
          volume: 0.65,
          pitch: 1.5
        },
        hitParticle: "ENCHANTED_HIT"
      }
    })
  };
  var wizard_spectral_orrery_default = defineSkill({ id: "wizard_spectral_orrery", ...hooks });
  return __toCommonJS(wizard_spectral_orrery_exports);
})();

return __astral_content.default;
})()
