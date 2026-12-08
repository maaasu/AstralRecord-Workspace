import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { transform } from "esbuild";

const source = await readFile(new URL("./fixtures/sunbird-cast-queue.ts", import.meta.url), "utf8");
const { code } = await transform(source, { loader: "ts", target: "es2022", format: "esm" });
const { createCastQueue } = await import("data:text/javascript;base64," + Buffer.from(code).toString("base64"));

const point = (x = 0, y = 64, z = 0) => ({ x, y, z });
const arena = point(), a = { instance: "a", entity: 12 }, b = { instance: "b", entity: 12 };
function seed(start) {
    let next = start;
    return () => ((next = (Math.imul(next, 1664525) + 1013904223) >>> 0) / 2 ** 32);
}
const queue = (scope, options) => createCastQueue({
    enabled: true, scope, arena, firstPulse: 0, nextDouble: seed(42), loaded: () => true, ...options
});
const frame = (scope, tick, more) => ({
    scope, tick, boss: arena, facing: point(0, 0, 1), health: 100, maximum: 100,
    targets: [{ instance: scope.instance, position: point(3) }],
    alive: true, canRunAi: true, scripted: false, ...more
});
const kinds = (events) => events.map(({ kind }) => kind);

test("scope gates: foreign frames do not consume the tick, flags default to no dispatch", () => {
    const one = queue(a), off = queue(a, { enabled: false });
    assert.deepEqual(off.pulse(frame(a, 40, { health: 30 })), []);
    assert.deepEqual(one.pulse(frame(b, 40)), []);
    assert.deepEqual(one.pulse(frame({ ...a, entity: 13 }, 40)), []);
    assert.deepEqual(one.pulse(frame(a, 41)), []);
    assert.deepEqual(one.pulse(frame(a, 40))[0].window, {
        id: 1, attack: "SOLAR_NOVA", anchor: arena, facing: point(1, 0), safeCenter: null, impactAt: 100
    });
    assert.deepEqual(one.pulse(frame(a, 40)), []);
    assert.deepEqual(kinds(one.pulse(frame(a, 100))), ["impact", "warning"]);
});

test("interrupt, meteor immunity and deterministic safe center remain scoped to each boss", () => {
    const one = queue(a), two = queue(b);
    one.pulse(frame(a, 40));
    assert.deepEqual(kinds(one.pulse(frame(a, 50, { health: 30 }))), ["cancel", "meteorCharge"]);
    assert.equal(one.immune(), true);
    assert.equal(two.immune(), false);
    assert.deepEqual(kinds(two.pulse(frame(b, 40))), ["warning"]);
    assert.deepEqual(one.pulse(frame(a, 145, { health: 30 })), []);
    const [warning] = one.pulse(frame(a, 150, { health: 30, canRunAi: false, targets: [] }));
    assert.equal(warning.window.impactAt, 230);
    assert.equal(warning.window.attack, null);
    const random = seed(42), angle = random() * 2 * Math.PI, r = Math.sqrt(random()) * 15;
    assert.deepEqual(warning.window.safeCenter, point(Math.cos(angle) * r, 64, Math.sin(angle) * r));
    assert.deepEqual(kinds(one.pulse(frame(a, 230, { health: 30, canRunAi: false, targets: [] }))), ["impact", "releaseMeteor"]);
    assert.equal(one.immune(), false);
    assert.deepEqual(one.pulse(frame(a, 245, { health: 30, targets: [] })), []);
    assert.deepEqual(kinds(two.close()), ["cancel"]);
    assert.deepEqual(kinds(one.pulse(frame(a, 250, { health: 30 }))), ["warning"]);
});

test("teleport orders before ordinary cadence, defers when scripted or unavailable", () => {
    const one = queue(a, { loaded: (p) => p.x === 7 });
    assert.deepEqual(one.pulse(frame(a, 240, { scripted: true })), []);
    assert.deepEqual(one.pulse(frame(a, 255, { scripted: true })), []);
    assert.deepEqual(one.pulse(frame(a, 260)), [{ kind: "teleport", origin: arena, destination: point(7) }]);
    assert.deepEqual(one.pulse(frame(a, 275)), []);
    assert.deepEqual(kinds(one.pulse(frame(a, 280))), ["warning"]);
    const delayed = queue(a, { loaded: () => false });
    assert.deepEqual(kinds(delayed.pulse(frame(a, 240))), ["warning"]);
});

test("death clears casting or charge once, and tackle cancels before starting meteor", () => {
    const one = queue(a);
    assert.deepEqual(kinds(one.pulse(frame(a, 5, { boss: point(20) }))), ["tackleWarning"]);
    assert.deepEqual(kinds(one.pulse(frame(a, 10, { boss: point(20), health: 30 }))), ["tackleCancel", "meteorCharge"]);
    assert.deepEqual(kinds(one.pulse(frame(a, 15, { alive: false }))), ["releaseMeteor"]);
    assert.deepEqual(one.close(), []);
    const two = queue(b);
    two.pulse(frame(b, 5, { boss: point(20) }));
    assert.deepEqual(kinds(two.pulse(frame(b, 15, { boss: point(20) }))), ["tackleImpact"]);
});
