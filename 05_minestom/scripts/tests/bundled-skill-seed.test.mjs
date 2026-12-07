import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawnSync } from "node:child_process";
import { copyFile, cp, mkdtemp, readFile, readdir, rm, symlink, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { fileURLToPath } from "node:url";
import test from "node:test";

const scripts = fileURLToPath(new URL("../", import.meta.url));
const candidate = fileURLToPath(new URL("../../src/main/resources/dev/astralrecord/dev2/feature/scripting/seed/", import.meta.url));
const approvedManifest = "bd595cb8c533fb89b263585872fed4c96d491efe03c909f26ad0f7ed69e738da";
const palette = [
    ["paladin_defense_conversion", "src/skills/paladin-defense-conversion.ts",
        "52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138"],
    ["wizard_self_heal", "src/skills/wizard-self-heal.ts",
        "8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc"]
];
const sha = bytes => createHash("sha256").update(bytes).digest("hex");

test("both bundled skills reproduce the exact approved manifest and JavaScript",
    { timeout: 30_000 }, async t => {
        const scratch = await mkdtemp(join(tmpdir(), "astral-dual-skill-seed-"));
        t.after(() => rm(scratch, { recursive: true, force: true }));
        for (const file of ["build.mjs", "package.json", "package-lock.json", "tsconfig.json"]) {
            await copyFile(join(scripts, file), join(scratch, file));
        }
        await cp(join(scripts, "src"), join(scratch, "src"), { recursive: true, verbatimSymlinks: true });
        await symlink(join(scripts, "node_modules"), join(scratch, "node_modules"), "junction");
        await writeFile(join(scratch, "catalog.json"), JSON.stringify({ entries: palette.map(([id, source]) => ({
            kind: "skill", id, source
        })) }) + "\n", { flag: "wx" });

        const built = spawnSync(process.execPath, ["build.mjs"], { cwd: scratch, encoding: "utf8", timeout: 20_000 });
        assert.ifError(built.error);
        assert.equal(built.status, 0, built.stderr || built.stdout);
        const out = join(scratch, "dist");
        const manifest = await readFile(join(candidate, "current.json"));
        assert.equal(sha(manifest), approvedManifest);
        assert.deepEqual(JSON.parse(manifest), { schemaVersion: 1, apiVersion: 1,
            entries: palette.map(([id, , sha256]) => ({ kind: "skill", id, file: "bundles/" + sha256 + ".js", sha256 })) });
        assert.deepEqual(await readFile(join(out, "current.json")), manifest);
        const filenames = palette.map(([, , hash]) => hash + ".js").sort();
        assert.deepEqual((await readdir(join(candidate, "bundles"))).sort(), filenames);
        assert.deepEqual((await readdir(join(out, "bundles"))).sort(), filenames);
        for (const [, , hash] of palette) {
            const relative = join("bundles", hash + ".js");
            const expected = await readFile(join(candidate, relative));
            assert.equal(sha(expected), hash);
            assert.deepEqual(await readFile(join(out, relative)), expected);
        }
    });
