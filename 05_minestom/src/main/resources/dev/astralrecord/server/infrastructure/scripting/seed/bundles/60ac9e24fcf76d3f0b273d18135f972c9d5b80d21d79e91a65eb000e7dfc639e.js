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

  // astral-content:src/skills/paladin-guard-convert.ts
  var paladin_guard_convert_exports = {};
  __export(paladin_guard_convert_exports, {
    default: () => paladin_guard_convert_default,
    planGuardDecay: () => planGuardDecay,
    planGuardGain: () => planGuardGain,
    planGuardMaximum: () => planGuardMaximum
  });

  // astral-content:src/shared/api.ts
  function defineSkill(content) {
    return Object.freeze(content);
  }

  // astral-content:src/skills/paladin-guard-convert.ts
  var rules = Object.freeze({
    schemaVersion: 1,
    guardPerLevel: 10,
    gainPerShare: 10,
    decayDelayTicks: 200,
    decayIntervalTicks: 20,
    decayShare: 0.1
  });
  var nonnegative = (value) => Number.isFinite(value) && value >= 0;
  var integer = (value) => Number.isSafeInteger(value) && value >= 0;
  function planGuardMaximum(level, current) {
    if (!integer(level) || !nonnegative(current)) return null;
    const maximum = level * rules.guardPerLevel;
    return { maximum, current: Math.min(current, maximum), clearDecayAmount: level === 0 };
  }
  function planGuardGain(gauge, damage, tick) {
    const { raw, healthAfterShield, maximumHealth } = damage;
    if (!nonnegative(gauge.current) || !nonnegative(gauge.maximum) || gauge.maximum === 0 || gauge.current > gauge.maximum || !nonnegative(raw) || raw === 0 || !nonnegative(maximumHealth) || maximumHealth === 0 || !nonnegative(healthAfterShield) || !integer(tick))
      return null;
    const mitigation = Math.max(0, 1 - healthAfterShield / raw);
    const healthShare = healthAfterShield / maximumHealth;
    const gain = (mitigation + healthShare) * rules.gainPerShare;
    if (!Number.isFinite(gain) || gain <= 0) return null;
    const current = Math.min(gauge.maximum, gauge.current + gain);
    return { current, delta: current - gauge.current, lastGainTick: tick, lastDecayTick: tick, decayAmount: 0 };
  }
  function planGuardDecay(current, timing) {
    const { tick, lastGainTick, lastDecayTick, decayAmount } = timing;
    if (!nonnegative(current) || current === 0 || !nonnegative(decayAmount) || !integer(tick) || !integer(lastGainTick) || !integer(lastDecayTick) || tick - lastGainTick < rules.decayDelayTicks || tick - lastDecayTick < rules.decayIntervalTicks)
      return null;
    const perInterval = decayAmount === 0 ? current * rules.decayShare : decayAmount;
    const next = Math.max(0, current - perInterval);
    return { current: next, delta: next - current, lastDecayTick: tick, decayAmount: perInterval };
  }
  var hooks = { compileGuardConvert: () => rules };
  var paladin_guard_convert_default = defineSkill({ id: "paladin_guard_convert", ...hooks });
  return __toCommonJS(paladin_guard_convert_exports);
})();

return __astral_content.default;
})()
