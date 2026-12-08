import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

test("パラドックスボルトは状態を着弾時に判定し、火と氷の比率を等分する", async () => {
    const file = name => fileURLToPath(new URL(name, import.meta.url));
    const { outputFiles } = await build({
        entryPoints: [file("../src/skills/sharpshooter-thermal-break.ts")],
        bundle: true, write: false, format: "esm", platform: "neutral",
        alias: { "@astralrecord/api": file("../src/shared/api.ts") },
    });
    const { default: skill } = await import("data:text/javascript;base64," +
        Buffer.from(outputFiles[0].contents).toString("base64"));
    assert.equal(skill.id, "sharpshooter_thermal_break");
    const p = skill.compileSplitElementImpact();
    assert.equal(p.operation, "rangedSplitElementImpact");
    assert.deepEqual(p.damage, {
        attack: "RANGED", base: "damageRatio", conditionBonus: "statusBonusRatio",
        matchAny: ["BURNING", "FROZEN"], split: { FIRE: .5, ICE: .5 },
    });
    assert.deepEqual(p.inherited, {
        anchor: "effectiveMobImpact", target: "sameLivingTarget", multiplier: "inheritanceMastery",
        grant: "commonGrantOnceOnAcceptedCast",
    });
    assert.deepEqual(p.presentation, { style: "thermalParadox", impact: "entityOrBlock" });
    assert.ok(Object.isFrozen(p.damage.split));
});
