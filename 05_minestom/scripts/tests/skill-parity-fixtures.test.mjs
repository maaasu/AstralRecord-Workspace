import assert from "node:assert/strict";
import { transform } from "esbuild";
import { readFile } from "node:fs/promises";
import test from "node:test";

async function fixture(name) {
    const source = await readFile(new URL("./fixtures/" + name + ".ts", import.meta.url), "utf8");
    const compiled = await transform(source, { loader: "ts", target: "es2022", format: "esm" });
    return import("data:text/javascript;base64," + Buffer.from(compiled.code).toString("base64"));
}

function applyForTest(plan, applySharedHealing) {
    // No game state or entity objects enter the fixture. Shared healing returns its
    // applied result; the ordering test does not implement healing math itself.
    const transcript = [...plan.initial];
    const applied = applySharedHealing(plan.heal, transcript.slice());
    transcript.push(plan.heal);
    if (applied > 0) transcript.push(...plan.afterAppliedHeal);
    return { accepted: plan.accepted, transcript, applied };
}

const initial = [
    { effect: "ring", particle: "end_rod", radius: 0.8, points: 28 },
    { effect: "point", particle: "heart", y: 1 }
];
const effect = { target: "self", baseAmount: 4 };

test("wizard_self_heal: Java ordering, resolved master input, and shared healing receipt", async () => {
    const spell = await fixture("wizard-self-heal");
    assert.equal(spell.id, "wizard_self_heal");
    const planned = spell.plan({ maxHealth: 20, resolvedHealPercent: 20 });
    // Exact baseline: SkillEffectsTest.healingUsesResolvedPercentAndOnlySupportEligiblePlayers
    // HP 10 -> 17.2 with support 50 and healing increase 20.
    const agreed = applyForTest(planned, (request, effectsBeforeHeal) => {
        assert.deepEqual(request, effect);
        assert.deepEqual(effectsBeforeHeal, initial);
        return 7.2;
    });
    assert.deepEqual(agreed, { accepted: true, transcript: [
        ...initial, effect,
        { effect: "line", particle: "end_rod", toY: 1.8, step: 0.35 },
        { effect: "sound", sound: "block.beacon.activate", volume: 0.40, pitch: 1.45 }
    ], applied: 7.2 });
});

test("wizard_self_heal: accepted at full HP / blocked and no conditional effect without applied health", async () => {
    const { plan } = await fixture("wizard-self-heal");
    for (const reason of ["full health", "healing blocked", "no longer present", "dead", "zero actual float change"]) {
        const outcome = applyForTest(plan({ maxHealth: 20, resolvedHealPercent: 20 }), () => 0);
        assert.deepEqual(outcome, { accepted: true, transcript: [...initial, effect], applied: 0 }, reason);
    }
});

test("wizard_self_heal: master fallback only for missing or invalid values, with an upper bound", async () => {
    const { plan } = await fixture("wizard-self-heal");
    for (const resolvedHealPercent of [null, undefined, 0, -1, Infinity, NaN, "20"]) {
        assert.equal(plan({ maxHealth: 40, resolvedHealPercent }).heal.baseAmount, 10);
    }
    assert.equal(plan({ maxHealth: 40, resolvedHealPercent: 0.5 }).heal.baseAmount, 0.2);
    assert.equal(plan({ maxHealth: 40, resolvedHealPercent: 200 }).heal.baseAmount, 40);
    assert.throws(() => plan({ maxHealth: Infinity, resolvedHealPercent: 20 }), /Invalid maximum health/);
});

test("paladin_defense_conversion: defense hook, active bind, nonnegative clamp, no finite upper cap", async () => {
    const passive = await fixture("paladin-defense-conversion");
    assert.equal(passive.id, "paladin_defense_conversion");
    const values = { phase: "incomingDefenseBeforeModifiers", eligible: true };
    assert.deepEqual(passive.plan({ ...values, attack: 60 }), { generalDefenseAddition: 12 });
    assert.equal(passive.plan({ ...values, eligible: false, attack: 60 }).generalDefenseAddition, 0);
    assert.equal(passive.plan({ ...values, attack: -60 }).generalDefenseAddition, 0);
    assert.equal(passive.plan({ ...values, attack: 0 }).generalDefenseAddition, 0);
    assert.equal(passive.plan({ ...values, attack: Number.MAX_VALUE }).generalDefenseAddition, Number.MAX_VALUE * 0.2);
    assert.throws(() => passive.plan({ ...values, attack: NaN }), /Invalid attack/);
    assert.throws(() => passive.plan({ ...values, phase: "afterModifiers", attack: 60 }), /Invalid defense phase/);

    // Apply at the existing JVM ordering boundary: base.general + addition is then modified.
    const base = { general: 32, melee: 45, ranged: 13, magic: 4, evasion: 3 };
    const beforeGenericModifiers = { ...base, general: base.general
        + passive.plan({ ...values, attack: 60 }).generalDefenseAddition };
    assert.deepEqual(beforeGenericModifiers, { ...base, general: 44 });
});
