// This is a development/CI tool. The game server consumes artifacts, not Node.js.
import { createHash, randomUUID } from "node:crypto";
import { spawn } from "node:child_process";
import {
    lstat, mkdir, open, readFile, readdir, rename, rm, writeFile
} from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, join, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";
import { build } from "esbuild";
import ts from "typescript";

const root = dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const apiVersion = 1;
const compilerKeys = ["build.mjs", "package.json", "package-lock.json", "tsconfig.json"];
const catalog = "catalog.json";
const folders = new Map([["skill", "skills"], ["boss", "bosses"], ["mob", "mobs"]]);
const idPattern = /^[a-z0-9][a-z0-9_.-]{0,95}$/;
const filePattern = /^src\/(?:[a-zA-Z0-9_-]+\/)*[a-zA-Z0-9_-]+\.ts$/;
const digest = content => createHash("sha256").update(content).digest("hex");
const encoded = value => JSON.stringify(value) + "\n";
const keyFor = ({ kind, id }) => kind + ":" + id;

async function regular(path) {
    if (!(await lstat(path)).isFile()) throw new Error("Expected regular file: " + path);
    return readFile(path);
}

async function optional(path) {
    try {
        return await regular(path);
    } catch (error) {
        if (error.code === "ENOENT") return null;
        throw error;
    }
}

async function directory(path) {
    if (!(await lstat(path)).isDirectory()) throw new Error("Expected non-symlink directory: " + path);
}

async function createDirectory(path) {
    await mkdir(path, { recursive: true });
    await directory(path);
}

async function scan() {
    const contents = new Map();
    for (const key of [...compilerKeys, catalog]) contents.set(key, await regular(join(root, key)));

    async function visit(relative) {
        await directory(join(root, relative));
        for (const name of (await readdir(join(root, relative))).sort()) {
            const key = relative + "/" + name;
            const info = await lstat(join(root, key));
            if (info.isSymbolicLink()) throw new Error("Source symlink is not supported: " + key);
            if (info.isDirectory()) {
                if (!/^[a-zA-Z0-9_-]+$/.test(name)) throw new Error("Unsupported source directory: " + key);
                await visit(key);
            } else if (filePattern.test(key)) {
                contents.set(key, await regular(join(root, key)));
            } else {
                throw new Error("Unsupported source file: " + key);
            }
        }
    }

    await visit("src");
    const hashes = new Map([...contents].map(([key, value]) => [key, digest(value)]));
    return {
        contents, hashes, signature: digest(encoded([...hashes])),
        compiler: digest(encoded(compilerKeys.map(key => hashes.get(key))))
    };
}

function extractDefaultId(source, text, kind) {
    const file = ts.createSourceFile(source, text, ts.ScriptTarget.ES2022, true, ts.ScriptKind.TS);
    const declaration = file.statements.filter(statement => ts.isExportAssignment(statement) && !statement.isExportEquals);
    const signature = "define" + kind[0].toUpperCase() + kind.slice(1);
    const fromApi = file.statements.some(statement => ts.isImportDeclaration(statement)
        && ts.isStringLiteral(statement.moduleSpecifier) && statement.moduleSpecifier.text === "@astralrecord/api"
        && statement.importClause?.namedBindings && ts.isNamedImports(statement.importClause.namedBindings)
        && statement.importClause.namedBindings.elements.some(binding =>
            !binding.isTypeOnly && !binding.propertyName && binding.name.text === signature));
    const expression = declaration[0]?.expression;
    const argument = expression && ts.isCallExpression(expression) && expression.arguments.length === 1
        && ts.isIdentifier(expression.expression) && expression.expression.text === signature && expression.arguments[0];
    const ids = argument && ts.isObjectLiteralExpression(argument) && argument.properties.filter(item =>
        ts.isPropertyAssignment(item) && (ts.isIdentifier(item.name) || ts.isStringLiteral(item.name))
            && item.name.text === "id");
    if (declaration.length === 1 && fromApi && ids && ids.length === 1 && ts.isStringLiteral(ids[0].initializer)) {
        return ids[0].initializer.text;
    }
    return null;
}

function parseCatalog(snapshot) {
    const document = JSON.parse(snapshot.contents.get(catalog).toString("utf8"));
    if (!document || Object.keys(document).join(",") !== "entries" || !Array.isArray(document.entries)
        || document.entries.length > 10_000) throw new Error("Invalid content catalog");

    const entries = new Set(), sources = new Set(), resolved = [];
    for (const row of document.entries) {
        if (!row || Object.keys(row).sort().join(",") !== "id,kind,source"
            || typeof row.id !== "string" || !idPattern.test(row.id)
            || !folders.has(row.kind) || typeof row.source !== "string" || !filePattern.test(row.source)
            || !row.source.startsWith("src/" + folders.get(row.kind) + "/")
            || !snapshot.contents.has(row.source) || entries.has(keyFor(row)) || sources.has(row.source)) {
            throw new Error("Invalid catalog entry: " + JSON.stringify(row));
        }
        entries.add(keyFor(row));
        sources.add(row.source);
        resolved.push(row);
    }

    // Auto-discover new skill/boss/mob TypeScript modules placed under src/{skills,bosses,mobs}/
    // without requiring manual edits to catalog.json.
    for (const [kind, folder] of folders.entries()) {
        const prefix = "src/" + folder + "/";
        for (const [source, bytes] of snapshot.contents.entries()) {
            if (!source.startsWith(prefix) || sources.has(source)) continue;
            const id = extractDefaultId(source, bytes.toString("utf8"), kind);
            if (!id) continue;
            if (!idPattern.test(id)) throw new Error("Invalid auto-discovered script id: " + id + " in " + source);
            const row = { kind, id, source };
            if (entries.has(keyFor(row))) throw new Error("Duplicate script id: " + keyFor(row));
            entries.add(keyFor(row));
            sources.add(source);
            resolved.push(row);
        }
    }
    return resolved.sort((a, b) => keyFor(a) < keyFor(b) ? -1 : 1);
}

async function typecheck(snapshot, cacheDir) {
    // Materialize the exact bytes being bundled, not the editor's mutable working tree.
    // Keep the staging path stable so TypeScript can reuse .tsbuildinfo across changes.
    const stage = join(cacheDir, "typecheck-input");
    await rm(stage, { recursive: true, force: true });
    await mkdir(stage);
    for (const [name, data] of snapshot.contents) {
        if (!name.startsWith("src/") && name !== "tsconfig.json" && name !== "package.json") continue;
        const to = join(stage, name);
        await mkdir(dirname(to), { recursive: true });
        await writeFile(to, data);
    }
    const file = require.resolve("typescript/bin/tsc");
    await new Promise((done, fail) => {
        const child = spawn(process.execPath, [file, "-p", "tsconfig.json", "--tsBuildInfoFile", "../bundle-typecheck.tsbuildinfo"],
            { cwd: stage, stdio: "inherit" });
        child.once("error", fail);
        child.once("exit", (code, signal) => code === 0
            ? done() : fail(new Error("Type checking failed (" + (code ?? signal) + ")")));
    });
}

function validateModule(source, text, entry) {
    const file = ts.createSourceFile(source, text, ts.ScriptTarget.ES2022, true, ts.ScriptKind.TS);
    function visit(node) {
        if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword) {
            throw new Error("Dynamic imports are not supported: " + source);
        }
        ts.forEachChild(node, visit);
    }
    visit(file);

    if (source !== entry.source) return;
    const declaration = file.statements.filter(statement => ts.isExportAssignment(statement) && !statement.isExportEquals);
    const signature = "define" + entry.kind[0].toUpperCase() + entry.kind.slice(1);
    const fromApi = file.statements.some(statement => ts.isImportDeclaration(statement)
        && ts.isStringLiteral(statement.moduleSpecifier) && statement.moduleSpecifier.text === "@astralrecord/api"
        && statement.importClause?.namedBindings && ts.isNamedImports(statement.importClause.namedBindings)
        && statement.importClause.namedBindings.elements.some(binding =>
            !binding.isTypeOnly && !binding.propertyName && binding.name.text === signature));
    const expression = declaration[0]?.expression;
    const argument = expression && ts.isCallExpression(expression) && expression.arguments.length === 1
        && ts.isIdentifier(expression.expression) && expression.expression.text === signature && expression.arguments[0];
    const ids = argument && ts.isObjectLiteralExpression(argument) && argument.properties.filter(item =>
        ts.isPropertyAssignment(item) && (ts.isIdentifier(item.name) || ts.isStringLiteral(item.name))
            && item.name.text === "id");
    if (declaration.length !== 1 || !fromApi || !ids || ids.length !== 1 || !ts.isStringLiteral(ids[0].initializer)
        || ids[0].initializer.text !== entry.id) {
        throw new Error(`Expected export default ${signature}({ id: "${entry.id}", ... }): ${source}`);
    }
}

function sourcePlugin(snapshot, entry) {
    return {
        name: "astral-content-source",
        setup(builder) {
            builder.onResolve({ filter: /.*/ }, args => {
                let relative;
                if (args.kind === "entry-point" && args.path.replace(/^\.\//, "") === entry.source) {
                    relative = entry.source;
                } else if (args.kind === "import-statement" && args.path === "@astralrecord/api") {
                    relative = "src/shared/api.ts";
                } else if (args.kind === "import-statement" && /^\.\.?\//.test(args.path)
                    && /^([a-zA-Z0-9_./-])+\.ts$/.test(args.path)) {
                    const absolute = resolve(args.resolveDir, args.path);
                    if (absolute.startsWith(root + sep)) relative = absolute.slice(root.length + 1).split(sep).join("/");
                }
                if (!relative || !filePattern.test(relative) || !snapshot.contents.has(relative)) {
                    return { errors: [{ text: "Unsupported or missing static TypeScript import: " + args.path }] };
                }
                return { namespace: "astral-content", path: relative };
            });
            builder.onLoad({ filter: /.*/, namespace: "astral-content" }, args => {
                const contents = snapshot.contents.get(args.path).toString("utf8");
                validateModule(args.path, contents, entry);
                return { contents, loader: "ts", resolveDir: dirname(join(root, args.path)) };
            });
        }
    };
}

async function compile(entry, snapshot) {
    const program = await build({
        absWorkingDir: root,
        entryPoints: [entry.source],
        bundle: true,
        target: "es2022",
        platform: "neutral",
        format: "iife",
        globalName: "__astral_content",
        legalComments: "inline",
        charset: "utf8",
        metafile: true,
        write: false,
        outfile: "bundle.js",
        plugins: [sourcePlugin(snapshot, entry)]
    });
    if (program.outputFiles.length !== 1) throw new Error("Unexpected esbuild output");
    const javascript = Buffer.from("(() => {\n\"use strict\";\n" + program.outputFiles[0].text
        + "\nreturn __astral_content.default;\n})()\n", "utf8");
    const dependencies = Object.keys(program.metafile.inputs).map(name => {
        const prefix = "astral-content:";
        if (!name.startsWith(prefix)) throw new Error("Unexpected dependency: " + name);
        const key = name.slice(prefix.length);
        return [key, snapshot.hashes.get(key)];
    }).sort((a, b) => a[0] < b[0] ? -1 : 1);
    return { javascript, dependencies };
}

async function writeAtomic(path, bytes) {
    const previous = await optional(path);
    if (previous?.equals(Buffer.from(bytes))) return false;
    const temp = path + "." + randomUUID() + ".tmp";
    try {
        const file = await open(temp, "wx");
        try {
            await file.writeFile(bytes);
            await file.sync();
        } finally {
            await file.close();
        }
        await rename(temp, path);
        return true;
    } finally {
        await rm(temp, { force: true });
    }
}

async function previousCache(path, compiler) {
    const content = await optional(path);
    if (content == null) return {};
    try {
        const parsed = JSON.parse(content.toString("utf8"));
        if (parsed.compiler === compiler && parsed.entries && typeof parsed.entries === "object") return parsed.entries;
    } catch {
        // A broken acceleration cache must not affect what is published.
    }
    return {};
}

async function buildSnapshot(snapshot) {
    const artifacts = join(root, "dist");
    const lock = join(artifacts, ".build-lock");
    const cacheDir = join(root, ".cache");
    await createDirectory(artifacts);
    try {
        await mkdir(lock);
    } catch (error) {
        if (error.code === "EEXIST") throw new Error("Another publisher is active (dist/.build-lock)");
        throw error;
    }
    try {
        const entries = parseCatalog(snapshot);
        await createDirectory(cacheDir);
        await createDirectory(join(artifacts, "bundles"));
        await typecheck(snapshot, cacheDir);

        const cachePath = join(cacheDir, "bundles.json");
        const cached = await previousCache(cachePath, snapshot.compiler);
        const next = Object.create(null), manifest = [];
        let rebuilt = 0;
        for (const entry of entries) {
            const { kind, id, source } = entry;
            const key = keyFor(entry), prior = cached[key];
            let hash, dependencies;
            if (prior?.source === source && /^[a-f0-9]{64}$/.test(prior.hash)
                && Array.isArray(prior.dependencies) && prior.dependencies.some(row => row?.[0] === source)
                && prior.dependencies.every(row => Array.isArray(row) && typeof row[1] === "string"
                    && snapshot.hashes.get(row[0]) === row[1])) {
                const existing = await optional(join(artifacts, "bundles", prior.hash + ".js"));
                if (existing && digest(existing) === prior.hash) {
                    hash = prior.hash;
                    dependencies = prior.dependencies;
                }
            }
            if (hash == null) {
                const result = await compile(entry, snapshot);
                hash = digest(result.javascript);
                dependencies = result.dependencies;
                const file = join(artifacts, "bundles", hash + ".js");
                const existing = await optional(file);
                if (existing && digest(existing) !== hash) throw new Error("Corrupt bundle: " + hash);
                await writeAtomic(file, result.javascript);
                rebuilt++;
            }
            manifest.push({ kind, id, file: "bundles/" + hash + ".js", sha256: hash });
            next[key] = { source, hash, dependencies };
        }

        if ((await scan()).signature !== snapshot.signature) throw new Error("Inputs changed during build; retry");
        await writeAtomic(cachePath, encoded({ compiler: snapshot.compiler, entries: next }));
        const published = await writeAtomic(join(artifacts, "current.json"),
            encoded({ schemaVersion: 1, apiVersion, entries: manifest }));
        console.log(`content: rebuilt=${rebuilt} reused=${entries.length - rebuilt} published=${published}`);
    } finally {
        await rm(lock, { recursive: true });
    }
}

async function main() {
    if (process.argv.length === 2) {
        await buildSnapshot(await scan());
        return;
    }
    if (process.argv.length !== 3 || process.argv[2] !== "--watch") throw new Error("Usage: node build.mjs [--watch]");
    let attempted, pending, settledAt = 0, scanning = true, lastScanError;
    for (const signal of ["SIGINT", "SIGTERM"]) process.once(signal, () => { scanning = false; });
    while (scanning) {
        try {
            const snapshot = await scan();
            lastScanError = undefined;
            if (pending !== snapshot.signature) {
                pending = snapshot.signature;
                settledAt = performance.now();
            }
            if (attempted !== pending && performance.now() - settledAt >= 250) {
                attempted = pending;
                try {
                    await buildSnapshot(snapshot);
                } catch (error) {
                    console.error(error.message);
                    // Builds interrupted by a concurrent editor should retry even if the editor restored old bytes.
                    if (error.message === "Inputs changed during build; retry") {
                        attempted = undefined;
                        settledAt = performance.now();
                    }
                }
            }
        } catch (error) {
            if (lastScanError !== error.message) console.error(error.message);
            lastScanError = error.message;
            pending = undefined;
        }
        if (scanning) await delay(100);
    }
}

main().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
