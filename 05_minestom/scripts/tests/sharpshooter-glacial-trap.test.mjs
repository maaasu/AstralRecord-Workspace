import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

test("氷の罠は地面と有効着弾を区別し、12tick後まで座標を固定する", async () => {
    const entry = fileURLToPath(new URL("../src/skills/sharpshooter-glacial-trap.ts", import.meta.url));
    const api = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
    const bundle = await build({
        entryPoints: [entry], bundle: true, write: false, format: "esm", platform: "neutral",
        alias: { "@astralrecord/api": api },
    });
    const { default: skill } = await import("data:text/javascript;base64," +
        Buffer.from(bundle.outputFiles[0].contents).toString("base64"));
    assert.equal(skill.id, "sharpshooter_glacial_trap");
    const plan = skill.compileGroundTrap();
    assert.equal(plan.operation, "delayedGroundTrap");
    assert.deepEqual(plan.direct, { anchor: "groundUnderAim", range: "range" });
    assert.deepEqual(plan.inherited, {
        anchor: "effectiveMobImpact", multiplier: "inheritanceMastery", grant: "commonGrantOnceOnAcceptedCast",
    });
    assert.deepEqual(plan.field, {
        attack: "RANGED", element: "ICE", selection: "visibleSphere", radius: "radius",
        maxTargets: "maxTargets", damage: "damageRatio", armTicks: 12,
        condition: { type: "FROZEN", chance: "conditionChance", durationTicks: "conditionTicks", gate: "nonEvadedHpOrShieldDamage" },
    });
    assert.deepEqual(plan.lifecycle, { anchor: "fixedInCapturedInstance", cancel: "ownerLeavesOrDies" });
    assert.ok(Object.isFrozen(plan.field.condition));
});
