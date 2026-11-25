"""Capture a stopped Dev world and publish a map from its isolated snapshot."""

import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import tempfile
import time
from pathlib import Path

from continent import ContinentPlanner, REASONS, _atomic_json, load_world_master, planning_terrain_cell, validate_terrain

TOOL_ROOT = Path(__file__).resolve().parent
DEFAULT_FILEBASE = TOOL_ROOT.parents[1] / "40_filebase"
ERIVA_WORLD = "eriva_supercontinent"
BOUNDS_FIELDS = ("minX", "minZ", "width", "height", "cellSize")
TERRAIN_FILENAME = "continent-terrain.json"
SCAN_ERROR_FILENAME = "terrain-scan-error.txt"
SCAN_SHUTDOWN_GRACE_SECONDS = 5
SCAN_POLL_SECONDS = 1
SCAN_LOG_LIMIT = 64 * 1024
SCANNER_LOG_ERROR = re.compile(
    r"^\[[^\]\r\n]+\] \[[^\]\r\n]+/ERROR\]: \[RegionTerrainScanner\] "
    r"((?:Terrain scanner could not start|Terrain scan aborted; existing output retained"
    r"|Terrain scan failed at chunk -?\d+,-?\d+): [^\r\n]+)",
    re.MULTILINE,
)
PLAN_RADII = {32, 48, 64}
MAX_MANIFEST_BYTES = 1024 * 1024


def world_id_arg(value: str) -> str:
    if not re.fullmatch(r"[a-z0-9_]+", value) or re.fullmatch(r"con|prn|aux|nul|com[0-9]|lpt[0-9]", value):
        raise argparse.ArgumentTypeError("World ID must be a lowercase Filebase identifier")
    return value


def capture(args: argparse.Namespace) -> None:
    world, _ = load_world_master(args.filebase, args.world_id)
    server = args.dev_server.absolute()
    source = server / (args.source_world if args.source_world is not None else world["baseWorldPath"])
    if not (source / "region").is_dir():
        raise ValueError(f"World has no region directory: {source}")
    powershell = shutil.which("pwsh")
    if not powershell:
        raise ValueError("PowerShell 7 (pwsh) is required for capture")
    subprocess.run(
        [powershell, "-NoProfile", "-File", str(TOOL_ROOT / "prepare-server.ps1"),
         "-SourceServer", str(server), "-SourceWorld", str(source), "-ServerRoot", str(args.snapshot_root.absolute()),
         "-ScannerJar", str(args.scanner_jar.resolve(strict=True)), "-WorldName", args.world_id,
         "-Port", str(args.port), "-Continent"],
        check=True,
    )
    print("Snapshot captured. Dev can restart now.", flush=True)


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def unlinked_stat(path: Path, *, missing_ok: bool = False) -> os.stat_result | None:
    try:
        info = path.lstat()
    except FileNotFoundError:
        if missing_ok:
            return None
        raise
    if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise ValueError(f"Linked path is not supported: {path}")
    return info


def require_unlinked_snapshot(snapshot: Path) -> None:
    for ancestor in reversed(snapshot.parents):
        unlinked_stat(ancestor)
    pending = [snapshot]
    while pending:
        path = pending.pop()
        info = unlinked_stat(path)
        if stat.S_ISDIR(info.st_mode):
            pending.extend(path.iterdir())


def snapshot_source_server(receipt: dict) -> Path:
    if receipt.get("sourceServer"):
        return Path(receipt["sourceServer"]).resolve()
    source_world = Path(receipt["sourceWorld"])
    # Older preparation receipts recorded only the plugin's world path.
    for parent in source_world.parents:
        if parent.name.lower() == "astralrecord" and parent.parent.name.lower() == "plugins":
            return parent.parent.parent.resolve()
        if (parent / "eula.txt").is_file():
            return parent.resolve()
    raise ValueError("Cannot identify the source server from this legacy receipt; capture a new snapshot")


def scan_log_start(log: Path) -> tuple[os.stat_result, bytes | None] | None:
    if unlinked_stat(log.parent, missing_ok=True) is None:
        return None
    original = unlinked_stat(log, missing_ok=True)
    if original is None or not stat.S_ISREG(original.st_mode):
        return None
    try:
        with log.open("rb") as stream:
            info = os.fstat(stream.fileno())
            stream.seek(max(0, info.st_size - 64))
            return info, stream.read(64)
    except (FileNotFoundError, PermissionError):
        # Purpur can rotate the log while the process is starting.
        return original, None


def legacy_scan_failure(log: Path, previous_log: tuple[os.stat_result, bytes | None] | None) -> str | None:
    if unlinked_stat(log.parent, missing_ok=True) is None:
        return None
    current = unlinked_stat(log, missing_ok=True)
    if current is None or not stat.S_ISREG(current.st_mode):
        return None
    try:
        with log.open("rb") as stream:
            info = os.fstat(stream.fileno())
            start = 0
            if previous_log and os.path.samestat(previous_log[0], info) and info.st_size >= previous_log[0].st_size:
                previous_info, previous_tail = previous_log
                start = previous_info.st_size
                if previous_tail:
                    stream.seek(start - len(previous_tail))
                    if stream.read(len(previous_tail)) != previous_tail:
                        start = 0
            stream.seek(max(start, info.st_size - SCAN_LOG_LIMIT))
            text = stream.read(SCAN_LOG_LIMIT).decode("utf-8", errors="replace")
    except (FileNotFoundError, PermissionError):
        return None
    match = SCANNER_LOG_ERROR.search(text)
    return match[1] if match else None


def scanner_reported_failure(marker: Path) -> str | None:
    info = unlinked_stat(marker, missing_ok=True)
    if info is None:
        return None
    if not stat.S_ISREG(info.st_mode):
        raise ValueError(f"解析エラーの記録が通常ファイルではありません。{marker}")
    try:
        with marker.open("rb") as stream:
            message = stream.read(4096).decode("utf-8-sig", errors="replace").strip()
    except FileNotFoundError:
        return None
    except PermissionError:
        message = ""
    return message or "地形スキャナーが異常を報告しました"


def run_isolated_scan(snapshot: Path, terrain: Path, java: str, timeout: int) -> None:
    marker = terrain.with_name(SCAN_ERROR_FILENAME)
    if unlinked_stat(marker, missing_ok=True) is not None:
        marker.unlink()
    log = snapshot / "logs" / "latest.log"
    previous_log = scan_log_start(log)
    deadline = time.monotonic() + timeout
    failure = None
    command = [java, "-Xms1G", "-Xmx3G", "-Dterminal.jline=false", "-Dterminal.ansi=false",
               "-jar", "server.jar", "nogui"]
    with subprocess.Popen(command, cwd=snapshot, stdin=subprocess.DEVNULL) as process:
        try:
            while process.poll() is None:
                failure = scanner_reported_failure(marker) or legacy_scan_failure(log, previous_log)
                if failure:
                    try:
                        process.wait(timeout=min(SCAN_SHUTDOWN_GRACE_SECONDS, max(0, deadline - time.monotonic())))
                    except subprocess.TimeoutExpired:
                        pass
                    break
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise ValueError(f"地形解析が制限時間（{timeout}秒）を超えました。{log} を確認してください。")
                try:
                    process.wait(timeout=min(SCAN_POLL_SECONDS, remaining))
                except subprocess.TimeoutExpired:
                    continue
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
        exit_code = process.returncode

    failure = scanner_reported_failure(marker) or legacy_scan_failure(log, previous_log) or failure
    if failure:
        failure = " ".join(failure.splitlines())[:4096]
        header = re.search(r"Truncated MCA location header(?: \((\d+/\d+) bytes\))?: (.+)", failure)
        if header:
            read_size = f"（{header[1]} バイト）" if header[1] else ""
            failure = f"MCA リージョンファイルのヘッダーが途中で途切れています{read_size}。対象ファイルは {header[2]} です"
        raise ValueError(f"地形解析に失敗しました。{failure}。詳細は {log} を確認してください。")
    if exit_code != 0:
        raise ValueError(f"隔離解析サーバーが終了コード {exit_code} で停止しました。{log} を確認してください。")
    if not terrain.is_file():
        raise ValueError(f"隔離解析サーバーが地形データを出力せずに停止しました。{log} を確認してください。")


def completed_scan(snapshot: Path, world: Path, receipt: dict, java: str, timeout: int) -> Path:
    terrain = snapshot / "analysis" / TERRAIN_FILENAME
    lock = terrain.with_name(".scan.lock")
    if lock.exists():
        raise ValueError(f"Scan in progress or interrupted: {lock}")
    if terrain.is_file():
        return terrain
    if receipt.get("scanMode") != "continent":
        raise ValueError("Snapshot needs a completed continent scan or a new capture")
    scanner = snapshot / "plugins" / "region-terrain-scanner.jar"
    if sha256(scanner) != receipt["scannerSha256"].lower():
        raise ValueError("Scanner JAR does not match the capture receipt")
    properties = (snapshot / "server.properties").read_text(encoding="utf-8").splitlines()
    if "server-ip=127.0.0.1" not in properties or f"level-name={world.name}" not in properties:
        raise ValueError("Expected loopback configuration for the copied world")
    java_executable = shutil.which(java)
    if not java_executable:
        raise ValueError("Java 21 is required for scanning; set --java to the executable")
    try:
        with lock.open("x", encoding="ascii") as stream:
            stream.write(f"{os.getpid()}\n")
    except FileExistsError:
        raise ValueError(f"Scan in progress or interrupted: {lock}") from None
    can_unlock = True
    try:
        if not terrain.is_file():
            try:
                run_isolated_scan(snapshot, terrain, java_executable, timeout)
            except BaseException:
                # This run started without an output. It may have written the final
                # pathname before failing, and a later run must not reuse that file.
                try:
                    terrain.unlink(missing_ok=True)
                except OSError as error:
                    can_unlock = False
                    raise ValueError(f"失敗した解析の未公開データを削除できません。{lock} は保持しました。{terrain}") from error
                raise
        return terrain
    finally:
        if can_unlock:
            lock.unlink()


def export_terrain(output: Path, terrain: dict, world: dict, fingerprint: str, revision: str) -> dict:
    identity = {"schemaVersion": 2, "worldId": world["id"],
                "terrainFingerprint": fingerprint, "exportRevision": revision}
    reasons = {"terrain_only": "地形計測済み", "absent": REASONS["absent"], "failed": REASONS["failed"]}
    cells = []
    for source in terrain["cells"]:
        cell = planning_terrain_cell(source)
        reason = "terrain_only" if cell["status"] == "ok" else cell["status"]
        cell.update(regionId="", targetLevel=None, reasonCode=reason, reason=reasons[reason])
        cells.append(cell)
    _atomic_json(output / "cells.json", {**identity, "cells": cells})
    _atomic_json(output / "regions.json", {**identity, "regions": []})
    manifest = {
        **identity, "mode": "terrain-only", "previewOnly": True, "worldName": world["displayName"],
        "capturedAt": terrain["capturedAt"], "spawn": {key: world["spawnLocation"][key] for key in ("x", "y", "z")},
        "bounds": {key: terrain[key] for key in BOUNDS_FIELDS}, "cellCount": len(cells),
        "files": {"cells": "cells.json", "regions": "regions.json", "proposals": {}},
        "radiusOptions": [], "reasons": reasons, "progressionPolicy": {},
        "limitations": ["保存済みチャンクの地表を表示します。未生成・計測失敗区画は地形情報がありません。"],
    }
    _atomic_json(output / "manifest.json", manifest)
    return manifest


def publish_revision(output: Path, destination: Path, revision: str) -> None:
    if (output / "manifest.json").stat().st_size > MAX_MANIFEST_BYTES:
        raise ValueError("Exported manifest exceeds the editor's 1 MiB limit")
    final = destination / revision
    try:
        if unlinked_stat(final, missing_ok=True) is None:
            output.rename(final)
    except OSError:
        info = unlinked_stat(final, missing_ok=True)
        if info is None or not stat.S_ISDIR(info.st_mode):
            raise
    if output.exists():
        entries = {entry.name: entry for entry in final.iterdir()}
        if ({entry.name for entry in output.iterdir()} != entries.keys() or
                any(not stat.S_ISREG(unlinked_stat(entry).st_mode) or sha256(entry) != sha256(output / name)
                    for name, entry in entries.items())):
            raise ValueError(f"Existing revision does not match generated files: {final}") from None

    pointer = destination / "current.txt"
    with tempfile.NamedTemporaryFile(mode="w", encoding="ascii", newline="\n",
                                     dir=destination, prefix=".current-", delete=False) as stream:
        pending = Path(stream.name)
        stream.write(revision + "\n")
    try:
        # On Windows an in-progress reader can briefly prevent replacement.
        for attempt in range(10):
            try:
                os.replace(pending, pointer)
                break
            except PermissionError:
                if attempt == 9:
                    raise
                time.sleep(0.05)
    finally:
        pending.unlink(missing_ok=True)


def publish(args: argparse.Namespace) -> None:
    from terrain_detail import render

    world, world_hash = load_world_master(args.filebase, args.world_id)
    snapshot = args.snapshot_root.absolute()
    require_unlinked_snapshot(snapshot)
    snapshot = snapshot.resolve(strict=True)
    if (snapshot / ".capture.lock").exists():
        raise ValueError("Snapshot capture is still in progress or was interrupted")
    copied_world = snapshot / args.world_id
    receipt = json.loads((snapshot / "analysis" / "snapshot-receipt.json").read_text(encoding="utf-8-sig"))
    source = snapshot_source_server(receipt)
    if (snapshot.is_relative_to(source) or source.is_relative_to(snapshot) or
            Path(receipt["targetWorld"]) != copied_world or not copied_world.is_dir()):
        raise ValueError("Snapshot receipt does not identify this isolated copy")

    destination = args.cache_root.resolve() / "worlds" / args.world_id
    unlinked_stat(destination.parent, missing_ok=True)
    unlinked_stat(destination, missing_ok=True)
    if destination.is_relative_to(snapshot) or destination.is_relative_to(source):
        raise ValueError("Cache must be separate from the source and snapshot servers")
    policy = args.policy
    if policy is None and args.world_id == ERIVA_WORLD and not args.terrain_only:
        policy = TOOL_ROOT / "policies" / "eriva-westroad.json"

    terrain_path = completed_scan(snapshot, copied_world, receipt, args.java, args.scan_timeout_seconds)
    planner = ContinentPlanner(terrain_path, args.filebase, policy) if policy else None
    if planner:
        radii = planner.policy.get("radii")
        if (not isinstance(radii, list) or not radii or
                any(type(radius) is not int or radius not in PLAN_RADII for radius in radii) or
                len(set(radii)) != len(radii)):
            raise ValueError("A proposal policy must select distinct radii from 32, 48 and 64 metres")
        terrain, fingerprint = planner.terrain, planner.terrain_fingerprint
    else:
        raw = terrain_path.read_bytes()
        terrain, fingerprint = json.loads(raw), hashlib.sha256(raw).hexdigest()
        del raw
    if (terrain.get("schemaVersion") != 2 or terrain.get("world") != args.world_id or
            not isinstance(terrain.get("capturedAt"), str) or not terrain["capturedAt"]):
        raise ValueError("Expected a completed schema 2 scan for the selected world")
    if planner is None:
        validate_terrain(terrain)
    if not any(cell["status"] == "ok" for cell in terrain["cells"]):
        raise ValueError("Scan contains no measured cells")

    destination.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".pending-", dir=destination) as temporary:
        output = Path(temporary) / "export"
        detail = render(copied_world, terrain_path, output, require_rendered_chunks=True)
        if detail["terrainFingerprint"] != fingerprint:
            raise ValueError("Terrain changed while rendering the map")
        if (output / "terrain-detail.png").stat().st_size > 128 * 1024 * 1024:
            raise ValueError("Rendered map exceeds the editor's 128 MiB image limit")
        plan_revision = planner.export_revision if planner else world_hash + sha256(TOOL_ROOT / "continent.py")
        revision = hashlib.sha256(
            (sha256(Path(__file__)) + fingerprint + detail["imageSha256"] + plan_revision).encode("ascii")
        ).hexdigest()
        if planner:
            planner.export_revision = revision
            manifest = planner.export(output)
        else:
            manifest = export_terrain(output, terrain, world, fingerprint, revision)
        publish_revision(output, destination, revision)
    print(f"Published {manifest['worldId']} {manifest['exportRevision']} to {destination}", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    capture_parser = commands.add_parser("capture", help="copy an offline Dev world under its exclusive lock")
    publish_parser = commands.add_parser("publish", help="scan the copy, render and publish its map")
    for command in (capture_parser, publish_parser):
        command.add_argument("--world-id", type=world_id_arg, required=True)
        command.add_argument("--filebase", type=Path, default=DEFAULT_FILEBASE)
        command.add_argument("--snapshot-root", type=Path, required=True)
    capture_parser.add_argument("--dev-server", type=Path, required=True)
    capture_parser.add_argument("--source-world", type=Path, help="override baseWorldPath within --dev-server")
    capture_parser.add_argument("--scanner-jar", type=Path, required=True)
    capture_parser.add_argument("--port", type=int, default=25579)
    publish_parser.add_argument("--cache-root", type=Path, required=True)
    publish_parser.add_argument("--java", default="java")
    publish_parser.add_argument("--scan-timeout-seconds", type=int, default=3600)
    policy_args = publish_parser.add_mutually_exclusive_group()
    policy_args.add_argument("--policy", type=Path, help="override the spawner proposal policy")
    policy_args.add_argument("--terrain-only", action="store_true", help="publish without spawner proposals")
    args = parser.parse_args()
    try:
        (capture if args.command == "capture" else publish)(args)
    except subprocess.CalledProcessError as error:
        parser.exit(1, f"World map {args.command} failed with exit code {error.returncode}. See the output above.\n")
    except (ImportError, OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f"地図を更新できませんでした。{error}\n")


if __name__ == "__main__":
    main()
