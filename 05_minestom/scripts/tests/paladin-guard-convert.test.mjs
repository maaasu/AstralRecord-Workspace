import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const source = fileURLToPath(new URL("../src/skills/paladin-guard-convert.ts", import.meta.url));
const shared = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const built = await build({
    entryPoints: [source], bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": shared },
});
const skill = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));
const gauge = (current = 0, maximum = 30) => Object.freeze({ current, maximum });
const damage = (raw, healthAfterShield, maximumHealth = 100) => Object.freeze({ raw, healthAfterShield, maximumHealth });
const timing = (tick, lastGainTick = 100, lastDecayTick = 100, decayAmount = 0) =>
    Object.freeze({ tick, lastGainTick, lastDecayTick, decayAmount });

test("declaration is immutable and inert; no catalog, cast hook, or live state", () => {
    assert.equal(skill.default.id, "paladin_guard_convert");
    assert.equal(skill.default.onCast, undefined);
    const first = skill.default.compileGuardConvert();
    assert(Object.isFrozen(first));
    assert.deepEqual(first, {
        schemaVersion: 1, guardPerLevel: 10, gainPerShare: 10, decayDelayTicks: 200, decayIntervalTicks: 20, decayShare: 0.1,
    });
});

test("host-resolved highest bound level caps without filling; final unbind clears gauge/decay", () => {
    assert.deepEqual(skill.planGuardMaximum(10, 36), { maximum: 100, current: 36, clearDecayAmount: false });
    assert.deepEqual(skill.planGuardMaximum(2, 36), { maximum: 20, current: 20, clearDecayAmount: false });
    assert.deepEqual(skill.planGuardMaximum(0, 20), { maximum: 0, current: 0, clearDecayAmount: true });
    assert.equal(skill.planGuardGain(gauge(0, 0), damage(10, 0), 42), null);
    assert.deepEqual(skill.planGuardMaximum(2, 0), { maximum: 20, current: 0, clearDecayAmount: false });
});

test("shield blocks earn mitigation; health damage earns actual HP share; over-raw never gives negative mitigation", () => {
    for (const [raw, health, maxHp, gain] of [
        [50, 0, 100, 10], [25, 10, 100, 7], [50, 50, 100, 5], [50, 100, 100, 10],
        [100, 25, 125, 9.5], [2, 8, 2, 40],
    ]) {
        // Independent Minestom/Paper math for normal finite inputs, excluding Paper's different redirect boundary.
        const expected = Math.max(0, (raw - health) / raw) * 10 + health / maxHp * 10;
        assert.equal(expected, gain);
        assert.deepEqual(skill.planGuardGain(gauge(0, 100), damage(raw, health, maxHp), 60), {
            current: gain, delta: gain, lastGainTick: 60, lastDecayTick: 60, decayAmount: 0,
        });
    }
});

test("partial fill clamps, and a legitimate hit while full still restarts both clocks", () => {
    assert.deepEqual(skill.planGuardGain(gauge(26), damage(15, 0), 80), {
        current: 30, delta: 4, lastGainTick: 80, lastDecayTick: 80, decayAmount: 0,
    });
    const full = skill.planGuardGain(gauge(30), damage(15, 0), 89);
    assert.deepEqual(full, { current: 30, delta: 0, lastGainTick: 89, lastDecayTick: 89, decayAmount: 0 });
    assert.equal(skill.planGuardDecay(full.current, { ...full, tick: 288 }), null);
    assert.equal(skill.planGuardDecay(full.current, { ...full, tick: 289 })?.current, 27);
});

test("starts at tick 200, then every 20 ticks using the initial 10% even after consumption or a cap change", () => {
    assert.equal(skill.planGuardDecay(50, timing(299)), null);
    const first = skill.planGuardDecay(50, timing(300));
    assert.deepEqual(first, { current: 45, delta: -5, lastDecayTick: 300, decayAmount: 5 });
    assert.equal(skill.planGuardDecay(25, timing(319, 100, 300, 5)), null);
    assert.deepEqual(skill.planGuardDecay(25, timing(320, 100, 300, 5)), {
        current: 20, delta: -5, lastDecayTick: 320, decayAmount: 5,
    });
    assert.deepEqual(skill.planGuardDecay(3, timing(340, 100, 320, 5)), {
        current: 0, delta: -3, lastDecayTick: 340, decayAmount: 5,
    });
});

test("late polling decays only once; retry in the same tick is a no-op", () => {
    const late = skill.planGuardDecay(50, timing(1000));
    assert.deepEqual(late, { current: 45, delta: -5, lastDecayTick: 1000, decayAmount: 5 });
    assert.equal(skill.planGuardDecay(late.current, timing(1000, 100, late.lastDecayTick, late.decayAmount)), null);
    assert.equal(skill.planGuardDecay(0, timing(1020, 100, late.lastDecayTick, late.decayAmount)), null);
});

test("gain resets an in-progress decay; next period uses the replenished value", () => {
    const before = skill.planGuardDecay(50, timing(300));
    const hit = skill.planGuardGain(gauge(before.current, 60), damage(20, 20), 310);
    assert.deepEqual(hit, { current: 47, delta: 2, lastGainTick: 310, lastDecayTick: 310, decayAmount: 0 });
    assert.equal(skill.planGuardDecay(hit.current, { ...hit, tick: 509 }), null);
    assert.deepEqual(skill.planGuardDecay(hit.current, { ...hit, tick: 510 }), {
        current: 42.3, delta: 42.3 - 47, lastDecayTick: 510, decayAmount: 4.7,
    });
});

test("synthetic invalid inputs fail closed and do not carry state between owners", () => {
    for (const input of [damage(0, 5), damage(50, 5, 0), damage(50, -1), damage(50, NaN), damage(Infinity, 1)]) {
        assert.equal(skill.planGuardGain(gauge(), input, 70), null);
    }
    assert.equal(skill.planGuardMaximum(-1, 10), null);
    assert.equal(skill.planGuardGain(gauge(), damage(10, 0), Infinity), null);
    assert.equal(skill.planGuardDecay(10, timing(100, 200)), null);
    assert.equal(skill.planGuardDecay(10, timing(300, 100, 100, NaN)), null);
    assert.notEqual(skill.planGuardGain(gauge(20), damage(10, 0), 42)?.current,
        skill.planGuardGain(gauge(0), damage(10, 0), 42)?.current);
});
