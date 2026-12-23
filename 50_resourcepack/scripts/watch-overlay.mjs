// Zero-dependency Java Edition overlay resource pack watcher & local HTTP server.
// Watches 50_resourcepack/assets + metadata JSONs, builds a lightweight overlay ZIP,
// writes dist/pack-manifest.json atomically, and serves the ZIP over HTTP for live reload.
import { createHash, randomUUID } from "node:crypto";
import { createServer } from "node:http";
import { mkdir, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";

const scriptDir = dirname(fileURLToPath(import.meta.url));
const packRoot = resolve(scriptDir, "..");
const distDir = join(packRoot, "dist");
const manifestPath = join(distDir, "pack-manifest.json");

const args = new Map();
for (let i = 2; i < process.argv.length; i++) {
    const arg = process.argv[i];
    if (arg.startsWith("--")) {
        const next = process.argv[i + 1];
        if (next && !next.startsWith("--")) {
            args.set(arg, next);
            i++;
        } else {
            args.set(arg, "true");
        }
    }
}

const port = Number(args.get("--port") ?? 18080);
const host = String(args.get("--host") ?? "127.0.0.1");
const once = args.get("--once") === "true";
const diffOnly = args.get("--diff-only") === "true";
const publishDir = args.get("--publish-dir") ? resolve(String(args.get("--publish-dir"))) : null;
const baseZipArg = args.get("--base-zip") ? resolve(String(args.get("--base-zip"))) : null;
const rawBaseManifestName = String(args.get("--base-manifest") ?? "manifest-dev.json").trim();
if (!/^[a-zA-Z0-9._-]+$/.test(rawBaseManifestName) || rawBaseManifestName.includes("..")) {
    throw new Error(`Invalid --base-manifest file name: ${rawBaseManifestName}`);
}
const baseManifestName = rawBaseManifestName;
const publicBase = String(args.get("--public-base") ?? `http://${host}:${port}`).replace(/\/$/, "");
const outputManifest = args.get("--manifest") ? resolve(String(args.get("--manifest"))) : manifestPath;
const maxRetainedOverlays = 5;
// build-resourcepack.ps1 と同じテキスト資産を LF に揃えてベース ZIP との CRC32/サイズ比較を一致させる。
const TEXT_LF_EXTENSIONS = [".json", ".mcmeta", ".txt", ".material", ".vsh", ".glsl"];

function normalizePackBytes(relPath, data) {
    if (TEXT_LF_EXTENSIONS.some(ext => relPath.endsWith(ext))) {
        return Buffer.from(data.toString("utf8").replace(/\r\n/g, "\n"), "utf8");
    }
    return data;
}

/**
 * 現行の Java コンテナ GUI 等は sources/java-gui-native からビルド時に収録され、
 * assets/ 側にはアーカイブ済みの旧版が残る。重複する相対パスを検出し、オーバーレイでの上書きを防ぐ。
 */
async function collectNativeGuiOverrideSet() {
    const nativeRoot = join(packRoot, "sources/java-gui-native");
    const files = await collectFiles(nativeRoot);
    return new Set(files.map(file => relative(nativeRoot, file).replace(/\\/g, "/")));
}

const UNPACKAGED_OVERLAY_ASSETS = new Set([
    "assets/astralrecord/lang/ja_jp.json",
    "assets/astralrecord/models/item/generated.json"
]);

/**
 * フルビルド（build-resourcepack.ps1）で合成生成または別ソース差し替えされるパス、
 * および配布パック本体へ収録されないビルド入力・プレースホルダ資産はオーバーレイ対象外とする。
 */
function isExcludedOverlayAsset(relPath, nativeGuiOverrides) {
    if (/(^|\/)\.[^/]+$/.test(relPath)) return true;
    if (relPath.startsWith("assets/minecraft/items/")) return true;
    if (relPath.startsWith("assets/astralrecord/textures/buff_hud/")) return true;
    if (UNPACKAGED_OVERLAY_ASSETS.has(relPath)) return true;
    if (nativeGuiOverrides.has(relPath)) return true;
    return false;
}

/**
 * 既存 ZIP の Central Directory だけを走査し、解凍せずに (path -> {crc32, size}) を高速抽出する。
 * 差分オーバーレイ生成時にベースパックと同一内容のアセットをスキップするために使用する。
 */
async function readZipEntryFingerprints(zipPath) {
    let zipInfo;
    try {
        zipInfo = await stat(zipPath);
    } catch {
        return null;
    }
    const cacheKey = createHash("sha256")
        .update(`${zipPath}:${zipInfo.size}:${zipInfo.mtimeMs}`)
        .digest("hex")
        .slice(0, 16);
    const cachePath = join(distDir, `.base-index-${cacheKey}.json`);
    const cached = await readJsonSafe(cachePath);
    if (cached && cached.entries && typeof cached.entries === "object") {
        const map = new Map();
        for (const [k, v] of Object.entries(cached.entries)) {
            if (Array.isArray(v) && v.length === 2) {
                map.set(k, { crc: v[0], size: v[1] });
            }
        }
        return map;
    }

    const buf = await readFile(zipPath);
    const minEocd = Math.max(0, buf.length - 65557);
    let eocdOffset = -1;
    for (let i = buf.length - 22; i >= minEocd; i--) {
        if (buf.readUInt32LE(i) === 0x06054b50) {
            eocdOffset = i;
            break;
        }
    }
    if (eocdOffset < 0) return null;
    const totalEntries = buf.readUInt16LE(eocdOffset + 10);
    const centralOffset = buf.readUInt32LE(eocdOffset + 16);
    if (totalEntries === 0xffff || centralOffset === 0xffffffff || centralOffset >= buf.length) {
        return null;
    }
    const map = new Map();
    const serialized = Object.create(null);
    let cursor = centralOffset;
    for (let i = 0; i < totalEntries && cursor + 46 <= buf.length; i++) {
        if (buf.readUInt32LE(cursor) !== 0x02014b50) break;
        const crc = buf.readUInt32LE(cursor + 16);
        const uncompressedSize = buf.readUInt32LE(cursor + 24);
        const nameLen = buf.readUInt16LE(cursor + 28);
        const extraLen = buf.readUInt16LE(cursor + 30);
        const commentLen = buf.readUInt16LE(cursor + 32);
        if (cursor + 46 + nameLen > buf.length) break;
        const name = buf.subarray(cursor + 46, cursor + 46 + nameLen).toString("utf8").replace(/\\/g, "/");
        map.set(name, { crc, size: uncompressedSize });
        serialized[name] = [crc, uncompressedSize];
        cursor += 46 + nameLen + extraLen + commentLen;
    }
    await writeAtomic(cachePath, JSON.stringify({ entries: serialized })).catch(() => {});
    return map;
}

async function computeFileSha1(filePath) {
    const buf = await readFile(filePath);
    return createHash("sha1").update(buf).digest("hex").toLowerCase();
}

async function resolveBaseZipInfo() {
    if (baseZipArg) {
        try {
            if ((await stat(baseZipArg)).isFile()) {
                const fileName = baseZipArg.split(/[\\/]/).pop() ?? "";
                const match = /^([0-9a-f]{40})\.zip$/i.exec(fileName);
                const sha1 = match ? match[1].toLowerCase() : await computeFileSha1(baseZipArg);
                return { path: baseZipArg, sha1 };
            }
        } catch {
            return null;
        }
    }
    if (publishDir) {
        const manifestDoc = await readJsonSafe(join(publishDir, baseManifestName));
        const sha1 = manifestDoc?.java?.sha1;
        if (typeof sha1 === "string" && /^[0-9a-f]{40}$/i.test(sha1)) {
            const normalizedSha1 = sha1.toLowerCase();
            const candidate = join(publishDir, `${normalizedSha1}.zip`);
            try {
                if ((await stat(candidate)).isFile()) {
                    return { path: candidate, sha1: normalizedSha1 };
                }
            } catch {
                // fall through
            }
        }
    }
    const localDistZip = join(distDir, "AstralRecordResourcePack.zip");
    try {
        if ((await stat(localDistZip)).isFile()) {
            return { path: localDistZip, sha1: await computeFileSha1(localDistZip) };
        }
    } catch {
        // optional
    }
    return null;
}

async function publishOverlayArchive(sha1, zipBuffer) {
    const fileName = `${sha1}.zip`;
    const targetPath = join(publishDir, fileName);
    let alreadyExists = false;
    try {
        alreadyExists = (await stat(targetPath)).isFile();
    } catch {
        alreadyExists = false;
    }
    if (!alreadyExists) {
        await writeAtomic(targetPath, zipBuffer);
    }

    // 自身が配置した開発オーバーレイ ZIP のみを履歴管理し、ベースパックや manifest*.json は絶対に削除しない。
    const historyPath = join(publishDir, ".dev-overlay-history.json");
    const historyDoc = await readJsonSafe(historyPath);
    const prev = Array.isArray(historyDoc?.overlays) ? historyDoc.overlays.filter(x => typeof x === "string") : [];
    const next = [fileName, ...prev.filter(x => x !== fileName)];
    const keep = next.slice(0, maxRetainedOverlays);
    const prune = next.slice(maxRetainedOverlays);

    const protectedFiles = new Set();
    for (const mf of new Set(["manifest.json", "manifest-dev.json", baseManifestName])) {
        const doc = await readJsonSafe(join(publishDir, mf));
        const baseSha1 = doc?.java?.sha1;
        if (typeof baseSha1 === "string" && /^[0-9a-f]{40}$/i.test(baseSha1)) {
            protectedFiles.add(`${baseSha1.toLowerCase()}.zip`);
        }
    }
    for (const oldFile of prune) {
        if (!/^[0-9a-f]{40}\.zip$/i.test(oldFile) || protectedFiles.has(oldFile.toLowerCase())) continue;
        await rm(join(publishDir, oldFile), { force: true }).catch(() => {});
    }
    await writeAtomic(historyPath, JSON.stringify({ overlays: keep }, null, 2) + "\n");
    return fileName;
}

// CRC32 table for pure-JS ZIP (STORE method - instant packaging without external dependencies).
const crcTable = new Uint32Array(256);
for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    crcTable[n] = c >>> 0;
}
function crc32(buf) {
    let c = 0xffffffff;
    for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
    return (c ^ 0xffffffff) >>> 0;
}

function buildStoreZip(entries) {
    const locals = [];
    const centrals = [];
    let offset = 0;
    for (const { name, data } of entries) {
        const nameBuf = Buffer.from(name.replace(/\\/g, "/"), "utf8");
        const crc = crc32(data);
        const local = Buffer.alloc(30 + nameBuf.length);
        local.writeUInt32LE(0x04034b50, 0);
        local.writeUInt16LE(20, 4);
        local.writeUInt16LE(0x0800, 6);
        local.writeUInt16LE(0, 8);
        local.writeUInt16LE(0, 10);
        local.writeUInt16LE(0, 12);
        local.writeUInt32LE(crc, 14);
        local.writeUInt32LE(data.length, 18);
        local.writeUInt32LE(data.length, 22);
        local.writeUInt16LE(nameBuf.length, 26);
        local.writeUInt16LE(0, 28);
        nameBuf.copy(local, 30);
        locals.push(local, data);

        const central = Buffer.alloc(46 + nameBuf.length);
        central.writeUInt32LE(0x02014b50, 0);
        central.writeUInt16LE(20, 4);
        central.writeUInt16LE(20, 6);
        central.writeUInt16LE(0x0800, 8);
        central.writeUInt16LE(0, 10);
        central.writeUInt16LE(0, 12);
        central.writeUInt16LE(0, 14);
        central.writeUInt32LE(crc, 16);
        central.writeUInt32LE(data.length, 20);
        central.writeUInt32LE(data.length, 24);
        central.writeUInt16LE(nameBuf.length, 28);
        central.writeUInt16LE(0, 30);
        central.writeUInt16LE(0, 32);
        central.writeUInt16LE(0, 34);
        central.writeUInt16LE(0, 36);
        central.writeUInt32LE(0, 38);
        central.writeUInt32LE(offset, 42);
        nameBuf.copy(central, 46);
        centrals.push(central);
        offset += local.length + data.length;
    }
    const centralBuf = Buffer.concat(centrals);
    const eocd = Buffer.alloc(22);
    eocd.writeUInt32LE(0x06054b50, 0);
    eocd.writeUInt16LE(0, 4);
    eocd.writeUInt16LE(0, 6);
    eocd.writeUInt16LE(entries.length, 8);
    eocd.writeUInt16LE(entries.length, 10);
    eocd.writeUInt32LE(centralBuf.length, 12);
    eocd.writeUInt32LE(offset, 16);
    eocd.writeUInt16LE(0, 20);
    return Buffer.concat([...locals, centralBuf, eocd]);
}

async function collectFiles(dir, result = []) {
    let items;
    try {
        items = await readdir(dir, { withFileTypes: true });
    } catch {
        return result;
    }
    for (const item of items.sort((a, b) => a.name.localeCompare(b.name))) {
        const full = join(dir, item.name);
        if (item.isDirectory()) {
            await collectFiles(full, result);
        } else if (item.isFile()) {
            result.push(full);
        }
    }
    return result;
}

async function readJsonSafe(path) {
    try {
        return JSON.parse(await readFile(path, "utf8"));
    } catch {
        return null;
    }
}

async function extractRegistries() {
    const skillEffectsDoc = await readJsonSafe(join(packRoot, "skill-effects.json"));
    const itemModelsDoc = await readJsonSafe(join(packRoot, "item-models.json"));
    const guiIconsDoc = await readJsonSafe(join(packRoot, "gui-icons.json"));
    const soundsDoc = await readJsonSafe(join(packRoot, "assets/astralrecord/sounds.json"));

    const keysOf = (doc, listKey) => {
        if (!doc) return [];
        if (Array.isArray(doc)) return doc.map(x => typeof x === "string" ? x : x?.id).filter(Boolean);
        if (listKey && Array.isArray(doc[listKey])) {
            return doc[listKey].map(x => typeof x === "string" ? x : x?.id).filter(Boolean);
        }
        return Object.keys(doc);
    };

    const actionRingIconsDoc = await readJsonSafe(join(packRoot, "hud-metadata/action-ring-icons.json"));
    const actionRingIcons = {};
    if (actionRingIconsDoc && typeof actionRingIconsDoc === "object" && !Array.isArray(actionRingIconsDoc)) {
        for (const [key, val] of Object.entries(actionRingIconsDoc)) {
            if (typeof val === "number" && Number.isInteger(val) && val > 0) {
                actionRingIcons[key] = val;
            }
        }
    }

    return {
        skillEffects: keysOf(skillEffectsDoc, "effects"),
        itemModels: keysOf(itemModelsDoc, "items"),
        guiIcons: keysOf(guiIconsDoc, "icons"),
        sounds: soundsDoc && typeof soundsDoc === "object" ? Object.keys(soundsDoc) : [],
        actionRingIcons
    };
}

async function writeAtomic(targetPath, content) {
    await mkdir(dirname(targetPath), { recursive: true });
    const temp = targetPath + "." + randomUUID() + ".tmp";
    try {
        await writeFile(temp, content);
        await rename(temp, targetPath);
    } finally {
        await rm(temp, { force: true });
    }
}

async function computeSignature() {
    const files = [
        join(packRoot, "pack.mcmeta"),
        join(packRoot, "skill-effects.json"),
        join(packRoot, "item-models.json"),
        join(packRoot, "gui-icons.json"),
        join(packRoot, "hud-metadata/action-ring-icons.json"),
        ...(await collectFiles(join(packRoot, "assets")))
    ];
    const hash = createHash("sha256");
    for (const file of files) {
        try {
            const info = await stat(file);
            hash.update(`${relative(packRoot, file)}:${info.size}:${info.mtimeMs}\n`);
        } catch {
            // optional file
        }
    }
    return { signature: hash.digest("hex"), files };
}

let revision = 0;
let currentZip = { name: "", buffer: Buffer.alloc(0) };

async function rebuildOverlay() {
    const entries = [];
    const mcmetaPath = join(packRoot, "pack.mcmeta");
    entries.push({ name: "pack.mcmeta", data: normalizePackBytes("pack.mcmeta", await readFile(mcmetaPath)) });

    let baseInfo = null;
    let baseFingerprints = null;
    if (diffOnly) {
        baseInfo = await resolveBaseZipInfo();
        if (baseInfo) {
            baseFingerprints = await readZipEntryFingerprints(baseInfo.path);
        }
    }

    const nativeGuiOverrides = await collectNativeGuiOverrideSet();
    const assetFiles = await collectFiles(join(packRoot, "assets"));
    let skipped = 0;
    let excluded = 0;
    for (const file of assetFiles) {
        const rel = relative(packRoot, file).replace(/\\/g, "/");
        if (isExcludedOverlayAsset(rel, nativeGuiOverrides)) {
            excluded++;
            continue;
        }
        const data = normalizePackBytes(rel, await readFile(file));
        if (baseFingerprints) {
            const base = baseFingerprints.get(rel);
            if (base && base.size === data.length && base.crc === crc32(data)) {
                skipped++;
                continue;
            }
        }
        entries.push({ name: rel, data });
    }

    const changedFiles = entries.length - 1;
    const registries = await extractRegistries();
    if (baseFingerprints && changedFiles === 0) {
        currentZip = { name: "", buffer: Buffer.alloc(0) };
        const manifest = {
            schemaVersion: 1,
            overlay: null,
            baseSha1: baseInfo?.sha1 ?? null,
            registries
        };
        await writeAtomic(outputManifest, JSON.stringify(manifest, null, 2) + "\n");
        console.log(
            `[resourcepack-overlay] mode=diff files=0 skipped=${skipped} excluded=${excluded} `
            + `baseSha1=${(baseInfo?.sha1 ?? "").slice(0, 8)} (no overlay needed) -> ${outputManifest}`
        );
        return;
    }

    const zipBuffer = buildStoreZip(entries);
    const sha1 = createHash("sha1").update(zipBuffer).digest("hex");
    let zipName;
    if (publishDir) {
        zipName = await publishOverlayArchive(sha1, zipBuffer);
    } else {
        zipName = `overlay-${sha1}.zip`;
        await mkdir(distDir, { recursive: true });
        await writeAtomic(join(distDir, zipName), zipBuffer);
    }
    currentZip = { name: zipName, buffer: zipBuffer };
    revision++;

    const previousManifest = await readJsonSafe(outputManifest);
    const prevRevision = typeof previousManifest?.overlay?.revision === "number" ? previousManifest.overlay.revision : 0;
    const prevSha1 = typeof previousManifest?.overlay?.sha1 === "string" ? previousManifest.overlay.sha1 : "";
    const effectiveRevision = prevSha1 === sha1 && prevRevision > 0 ? prevRevision : Math.max(revision, prevRevision + 1);
    const overlayId = prevSha1 === sha1 && typeof previousManifest?.overlay?.id === "string"
        ? previousManifest.overlay.id
        : randomUUID();

    const overlayDoc = {
        id: overlayId,
        url: `${publicBase}/${zipName}`,
        sha1,
        revision: effectiveRevision,
        diffOnly: Boolean(baseFingerprints),
        changedFiles,
        skippedFiles: skipped,
        excludedFiles: excluded,
        bytes: zipBuffer.length
    };
    if (baseInfo?.sha1) {
        overlayDoc.baseSha1 = baseInfo.sha1;
    }

    const manifest = {
        schemaVersion: 1,
        overlay: overlayDoc,
        registries
    };
    await writeAtomic(outputManifest, JSON.stringify(manifest, null, 2) + "\n");
    console.log(
        `[resourcepack-overlay] rev=${effectiveRevision} mode=${baseFingerprints ? "diff" : "full"} `
        + `files=${changedFiles} skipped=${skipped} excluded=${excluded} bytes=${zipBuffer.length} `
        + `sha1=${sha1} baseSha1=${(baseInfo?.sha1 ?? "none").slice(0, 8)} -> ${outputManifest}`
    );
}

async function main() {
    await rebuildOverlay();
    if (once) return;

    const server = createServer((req, res) => {
        const reqPath = (req.url ?? "/").split("?")[0].replace(/^\/+/, "");
        if (currentZip.name && reqPath === currentZip.name) {
            res.writeHead(200, {
                "Content-Type": "application/zip",
                "Content-Length": String(currentZip.buffer.length),
                "Cache-Control": "no-store"
            });
            res.end(currentZip.buffer);
            return;
        }
        if (reqPath === "pack-manifest.json") {
            readFile(outputManifest).then(bytes => {
                res.writeHead(200, { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" });
                res.end(bytes);
            }).catch(() => {
                res.writeHead(404);
                res.end("Not found");
            });
            return;
        }
        res.writeHead(404);
        res.end("Not found");
    });

    await new Promise(resolveListen => server.listen(port, host, resolveListen));
    console.log(`[resourcepack-overlay] serving on ${publicBase}/ (Ctrl+C to stop)`);

    let running = true;
    for (const sig of ["SIGINT", "SIGTERM"]) process.once(sig, () => { running = false; server.close(); });

    let lastSig = (await computeSignature()).signature;
    while (running) {
        await delay(500);
        if (!running) break;
        try {
            const { signature } = await computeSignature();
            if (signature !== lastSig) {
                lastSig = signature;
                await rebuildOverlay();
            }
        } catch (err) {
            console.error("[resourcepack-overlay] error:", err.message);
        }
    }
}

main().catch(err => {
    console.error(err);
    process.exitCode = 1;
});
