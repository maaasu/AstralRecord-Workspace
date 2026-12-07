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

  // astral-content:src/skills/mage-heal-aura.ts
  var mage_heal_aura_exports = {};
  __export(mage_heal_aura_exports, {
    default: () => mage_heal_aura_default,
    healAuraBaseAmount: () => healAuraBaseAmount,
    planHealAura: () => planHealAura
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/mage-heal-aura.ts
  var schema = {
    schemaVersion: 1,
    phase: "healAuraBeforeSettlement",
    targeting: "inclusiveCylinder",
    order: "uuidLexicographic",
    baseAmount: "maxFlatOrCurrentHpPercent",
    parameters: {
      radius: { key: "radius", fallback: 4 },
      height: { key: "height", fallback: 3 },
      minimum: { key: "healAmount", fallback: 5 },
      percent: { key: "healPercent", fallback: 1 }
    },
    before: [
      { visual: "ringAtCasterFeet", particle: "end_rod", points: 32, radius: "resolvedRadius" },
      { visual: "pointAboveCaster", particle: "heart", height: 1 }
    ],
    afterApplied: { visual: "pointAboveTarget", particle: "heart", height: 1 }
  };
  var uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
  function positive(values, rule) {
    const value = values[rule.key];
    return typeof value === "number" && Number.isFinite(value) && value > 0 ? value : rule.fallback;
  }
  function planHealAura(input) {
    const radius = positive(input.parameters, schema.parameters.radius);
    const height = positive(input.parameters, schema.parameters.height);
    const healing = {
      minimum: positive(input.parameters, schema.parameters.minimum),
      percent: positive(input.parameters, schema.parameters.percent)
    };
    const targets = /* @__PURE__ */ new Set();
    for (const target of input.candidates) {
      if (!target.online || target.dead || target.instance !== input.instance || !uuid.test(target.id)) continue;
      const dx = target.position.x - input.feet.x;
      const dy = target.position.y - input.feet.y;
      const dz = target.position.z - input.feet.z;
      if (dx * dx + dz * dz <= radius * radius && Math.abs(dy) <= height) targets.add(target.id);
    }
    return {
      accepted: true,
      // Initial effects occur even when there is no eligible or healed target.
      before: [
        { ...schema.before[0], radius },
        schema.before[1]
      ],
      targets: Array.from(targets).sort(),
      healing,
      afterApplied: schema.afterApplied
    };
  }
  function healAuraBaseAmount(plan, currentHp) {
    return Math.max(plan.minimum, currentHp * plan.percent / 100);
  }
  var declarative = {
    // The eventual host loads the declaration off tick; it need not call a script per target.
    compileHealAura: () => schema
  };
  var mage_heal_aura_default = defineSkill({ id: "mage_heal_aura", ...declarative });
  return __toCommonJS(mage_heal_aura_exports);
})();

return __astral_content.default;
})()
