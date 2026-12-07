import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/wizard-arcane-overload.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: overload } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("arcane overload selects the inclusive pre-settlement mana threshold and bounded waves", async () => {
    assert.equal(overload.id, "wizard_arcane_overload");
    assert.equal(overload.onCast, undefined);
    const plan = overload.compileArcaneOverload();
    assert.equal(plan.operation, "immediateNeutralMagicGroundBurst");
    assert.equal(plan.manaPolicy, "atLeastThresholdBeforeSettlement");
    assert.deepEqual(plan.parameters, {
        threshold: { key: "manaThreshold", fallback: 0.6 }, ratio: { key: "damageRatio", fallback: 3.8 },
        multiplier: { key: "empoweredMultiplier", fallback: 1.4 }, radius: { key: "radius", fallback: 3.5 },
        limit: { key: "maxTargets", fallback: 5 }, range: { key: "range", fallback: 16 },
    });
    assert.deepEqual(plan.blast, { particle: "explosion", height: 0.45, sound: "block.amethyst_block.resonate",
        volume: 1.1, normalPitch: 0.8, empoweredPitch: 1.3 });
    assert.deepEqual(plan.waves, { frames: 4, interval: 2, primaryPoints: 24, secondaryPoints: 18,
        secondaryHeight: 0.24, secondaryScale: 0.78, normal: "enchant", empowered: "end_rod", secondary: "enchanted_hit" });

    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_OVERLOAD_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/wizard-arcane-overload.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_OVERLOAD_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
