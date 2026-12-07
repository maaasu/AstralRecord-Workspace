import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const input = { entryPoints: [fileURLToPath(new URL("../src/skills/melee-dual-crest.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", alias: { "@astralrecord/api":
        fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) } };
const built = await build({ ...input, format: "esm" });
const { default: skill, resolve, accumulate, settle, resetMarks } =
    await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

const base = { damageRatio: 0.35, hitThreshold: 3, hitIntervalTicks: 10, crestDurationTicks: 120, targetRange: 7 };
const plan = resolve(base, "ENERGY", 2, 80);
const empty = { marks: 0, expiry: 0, nextHit: 0, cooldown: 0, pending: null };
const hit = target => ({ target, eligible: true, generation: "version-a", currentGeneration: "version-a" });
const ready = () => accumulate(accumulate(accumulate(empty, hit("first-mob"), 10, plan),
    hit("second-mob"), 20, plan), hit("third-mob"), 30, plan);
const eligible = { owner: true, bound: true, sameEligibleTarget: true, energy: 10, reduction: 0 };

test("declare one bound passive host action; REST resolves Lv1–5 and no MP fallback", () => {
    assert.equal(skill.id, "melee_dual_crest");
    assert.equal(skill.onCast, undefined);
    assert.equal(skill.compileDualCrest().target, "thresholdHitOriginalMob");
    assert.equal(skill.compileDualCrest().settlement, "resolvedEnergyAndCooldown");
    assert.equal(skill.compileDualCrest().secondary, "noSkillbookHitNotification");
    assert.deepEqual(plan, { threshold: 3, interval: 10, duration: 120, range: 7, ratio: 0.35, energy: 2, cooldown: 80 });
    assert.equal(resolve({ ...base, damageRatio: 0.55 }, "ENERGY", 2, 80).ratio, 0.55);
    assert.equal(resolve(base, "MANA", 2, 80), null);
    for (const [key, value] of [["damageRatio", Infinity], ["hitThreshold", 1], ["hitIntervalTicks", 0.1],
        ["targetRange", "7"], ["crestDurationTicks", -3], ["damageRatio", undefined]]) {
        assert.equal(resolve({ ...base, [key]: value }, "ENERGY", 2, 80), null);
    }
});
test("global marks accept different mobs, never same-window AoE and never an old generation's new hit", () => {
    const first = accumulate(empty, hit("first-mob"), 10, plan);
    assert.equal(first.marks, 1);
    assert.equal(accumulate(first, hit("simultaneous"), 10, plan), first);
    assert.equal(accumulate(first, hit("too-soon"), 19, plan), first);
    assert.equal(accumulate(first, { ...hit("new"), currentGeneration: "version-b" }, 20, plan), first);
    assert.equal(ready().pending.target, "third-mob");
    assert.equal(ready().pending.due, 31);
});
test("exclusive expiry and cost/CT are evaluated after primary settlement; unaffordable or invalid target keeps two marks", () => {
    const first = accumulate(empty, hit("first-mob"), 10, plan);
    assert.equal(accumulate(first, hit("before"), 129, plan).marks, 2);
    assert.equal(accumulate(first, hit("boundary"), 130, plan).marks, 1);
    const state = ready();
    assert.equal(settle(state, state.pending, 30, eligible).state, state);
    for (const invalid of [{ ...eligible, energy: 1 }, { ...eligible, sameEligibleTarget: false }]) {
        const failed = settle(state, state.pending, 31, invalid);
        assert.deepEqual(failed, { state: { ...state, pending: null }, followup: null });
    }
    const paid = settle(state, state.pending, 31, { ...eligible, reduction: 50 });
    assert.deepEqual(paid.followup, { due: 31, target: "third-mob", generation: "version-a", ratio: 0.35, energy: 1 });
    assert.equal(paid.state.cooldown, 111);
    assert.equal(accumulate(paid.state, hit("ct"), 110, plan), paid.state);
    assert.equal(accumulate(paid.state, hit("ct-final"), 111, plan).marks, 1);
    assert.equal(settle(paid.state, state.pending, 31, eligible).followup, null);
});
test("revocation or owner change invalidates pending identity; death/world/reset keeps owner CT", () => {
    const state = ready();
    const expiry = settle(state, state.pending, state.expiry, eligible);
    assert.equal(expiry.state.marks, 0);
    assert.equal(expiry.followup, null);
    for (const invalid of [{ ...eligible, owner: false }, { ...eligible, bound: false }]) {
        assert.equal(settle(state, state.pending, 31, invalid).state.marks, 0);
        assert.equal(settle(state, state.pending, 31, invalid).followup, null);
    }
    assert.equal(settle(resetMarks(state), state.pending, 31, eligible).followup, null);
    const readyAfterRelease = settle(state, state.pending, 31, eligible).state;
    assert.deepEqual(resetMarks(readyAfterRelease), { ...empty, cooldown: 111 });
});

if (process.env.ASTRAL_DUAL_CREST_GUEST) {
    const guest = await build({ ...input, format: "iife", globalName: "candidate" });
    await writeFile(process.env.ASTRAL_DUAL_CREST_GUEST, guest.outputFiles[0].text + "\ncandidate;");
}
