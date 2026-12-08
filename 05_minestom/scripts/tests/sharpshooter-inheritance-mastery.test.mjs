import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const source = fileURLToPath(new URL("../src/skills/sharpshooter-inheritance-mastery.ts", import.meta.url));
const shared = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const built = await build({
    entryPoints: [source], bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": shared },
});
const { default: skill } = await import(
    "data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64")
);

test("継承の心得は REST の倍率キー、資源の既定値、元スキルごとの着弾条件を公開する", () => {
    assert.equal(skill.id, "sharpshooter_inheritance_mastery");
    const plan = skill.compileInheritanceMastery();
    assert.ok(Object.isFrozen(plan));
    assert.deepEqual(plan, {
        version: 2,
        normalBowDamageMultiplierParameter: "normalAttackDamageMultiplier",
        inheritedSkillDamageMultiplierParameter: "inheritedSkillDamageMultiplier",
        inheritanceRulesParameter: "inheritanceBuffs",
        consumeSourceSkillResourcesByDefault: true,
        inheritanceOrder: "masterOrder",
        impactGates: {
            hunter_crash_arrow: "liveTarget",
            sharpshooter_piercing_line: "effectiveLiveTarget",
            sharpshooter_thermal_break: "effectiveLiveTarget",
            sharpshooter_ricochet_arrow: "effectiveLiveTarget",
            sharpshooter_glacial_trap: "effectiveLiveTarget",
        },
    });
    assert.ok(Object.isFrozen(plan.impactGates));
    assert.deepEqual(Object.keys(skill).sort(), ["compileInheritanceMastery", "id"]);
    assert.deepEqual(JSON.parse(JSON.stringify(plan)), plan);
});
