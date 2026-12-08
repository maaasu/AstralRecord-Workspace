import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/wizard-arcane-lance.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: lance } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("arcane lance declares one immediate line and a bounded staged helix", async () => {
    assert.equal(lance.id, "wizard_arcane_lance");
    assert.equal(lance.onCast, undefined);
    const plan = lance.compileArcaneLance();
    assert.equal(plan.operation, "neutralMagicLineBeforeVisuals");
    assert.deepEqual(plan.parameters, {
        range: { key: "range", fallback: 20 }, ratio: { key: "damageRatio", fallback: 3.2 },
        padding: { key: "hitRadius", fallback: 0.3 }, maxTargets: { key: "maxTargets", fallback: 3 },
    });
    assert.deepEqual(plan.muzzle, { particle: "enchant", maximumAdvance: 0.5, radius: 0.48 });
    assert.deepEqual(plan.cadence, { interval: 2, travelFrames: 6, terminalFrames: 3 });
    assert.deepEqual(plan.helix, { strandOrder: "enchantElectricSparkEndRod", segments: 8,
        minimumDepth: 1, visibleLength: 5, taperLength: 0.85, amplitude: 0.46, period: 3 });
    assert.deepEqual(plan.tip, { particle: "end_rod", maximumRetreat: 0.12, radius: 0.24, growth: 0.18 });

    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_LANCE_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/wizard-arcane-lance.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_LANCE_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
