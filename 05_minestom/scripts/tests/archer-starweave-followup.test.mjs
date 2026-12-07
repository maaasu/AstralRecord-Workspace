import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const src = fileURLToPath(new URL("../src/skills/archer-starweave-followup.ts", import.meta.url));
const api = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const output = await build({ entryPoints: [src], alias: { "@astralrecord/api": api },
    bundle: true, write: false, platform: "neutral", format: "esm" });
const { default: script, resolve, admit, step } = await import(
    "data:text/javascript;base64," + Buffer.from(output.outputFiles[0].contents).toString("base64"));

const epoch = { master: "master-a", owner: "owner-a" };
const empty = () => ({ cooldownUntil: 0, flight: null });
const hit = { target: "mob-a", effective: true, normalBow: true, authorized: true,
    targetable: true, distanceSquared: 900, ownedMark: true, inherited: true };
const master = { range: 30, flightTicks: 6, followupRatio: 0.8, comboBonusRatio: 0.4 };
const policy = () => resolve(master, 120, 0);
const live = { target: "mob-a", authorized: true, targetable: true, distanceSquared: 900, segmentClear: true, epoch };

test("the same approved rule schedules secondary evidence for an effective normal-bow hit only", () => {
    assert.equal(script.id, "archer_starweave_followup");
    assert.equal(script.onCast, undefined);
    const plan = script.compileStarweaveFollowup();
    assert.equal(plan.target, "originalManagedMob");
    assert.equal(plan.energy, "noAdditionalCost");
    assert.equal(plan.damage, "rangedNeutralWithoutSecondaryTriggers");
    assert.equal(plan.frameIntervalTicks, 2);
});
test("resolved master values reject invalid types, timing, range and costs", () => {
    assert.deepEqual(policy(), { range: 30, flightTicks: 6, ratio: 0.8, bonus: 0.4, cooldown: 120 });
    for (const p of [{ ...master, range: "30" }, { ...master, range: 41 }, { ...master, flightTicks: 5 },
        { ...master, followupRatio: NaN }, { ...master, comboBonusRatio: 1.1 }]) assert.equal(resolve(p, 120, 0), null);
    assert.equal(resolve(master, 120, 2), null);
    assert.equal(resolve(master, 119, 0), null);
});
test("target distance and authorization gate launch; the two bonuses never count twice", () => {
    for (const property of ["effective", "normalBow", "authorized", "targetable"]) {
        const state = empty();
        assert.equal(admit(state, { ...hit, [property]: false }, policy(), 0, epoch, epoch), state);
    }
    const state = empty();
    assert.equal(admit(state, { ...hit, distanceSquared: 900.01 }, policy(), 0, epoch, epoch), state);
    assert.equal(admit(state, hit, policy(), 0, epoch, { ...epoch, owner: "other" }), state);
    const accepted = admit(state, hit, policy(), 10, epoch, epoch);
    assert.ok(Math.abs(accepted.flight.ratio - 1.2) < 1e-12);
    assert.equal(accepted.cooldownUntil, 130);
});
test("only the third frame can hit the same target and cancellation retains the full cooldown", () => {
    const prepared = () => admit(empty(), hit, policy(), 10, epoch, epoch);
    let state = prepared();
    for (let i = 1; i <= 3; i++) {
        const result = step(state, state.flight, live);
        if (i < 3) assert.equal(result.impact, null);
        else { assert.equal(result.impact.target, "mob-a"); assert.ok(result.impact.ratio > 1.19); }
        state = result.state;
    }
    for (const edit of [{ target: "other" }, { authorized: false }, { targetable: false }, { distanceSquared: 901 },
        { segmentClear: false }, { epoch: { ...epoch, master: "other" } }]) {
        const original = prepared();
        const result = step(original, original.flight, { ...live, ...edit });
        assert.equal(result.impact, null);
        assert.equal(result.state.flight, null);
        assert.equal(result.state.cooldownUntil, 130);
        assert.equal(admit(result.state, hit, policy(), 129, epoch, epoch), result.state);
        assert.ok(admit(result.state, hit, policy(), 130, epoch, epoch).flight);
    }
});
