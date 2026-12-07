import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { transform } from "esbuild";

const source = await readFile(new URL("./fixtures/sunbird-impact-geometry.ts", import.meta.url), "utf8");
const { code } = await transform(source, { loader: "ts", target: "es2022", format: "esm" });
const { ordinaryHits, meteorHits, outsideArena, tackleHits } =
    await import("data:text/javascript;base64," + Buffer.from(code).toString("base64"));
const p = (x, z = 0, y = 0) => ({ x, z, y });

test("circle attacks include exact edge without looking at direction or height", () => {
    for (const [name, extent] of [["SOLAR_NOVA", 12], ["SOLAR_FLARE", 5], ["SUNSTRIKE", 3]]) {
        assert.equal(ordinaryHits(name, p(0), null, p(extent, 0, Infinity)), true);
        assert.equal(ordinaryHits(name, p(0), null, p(extent + .0001)), false);
    }
});
test("beam includes both forward edges and both lateral edges, regardless of facing length", () => {
    for (const x of [0, 24]) for (const z of [-1.25, 1.25])
        assert.equal(ordinaryHits("SOLAR_BEAM", p(0), p(7), p(x, z)), true);
    for (const target of [p(-.0001), p(24.0001), p(12, -1.2501), p(12, 1.2501)])
        assert.equal(ordinaryHits("SOLAR_BEAM", p(0), p(7), target), false);
    assert.equal(ordinaryHits("SOLAR_BEAM", p(0), p(0, -2), p(1.25, -24)), true);
    for (const facing of [null, p(0), p(.02), p(NaN), p(Number.MAX_VALUE)])
        assert.equal(ordinaryHits("SOLAR_BEAM", p(0), facing, p(5)), false);
    assert.equal(ordinaryHits("SOLAR_BEAM", p(0), p(1), p(NaN)), false);
});
test("meteor outer edge hits, safe-circle edge does not; burn starts strictly outside", () => {
    const home = p(0), safe = p(5);
    for (const target of [p(5), p(2), p(8), p(18.0001), p(Infinity)])
        assert.equal(meteorHits(home, safe, target), false);
    assert.equal(meteorHits(home, null, p(18)), false);
    assert.equal(meteorHits(home, safe, p(8.0001)), true);
    assert.equal(meteorHits(home, safe, p(18)), true);
    assert.equal(outsideArena(home, p(18)), false);
    assert.equal(outsideArena(home, p(18.0001)), true);
    assert.equal(outsideArena(home, p(Infinity)), false);
});
test("tackle extent uses destination distance; translated arenas give the same boundary results", () => {
    for (const [x, z] of [[0, 0], [10000, -70000], [-200, 300]]) {
        const at = (dx, dz = 0) => p(x + dx, z + dz);
        const origin = at(0), destination = at(6), facing = p(4);
        assert.equal(tackleHits(origin, facing, destination, at(6, 1.5)), true);
        assert.equal(tackleHits(origin, facing, destination, at(6, -1.5001)), false);
        assert.equal(tackleHits(origin, facing, destination, at(6.0001)), false);
        assert.equal(ordinaryHits("SOLAR_BEAM", origin, facing, at(24, -1.25)), true);
        assert.equal(meteorHits(origin, at(5), at(18)), true);
        assert.equal(meteorHits(origin, at(5), at(8)), false);
        assert.equal(outsideArena(origin, at(18)), false);
    }
});
