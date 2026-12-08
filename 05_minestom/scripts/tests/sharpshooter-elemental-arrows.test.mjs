import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const shared = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const arrows = await Promise.all(["fire", "ice"].map(async name => {
    const source = fileURLToPath(new URL(`../src/skills/sharpshooter-${name}-arrow.ts`, import.meta.url));
    const built = await build({
        entryPoints: [source], bundle: true, write: false, platform: "neutral", format: "esm",
        alias: { "@astralrecord/api": shared },
    });
    const js = Buffer.from(built.outputFiles[0].contents).toString("base64");
    const { default: skill } = await import("data:text/javascript;base64," + js);
    return skill;
}));

test("火矢・氷矢の属性・状態異常・演出を分け、直撃の計算値はマスタを参照する", () => {
    const variants = [
        ["sharpshooter_fire_arrow", "FIRE", "BURNING", "fireArrow"],
        ["sharpshooter_ice_arrow", "ICE", "FROZEN", "iceArrow"],
    ];
    arrows.forEach((skill, index) => {
        assert.deepEqual(Object.keys(skill).sort(), ["compileElementalArrow", "id"]);
        const policy = skill.compileElementalArrow();
        assert.deepEqual([skill.id, policy.element, policy.condition, policy.presentation], variants[index]);
        assert.equal(policy.version, 1);
        assert.equal(policy.operation, "rangedElementalArrow");
        assert.deepEqual(policy.projectile, {
            attack: "RANGED", trajectory: "straight", collision: "firstEntityOrBlock",
            range: "range", speed: "projectileSpeed", padding: "projectileHitRadius", damage: "damageRatio",
        });
        assert.deepEqual(policy.direct, {
            chance: "conditionChance", durationTicks: "conditionDurationTicks", gate: "nonEvadedHpOrShieldDamage",
        });
        assert.deepEqual(JSON.parse(JSON.stringify(policy)), policy);
        for (const value of [policy, policy.projectile, policy.direct, policy.inherited]) {
            assert.ok(Object.isFrozen(value));
        }
    });
});

test("属性継承は初回の着弾で時間だけ消費し、別弾を出さず状態異常を独立判定する", () => {
    for (const skill of arrows) {
        assert.deepEqual(skill.compileElementalArrow().inherited, {
            grant: "commonGrantOnceOnAcceptedCast", damage: "addToNormalAttack", extraProjectile: false,
            durationCost: "firstImpactIncludingBlockOrEvade", onNoImpact: "keepDuration",
            additionalResourceCost: false, chance: "inheritedConditionChance",
            durationTicks: "conditionDurationTicks", gate: "nonEvadedHpOrShieldDamage",
        });
    }
});
