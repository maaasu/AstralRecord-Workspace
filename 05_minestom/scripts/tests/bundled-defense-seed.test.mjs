import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawnSync } from "node:child_process";
import { copyFile, cp, mkdir, mkdtemp, readFile, readdir, rm, symlink, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { tmpdir } from "node:os";
import { fileURLToPath } from "node:url";
import test from "node:test";

const scripts = fileURLToPath(new URL("../", import.meta.url));
const seed = fileURLToPath(new URL("../../src/main/resources/dev/astralrecord/dev2/feature/scripting/seed/",
    import.meta.url));
const manifestDigest = "7eda53ee736d10811d00a14680a363c9930bb1ac5052a6b31f7f612dc78aa521";
const moduleDigest = "52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138";
const hash = bytes => createHash("sha256").update(bytes).digest("hex");

test("bundled defense seed is the reviewed, byte-for-byte reproducible TypeScript build", { timeout: 30_000 }, async t => {
    const snapshot = await mkdtemp(join(tmpdir(), "astral-defense-seed-"));
    t.after(() => rm(snapshot, { recursive: true, force: true }));

    // The production catalog is not read or changed. Only this isolated source
    // snapshot is built into a separate throwaway output location.
    for (const file of ["build.mjs", "package.json", "package-lock.json", "tsconfig.json"]) {
        const target = join(snapshot, file);
        await mkdir(dirname(target), { recursive: true });
        await copyFile(join(scripts, file), target);
    }
    await cp(join(scripts, "src"), join(snapshot, "src"), { recursive: true, verbatimSymlinks: true });
    await symlink(join(scripts, "node_modules"), join(snapshot, "node_modules"), "junction");
    await writeFile(join(snapshot, "catalog.json"), JSON.stringify({ entries: [
        { kind: "skill", id: "paladin_defense_conversion", source: "src/skills/paladin-defense-conversion.ts" }
    ] }) + "\n", { flag: "wx" });

    const result = spawnSync(process.execPath, ["build.mjs"], { cwd: snapshot, encoding: "utf8", timeout: 20_000 });
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stderr || result.stdout);

    const built = join(snapshot, "dist");
    const approvedManifest = await readFile(join(seed, "current.json"));
    assert.equal(hash(approvedManifest), manifestDigest, "reviewed seed manifest changed");
    assert.deepEqual(await readFile(join(built, "current.json")), approvedManifest, "regenerated manifest differs");
    const bundle = moduleDigest + ".js";
    assert.deepEqual(await readdir(join(seed, "bundles")), [bundle], "seed contains unapproved assets");
    assert.deepEqual(await readdir(join(built, "bundles")), [bundle], "build contains unexpected assets");
    const approvedBytes = await readFile(join(seed, "bundles", bundle));
    assert.equal(hash(approvedBytes), moduleDigest, "reviewed module changed");
    assert.deepEqual(await readFile(join(built, "bundles", bundle)), approvedBytes, "regenerated JS differs");
});
