import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/wizard-prismatic-dart.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: dart } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("prismatic dart declares one neutral magic projectile without guest effects", async () => {
    assert.equal(dart.id, "wizard_prismatic_dart");
    assert.equal(dart.onCast, undefined);
    const plan = dart.compilePrismaticDart();
    assert.equal(plan.operation, "singleNeutralMagicProjectile");
    assert.deepEqual(plan.parameters, {
        range: { key: "range", fallback: 16 }, ratio: { key: "damageRatio", fallback: 1.4 },
        speed: { key: "projectileSpeed", fallback: 1.6 }, padding: { key: "hitRadius", fallback: 0.3 },
    });
    assert.deepEqual(plan.before, [
        { particle: "enchant", forward: 0, radius: 0.4 },
        { particle: "end_rod", forward: 0.25, radius: 0.23 },
    ]);
    assert.deepEqual(plan.projectile, { trail: "enchant", contact: "enchanted_hit" });
    assert.deepEqual(plan.afterDamage,
        { particle: "enchant", radius: 0.45, sound: "block.amethyst_block.break", volume: 0.6, pitch: 1.55 });

    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_DART_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/wizard-prismatic-dart.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_DART_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
