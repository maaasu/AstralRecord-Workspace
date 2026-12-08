import assert from "node:assert/strict";
import { build } from "esbuild";
import test from "node:test";
import { fileURLToPath } from "node:url";

const source = fileURLToPath(new URL("../src/skills/sharpshooter-phantom-shot.ts", import.meta.url));
const shared = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const built = await build({
    entryPoints: [source], bundle: true, write: false, platform: "neutral", format: "esm",
    alias: { "@astralrecord/api": shared },
});
const { default: skill } = await import(
    "data:text/javascript;base64," + Buffer.from(built.outputFiles[0].contents).toString("base64")
);

test("ファントムショットの承認宣言はマスタキーのみを公開し、固定値や実行状態を持たない", () => {
    assert.equal(skill.id, "sharpshooter_phantom_shot");
    assert.deepEqual(Object.keys(skill).sort(), ["compilePhantomShot", "id"]);
    const policy = skill.compilePhantomShot();
    assert.equal(policy.version, 1);
    assert.equal(policy.operation, "rangedSuccessiveHitVolley");
    assert.deepEqual(policy.parameters, {
        range: "range", speed: "projectileSpeed", padding: "projectileHitRadius", damage: "damageRatio",
        count: "shotCount", intervalTicks: "shotIntervalTicks", windowTicks: "successiveHitWindowTicks",
        recoveryRatio: "resourceRecoveryRatio",
    });
    assert.deepEqual(JSON.parse(JSON.stringify(policy)), policy);
    for (const item of [policy, ...Object.values(policy), policy.hit.resources]) {
        assert.ok(Object.isFrozen(item));
    }
});

test("毎弾の照準、有効命中のみの連続回復、継承付与とCT確定の方針を保つ", () => {
    const policy = skill.compilePhantomShot();
    assert.deepEqual(policy.launch, {
        aim: "liveAtEachShot", owner: "sameActiveCastAndInstance", collision: "firstEntityOrBlock",
    });
    assert.deepEqual(policy.hit, {
        attack: "RANGED", element: "NONE", recovery: "nonEvadedHpOrShieldDamage", scope: "sameCast",
        window: "inclusiveSincePreviousEffectiveHit", recoveryBase: "currentMaximum", resources: ["MP", "ENG"],
    });
    assert.deepEqual(policy.accepted, { inheritance: "commonGrantOnce" });
    assert.deepEqual(policy.cooldown, {
        trigger: "anyActiveInheritanceAtCast", operation: "doubleBaseBeforeReduction",
    });
});
