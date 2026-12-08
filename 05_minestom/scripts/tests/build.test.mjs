import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawn, spawnSync } from "node:child_process";
import { copyFile, mkdir, mkdtemp, readFile, rm, symlink, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { tmpdir } from "node:os";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";
import { runInNewContext } from "node:vm";
import test from "node:test";

const source = dirname(dirname(fileURLToPath(import.meta.url)));
const alpha = `import { defineSkill } from "@astralrecord/api";
import { amount } from "../shared/common.ts";
export default defineSkill<{ record: (n: number) => void }>({
    id: "alpha", onCast(ctx) { ctx.record(amount); }
});\n`;
const beta = `import { defineBoss } from "@astralrecord/api";
export default defineBoss({ id: "beta" });\n`;
const catalog = { entries: [
    { kind: "skill", id: "alpha", source: "src/skills/alpha.ts" },
    { kind: "boss", id: "beta", source: "src/bosses/beta.ts" }
] };

async function fixture(t) {
    const root = await mkdtemp(join(tmpdir(), "astral-content-"));
    t.after(() => rm(root, { recursive: true, force: true }));
    for (const directory of ["shared", "skills", "bosses"]) await mkdir(join(root, "src", directory), { recursive: true });
    for (const file of ["build.mjs", "tsconfig.json", "package.json", "package-lock.json", "src/shared/api.ts"]) {
        await copyFile(join(source, file), join(root, file));
    }
    await symlink(join(source, "node_modules"), join(root, "node_modules"), "junction");
    await writeFile(join(root, "catalog.json"), JSON.stringify(catalog));
    await writeFile(join(root, "src/skills/alpha.ts"), alpha);
    await writeFile(join(root, "src/bosses/beta.ts"), beta);
    await writeFile(join(root, "src/shared/common.ts"), "export const amount = 4;\n");
    return root;
}

const run = root => spawnSync(process.execPath, ["build.mjs"], { cwd: root, encoding: "utf8", timeout: 20_000 });
const manifestFile = root => join(root, "dist", "current.json");
const bytes = root => readFile(manifestFile(root), "utf8");
async function manifest(root) { return JSON.parse(await bytes(root)); }
const skill = m => m.entries.find(e => e.id === "alpha");

test("publishes verified immutable content, rebuilds only affected entries, and retains prior generations", async t => {
    const root = await fixture(t);

    const initial = run(root);
    assert.equal(initial.status, 0, initial.stderr);
    assert.match(initial.stdout, /rebuilt=2 reused=0 published=true/);
    const m = await manifest(root);
    assert.equal(m.schemaVersion, 1);
    assert.equal(m.apiVersion, 1);
    const oldBytes = await readFile(join(root, "dist", skill(m).file));
    const oldCode = oldBytes.toString("utf8");
    assert.equal(createHash("sha256").update(oldBytes).digest("hex"), skill(m).sha256);
    const definition = runInNewContext(oldCode, Object.create(null), { timeout: 1000 });
    assert.equal(definition.id, "alpha");
    let observed;
    definition.onCast({ record: value => { observed = value; } });
    assert.equal(observed, 4);

    assert.match(run(root).stdout, /rebuilt=0 reused=2 published=false/);
    await writeFile(join(root, "src/shared/common.ts"), "export const amount = 7;\n");
    const changed = run(root);
    assert.equal(changed.status, 0, changed.stderr);
    assert.match(changed.stdout, /rebuilt=1 reused=1 published=true/);
    const next = await manifest(root);
    assert.equal(next.entries[0].id, "beta");
    assert.equal(next.entries[0].sha256, m.entries[0].sha256);
    assert.notEqual(skill(next).sha256, skill(m).sha256);
    assert.deepEqual(await readFile(join(root, "dist", skill(m).file)), oldBytes);
    const revised = runInNewContext(await readFile(join(root, "dist", skill(next).file), "utf8"), {}, { timeout: 1000 });
    revised.onCast({ record: value => { observed = value; } });
    assert.equal(observed, 7);
});

test("build failures and unsafe catalog paths leave the last publication unchanged", async t => {
    const root = await fixture(t);
    assert.equal(run(root).status, 0);
    const before = await bytes(root);
    await writeFile(join(root, "src/shared/common.ts"), 'export const amount = "not a number";\n');
    assert.notEqual(run(root).status, 0);
    assert.equal(await bytes(root), before);

    await writeFile(join(root, "src/shared/common.ts"), "export const amount = 4;\n");
    await writeFile(join(root, "src/skills/alpha.ts"), alpha.replace('"alpha"', '"wrong"'));
    const mismatch = run(root);
    assert.notEqual(mismatch.status, 0);
    assert.match(mismatch.stderr, /Expected export default defineSkill/);
    assert.equal(await bytes(root), before);

    await writeFile(join(root, "catalog.json"), JSON.stringify({ entries: [
        { ...catalog.entries[0], source: "src/skills/../../src/skills/alpha.ts" }
    ] }));
    const traversal = run(root);
    assert.notEqual(traversal.status, 0);
    assert.match(traversal.stderr, /Invalid catalog entry/);
    assert.equal(await bytes(root), before);
});

test("watch updates once on a dependency change, keeps first artifact during invalid edits, then recovers", { timeout: 30_000 }, async t => {
    const root = await fixture(t);
    const child = spawn(process.execPath, ["build.mjs", "--watch"], { cwd: root });
    t.after(async () => {
        if (child.exitCode == null) {
            child.kill();
            await new Promise(done => child.once("exit", done));
        }
    });

    let terminal = "";
    child.stdout.on("data", data => { terminal += data; });
    child.stderr.on("data", data => { terminal += data; });
    async function until(condition) {
        for (let i = 0; i < 120; i++) {
            if (condition()) return;
            if (child.exitCode != null) break;
            await delay(80);
        }
        assert.fail("Expected watch output: " + terminal);
    }

    await until(() => terminal.includes("rebuilt=2 reused=0 published=true"));
    const old = await bytes(root);
    await writeFile(join(root, "src/shared/common.ts"), 'export const amount = "bad";\n');
    await until(() => terminal.includes("Type checking failed"));
    assert.equal(await bytes(root), old);
    await writeFile(join(root, "src/shared/common.ts"), "export const amount = 9;\n");
    await until(() => terminal.includes("rebuilt=1 reused=1 published=true"));
    assert.notEqual(await bytes(root), old);
});
