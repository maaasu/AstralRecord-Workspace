import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const source = fileURLToPath(new URL("../src/skills/mage-heal-aura.ts", import.meta.url));
const shared = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const built = await build({
    entryPoints: [source], bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": shared },
});
const skill = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));
const feet = { x: 10, y: 70, z: -20 };
const id = n => "00000000-0000-0000-0000-" + String(n).padStart(12, "0");
const unit = (n, dx, dy, dz, more) => ({
    id: id(n), instance: "a", position: { x: feet.x + dx, y: feet.y + dy, z: feet.z + dz },
    online: true, dead: false, ...more,
});
const plan = (candidates, parameters = {}) => skill.planHealAura({ instance: "a", feet, parameters, candidates });

test("declaration stays opt-in and visible effects follow the existing cast order", () => {
    assert.equal(skill.default.id, "mage_heal_aura");
    const definition = skill.default.compileHealAura();
    assert.equal(definition.targeting, "inclusiveCylinder");
    assert.equal(definition.order, "uuidLexicographic");
    assert.equal(definition.baseAmount, "maxFlatOrCurrentHpPercent");
    assert.equal(skill.default.onCast, undefined);
    assert.deepEqual(plan([]), {
        accepted: true,
        before: [{ visual: "ringAtCasterFeet", particle: "end_rod", points: 32, radius: 4 },
            { visual: "pointAboveCaster", particle: "heart", height: 1 }],
        targets: [],
        healing: { minimum: 5, percent: 1 },
        afterApplied: { visual: "pointAboveTarget", particle: "heart", height: 1 },
    });
});

test("inclusive cylinder, online/live membership, UUID order and de-duplication", () => {
    const edge = unit(18, 3, 3, 4); // exactly radius 5 and +height 3
    const candidates = [
        edge, unit(14, 0, -3, -5), unit(3, 0, 0, 0), edge,
        unit(5, 3, 3.0001, 4), unit(1, 0, 0, 5.0001),
        unit(2, 0, -3.001, 0), unit(4, 0, 0, 0, { instance: "elsewhere" }),
        unit(6, 0, 0, 0, { online: false }), unit(7, 0, 0, 0, { dead: true }),
    ];
    // Independent baseline mirrors MagicSkillEffects inclusive Math.abs and Vec-withY(0).
    const old = candidates.filter((x, i) => candidates.findIndex(y => y.id === x.id) === i
        && x.instance === "a" && x.online && !x.dead
        && (x.position.x - feet.x) ** 2 + (x.position.z - feet.z) ** 2 <= 25
        && Math.abs(x.position.y - feet.y) <= 3)
        .map(x => x.id).sort();
    const result = plan(candidates, { radius: 5, height: 3 });
    assert.deepEqual(old, [id(3), id(14), id(18)]);
    assert.deepEqual(result.targets, old);
    assert.equal(result.before[0].radius, 5);
});

test("resolved master values win; neither bad input nor MAX_HEALTH changes the Java fallback", () => {
    const invalid = plan([], { radius: "9", height: Infinity, healAmount: -2, healPercent: 0 });
    assert.equal(invalid.before[0].radius, 4);
    assert.deepEqual(invalid.healing, { minimum: 5, percent: 1 });
    const up = plan([], { healAmount: 7, healPercent: 25 });
    for (const [hp, expected] of [[4, 7], [28, 7], [40, 10], [80, 20]])
        assert.equal(skill.healAuraBaseAmount(up.healing, hp), expected);
    // Unlike wizard_self_heal, legacy healAura does not have a 100% cap.
    assert.equal(skill.healAuraBaseAmount(plan([], { healPercent: 120 }).healing, 10), 12);
});

test("application seam reads current HP and emits a heart only after authoritative positive healing", () => {
    const aura = plan([unit(1, 0, 0, 0), unit(2, 1, 0, 0), unit(3, 1, 0, 0), unit(4, 1, 0, 0), unit(5, 1, 0, 0)],
        { healAmount: 5, healPercent: 20 });
    const live = new Map([
        [id(1), { hp: 40, max: 100, stats: 0 }],
        [id(2), { hp: 50, max: 100, stats: 100 }],
        [id(3), { hp: 100, max: 100, stats: 0 }],
        [id(4), { hp: 10, max: 100, stats: 0, blocked: true }],
        [id(5), { hp: 10, max: 100, stats: null }],
    ]);
    const transcript = aura.before.map(fx => fx.visual);
    const casterSupport = 50;
    const receipts = [];
    // Simulated shared host, not the TypeScript skill runtime: fresh validity/stats
    // and the applied healing receipt authoritatively control mutation and feedback.
    for (const target of aura.targets) {
        const state = live.get(target);
        if (state.stats == null || state.blocked) continue;
        const base = skill.healAuraBaseAmount(aura.healing, state.hp);
        const applied = Math.min(state.max, state.hp + base * (1 + casterSupport / 100) * (1 + state.stats / 100)) - state.hp;
        if (!(applied > 0)) continue;
        state.hp += applied;
        receipts.push([target, base, applied]);
        transcript.push(aura.afterApplied.visual + ":" + target);
        if (target === id(1)) live.get(id(2)).hp = 20; // earlier sync effect changed the later candidate's HP
    }
    assert.deepEqual(receipts, [[id(1), 8, 12], [id(2), 5, 15]]);
    assert.deepEqual(transcript, ["ringAtCasterFeet", "pointAboveCaster", "pointAboveTarget:" + id(1), "pointAboveTarget:" + id(2)]);
    assert.deepEqual([...live.values()].map(state => state.hp), [52, 35, 100, 10, 10]);
});
