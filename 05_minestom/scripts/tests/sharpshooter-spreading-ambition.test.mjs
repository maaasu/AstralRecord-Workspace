import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

test("直撃の重複防止は飛翔体単位、継承の散開には爆発を引き継がない", async () => {
    const local = file => fileURLToPath(new URL(file, import.meta.url));
    const { outputFiles } = await build({
        entryPoints: [local("../src/skills/sharpshooter-spreading-ambition.ts")], bundle: true,
        write: false, format: "esm", platform: "neutral",
        alias: { "@astralrecord/api": local("../src/shared/api.ts") },
    });
    const { default: skill } = await import("data:text/javascript;base64," +
        Buffer.from(outputFiles[0].contents).toString("base64"));
    assert.equal(skill.id, "sharpshooter_spreading_ambition");
    const plan = skill.compileSpreadExplosion();
    assert.equal(plan.operation, "rangedSpreadExplosion");
    assert.equal(plan.impact.trigger, "firstEntityOrBlockPerProjectile");
    assert.equal(plan.impact.recordDirectTarget, "excludeFromItsOwnSplash");
    assert.equal(plan.impact.separateProjectilesCanHitSameTarget, true);
    assert.equal(plan.impact.anyConditionMultiplier, 2);
    assert.equal(plan.impact.onMiss, "none");
    assert.deepEqual(plan.inherited, {
        grant: "commonGrantOnceOnAcceptedCast", normalProjectileCount: 5, normalSpreadAngle: 20,
        durationCost: "firstImpactIncludingBlockOrEvade", onMiss: "keepDuration",
        additionalResourceCost: false, inheritsExplosion: false,
    });
    assert.ok(Object.isFrozen(plan.impact));
});
