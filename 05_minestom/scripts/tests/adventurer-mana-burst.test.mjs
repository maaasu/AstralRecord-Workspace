import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/adventurer-mana-burst.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: burst } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("mana burst declares clipped waves before neutral cone damage", async () => {
    assert.equal(burst.id, "adventurer_mana_burst");
    assert.equal(burst.onCast, undefined);
    const plan = burst.compileManaBurst();
    assert.equal(plan.operation, "wallClippedWaveThenVisibleCone");
    assert.equal(plan.damage, "magicNeutral");
    assert.deepEqual(plan.parameters, {
        range: { key: "range", fallback: 7 }, angle: { key: "angle", fallback: 60 },
        ratio: { key: "damageRatio", fallback: 1.32 }, limit: { key: "maxTargets", fallback: 6 },
    });
    assert.deepEqual(plan.visual, { forwardOffset: 0.35, verticalOffset: -0.25, minExtent: 0.5,
        firstRing: 1.8, secondRing: 3.6, points: 12, wave: "enchant", hit: "enchanted_hit",
        sound: "block.amethyst_block.chime", volume: 0.9, pitch: 1.35 });
    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_BURST_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/adventurer-mana-burst.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_BURST_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
