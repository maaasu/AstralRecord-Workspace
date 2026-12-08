import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const built = await build({
    entryPoints: [fileURLToPath(new URL("../src/skills/mage-fireball.ts", import.meta.url))],
    bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
});
const { default: fireball } = await import("data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64"));

test("fireball declares separate wall and target splash anchors without guest effects", async () => {
    assert.equal(fireball.id, "mage_fireball");
    assert.equal(fireball.onCast, undefined);
    const plan = fireball.compileFireball();
    assert.equal(plan.operation, "fireProjectileWithContactSplash");
    assert.deepEqual(plan.parameters, {
        range: { key: "range", fallback: 16 }, radius: { key: "radius", fallback: 2.25 },
        ratio: { key: "damageRatio", fallback: 1.32 }, maxTargets: { key: "maxTargets", fallback: 4 },
        speed: { key: "projectileSpeed", fallback: 1.45 }, padding: { key: "projectileHitRadius", fallback: 0.45 },
    });
    assert.deepEqual(plan.projectile, { trail: "flame", contact: "flame" });
    assert.deepEqual(plan.launch, { sound: "entity.blaze.shoot", volume: 1, pitch: 1.05 });
    assert.deepEqual(plan.impact, {
        targetCenter: "contact", blockCenter: "lastVisiblePoint", rangeExhausted: "none",
        order: "explosionThenRingThenNearestFireDamageThenSound", points: 18,
        sound: "entity.generic.explode", volume: 0.5, pitch: 1.55,
    });

    // Optional actual guest artifact for the Java compiler/host comparison, never touches production catalog.
    if (process.env.ASTRAL_FIREBALL_TEST_GUEST) {
        const guest = await build({
            stdin: { contents: "import definition from './src/skills/mage-fireball.ts';\nexport default definition;",
                resolveDir: fileURLToPath(new URL("..", import.meta.url)) },
            bundle: true, write: false, platform: "neutral", format: "iife", globalName: "fixture",
            alias: { "@astralrecord/api": fileURLToPath(new URL("../src/shared/api.ts", import.meta.url)) },
        });
        await writeFile(process.env.ASTRAL_FIREBALL_TEST_GUEST, guest.outputFiles[0].text + "\nfixture.default;");
    }
});
