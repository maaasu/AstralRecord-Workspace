import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const local = name => fileURLToPath(new URL(name, import.meta.url));
async function skill(name) {
    const { outputFiles } = await build({
        entryPoints: [local("../src/skills/phantom-archer-" + name + ".ts")],
        bundle: true, write: false, format: "esm", platform: "neutral",
        alias: { "@astralrecord/api": local("../src/shared/api.ts") },
    });
    return (await import("data:text/javascript;base64," +
        Buffer.from(outputFiles[0].contents).toString("base64"))).default;
}

test("シャドウステッチは印を付与し、ソウルピアースは有効命中時に所有者の印を消費する", async () => {
    const [stitch, pierce] = await Promise.all([skill("shadow-stitch"), skill("soul-pierce")]);
    const first = stitch.compilePhantomMarkArrow(), second = pierce.compilePhantomMarkArrow();
    assert.equal(stitch.id, "phantom_archer_shadow_stitch");
    assert.equal(pierce.id, "phantom_archer_soul_pierce");
    assert.equal(first.projectile.maxHits, 1);
    assert.equal(first.onEffectiveHit.mark, "addOneForOwner");
    assert.equal(first.onEffectiveHit.condition, "WEAKNESS");
    assert.equal(second.projectile.maxHits, "maxHits");
    assert.equal(second.onEffectiveHit.mark, "consumeOwnerMarks");
    assert.equal(second.damage.reaction, "markedAndWeakenedOrBlinded");
    assert.equal(second.damage.cursePassive, "currentBoundCurseWeaving");
    assert.equal(second.onEffectiveHit.condition, null);
    assert.deepEqual(first.phantom, second.phantom);
    assert.equal(second.phantom.trigger, "consumeEligibleReadyOnce");
    assert.equal(second.phantom.modifiesMarks, false);
    assert.equal(second.phantom.projectileLimit, 1);
});
