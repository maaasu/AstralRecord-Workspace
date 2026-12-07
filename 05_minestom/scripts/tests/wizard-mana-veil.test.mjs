import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/wizard-mana-veil.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: veil } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("mana veil declares a positive self buff and bounded cues, not direct heals or shields", async () => {
    assert.equal(veil.id, "wizard_mana_veil");
    assert.equal(veil.onCast, undefined);
    const plan = veil.compileManaVeil();
    assert.equal(plan.operation, "replacePositiveCasterBuff");
    assert.equal(plan.modifiers, "incomingPercentHalfUp8OutgoingFinalScalarManaRegenFlat");
    assert.deepEqual(plan.parameters, {
        duration: { key: "durationTicks", fallback: 100 }, incoming: { key: "incomingMultiplier", fallback: 0.8 },
        outgoing: { key: "outgoingMultiplier", fallback: 0.8 }, recovery: { key: "manaRegenBonus", fallback: 40 },
    });
    assert.deepEqual(plan.visual, { interval: 5, points: 30, rodEvery: 3, baseHeight: 0.32, height: 1.5,
        baseRadius: 0.75, bulge: 0.24, anglePerFrame: 0.35, sound: "block.amethyst_block.resonate", volume: 0.65, pitch: 1.5 });

    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_VEIL_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/wizard-mana-veil.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_VEIL_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
