import assert from "node:assert/strict";
import { build } from "esbuild";
import { writeFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";

const src = fileURLToPath(new URL("../src/skills/phantom-archer-wraith-step.ts", import.meta.url));
const api = fileURLToPath(new URL("../src/shared/api.ts", import.meta.url));
const buildOptions = { entryPoints: [src], bundle: true, write: false, platform: "neutral",
    alias: { "@astralrecord/api": api } };
const module = await build({ ...buildOptions, format: "esm" });
const code = Buffer.from(module.outputFiles[0].contents).toString("base64");
const { default: rule, arm, invalidate, release } = await import("data:text/javascript;base64," + code);
const armed = { moved: true, bound: true, ownerPresent: true, usableBow: true };
const shadow = { action: "phantom_archer_shadow_stitch", launched: true, bound: true, ownerPresent: true, usableBow: true };
const ready = () => arm(null, armed, 100, "published-a", 120, 0.6);

test("declares only successful backstep/three real projectile release events and no tick handler", () => {
    assert.equal(rule.id, "phantom_archer_wraith_step");
    assert.equal(rule.onCast, undefined);
    assert.deepEqual(rule.compileWraithStep(), {
        schemaVersion: 1, operation: "reserveOnePhantomArrow", armOn: "phantom_archer_mist_retreat",
        armPhase: "successfulBackstep", releaseOn: ["phantom_archer_shadow_stitch", "phantom_archer_soul_pierce", "phantom_archer_eclipse_shot"],
        releasePhase: "afterPrimaryProjectileLaunch", deadline: "exclusive", replace: "one",
        clearOn: "passiveDeactivationOrOwnerInvalidation", weaponAtRelease: "usableBow",
        durationParam: "readyDurationTicks", ratioParam: "phantomDamageRatio", impact: "singleUnmarkedRangedHit",
    });
});
test("blocked/unbound/owner-invalid retreat does not grant or overwrite; successful retreat replaces", () => {
    const existing = ready();
    for (const key of Object.keys(armed)) {
        assert.equal(arm(null, { ...armed, [key]: false }, 100, "a", 120, 0.6), null);
        assert.equal(arm(existing, { ...armed, [key]: false }, 100, "a", 120, 0.6), existing);
    }
    const replaced = arm(existing, armed, 110, "published-b", 125, 0.5);
    assert.deepEqual(replaced, { generation: "published-b", expiresAt: 235, multiplier: 0.5 });
    for (const bad of [undefined, "120", 0, 1.5, 401, Infinity]) {
        assert.equal(arm(existing, armed, 110, "published-b", bad, 0.5), existing);
    }
    for (const bad of [undefined, "0.6", 0, -0.1, NaN, Infinity]) {
        assert.equal(arm(null, armed, 100, "published-a", 120, bad), null);
    }
    assert.equal(arm(null, armed, Number.MAX_SAFE_INTEGER, "a", 120, 0.6), null);
});
test("countdown is exclusive at actual projectile launch and each grant is consumed once", () => {
    const existing = ready();
    assert.deepEqual(release(existing, { ...shadow, action: "phantom_archer_eclipse_shot", launched: false }, 215, 6),
        { remaining: existing, arrow: null });
    for (const action of rule.compileWraithStep().releaseOn) {
        const first = release(existing, { ...shadow, action }, 219, 5);
        assert.deepEqual(first, { remaining: null, arrow: { generation: "published-a", damageRatio: 3 } });
        assert.deepEqual(release(first.remaining, shadow, 219, 5), { remaining: null, arrow: null });
        assert.deepEqual(release(existing, { ...shadow, action }, 220, 5), { remaining: null, arrow: null });
    }
});
test("nonqualifying shots leave the grant, invalidated bind/owner cannot be revived, release requires current bow", () => {
    const existing = ready();
    for (const action of ["normal_bow", "phantom_archer_dread_bloom", "phantom_archer_echo_volley", "phantom_archer_spectral_sentry"]) {
        assert.deepEqual(release(existing, { ...shadow, action }, 101, 5), { remaining: existing, arrow: null });
    }
    for (const key of ["bound", "ownerPresent", "usableBow"]) {
        assert.deepEqual(release(existing, { ...shadow, [key]: false }, 101, 5), { remaining: null, arrow: null });
    }
    for (const [bound, owner] of [[false, true], [true, false]]) {
        assert.deepEqual(release(invalidate(existing, bound, owner), shadow, 101, 5), { remaining: null, arrow: null });
    }
    assert.equal(invalidate(existing, true, true), existing);
});

if (process.env.ASTRAL_WRAITH_TEST_GUEST) {
    const guest = await build({ ...buildOptions, format: "iife", globalName: "candidate" });
    await writeFile(process.env.ASTRAL_WRAITH_TEST_GUEST, guest.outputFiles[0].text + "\ncandidate;");
}
