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
const publicBase = String(args.get("--public-base") ?? `http://${host}:${port}`).replace(/\/$/, "");
const outputManifest = args.get("--manifest") ? resolve(String(args.get("--manifest"))) : manifestPath;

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

    return {
        skillEffects: keysOf(skillEffectsDoc, "effects"),
        itemModels: keysOf(itemModelsDoc, "items"),
        guiIcons: keysOf(guiIconsDoc, "icons"),
        sounds: soundsDoc && typeof soundsDoc === "object" ? Object.keys(soundsDoc) : []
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
    entries.push({ name: "pack.mcmeta", data: await readFile(mcmetaPath) });
    const assetFiles = await collectFiles(join(packRoot, "assets"));
    for (const file of assetFiles) {
        entries.push({
            name: relative(packRoot, file).replace(/\\/g, "/"),
            data: await readFile(file)
        });
    }
    const zipBuffer = buildStoreZip(entries);
    const sha1 = createHash("sha1").update(zipBuffer).digest("hex");
    const zipName = `overlay-${sha1}.zip`;
    await mkdir(distDir, { recursive: true });
    await writeAtomic(join(distDir, zipName), zipBuffer);
    currentZip = { name: zipName, buffer: zipBuffer };
    revision++;

    const manifest = {
        schemaVersion: 1,
        overlay: {
            id: randomUUID(),
            url: `${publicBase}/${zipName}`,
            sha1,
            revision
        },
        registries: await extractRegistries()
    };
    await writeAtomic(outputManifest, JSON.stringify(manifest, null, 2) + "\n");
    console.log(`[resourcepack-overlay] rev=${revision} files=${entries.length} sha1=${sha1} -> ${outputManifest}`);
}

async function main() {
    await rebuildOverlay();
    if (once) return;

    const server = createServer((req, res) => {
        const reqPath = (req.url ?? "/").split("?")[0].replace(/^\/+/, "");
        if (reqPath === currentZip.name) {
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
