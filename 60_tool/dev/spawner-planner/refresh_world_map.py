"""Capture a stopped Minestom Dev world and publish a map from its isolated snapshot."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import tempfile
import time

from anvil import REGION_NAME, find_region_dir, region_relative_path, resolve_world_dir, scan_world
from continent import ContinentPlanner, REASONS, _atomic_json, load_world_master, planning_terrain_cell, validate_terrain

TOOL_ROOT = Path(__file__).resolve().parent
DEFAULT_FILEBASE = TOOL_ROOT.parents[2] / "40_filebase"
ERIVA_WORLD = "eriva_supercontinent"
BOUNDS_FIELDS = ("minX", "minZ", "width", "height", "cellSize")
TERRAIN_FILENAME = "continent-terrain.json"
PLAN_RADII = {32, 48, 64}
MAX_MANIFEST_BYTES = 1024 * 1024


def world_id_arg(value: str) -> str:
    if not re.fullmatch(r"[a-z0-9_]+", value) or re.fullmatch(r"con|prn|aux|nul|com[0-9]|lpt[0-9]", value):
        raise argparse.ArgumentTypeError("World ID must be a lowercase Filebase identifier")
    return value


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


def require_unlinked_ancestors(path: Path) -> None:
    for ancestor in reversed(path.parents):
        unlinked_stat(ancestor, missing_ok=True)
    unlinked_stat(path, missing_ok=True)


def require_unlinked_tree(root: Path) -> None:
    require_unlinked_ancestors(root)
    pending = [root]
    while pending:
        path = pending.pop()
        info = unlinked_stat(path)
        if stat.S_ISDIR(info.st_mode):
            pending.extend(path.iterdir())


def capture(args: argparse.Namespace) -> None:
    world, _ = load_world_master(args.filebase, args.world_id)
    server = args.dev_server.absolute()
    require_unlinked_ancestors(server)
    if args.source_world is not None:
        source = (server / args.source_world) if not args.source_world.is_absolute() else args.source_world
    else:
        source = resolve_world_dir(server, world.get("baseWorldPath"), args.world_id)
    source = source.absolute()
    require_unlinked_ancestors(source)
    server_resolved = server.resolve(strict=True)
    source_resolved = source.resolve(strict=True)
    if not source_resolved.is_relative_to(server_resolved):
        raise ValueError(f"Source world must be inside --dev-server: {source_resolved}")

    region_dir = find_region_dir(source_resolved)
    rel_region = region_relative_path(source_resolved)
    require_unlinked_tree(region_dir)

    snapshot = args.snapshot_root.absolute()
    require_unlinked_ancestors(snapshot)
    if snapshot.is_relative_to(server_resolved) or server_resolved.is_relative_to(snapshot):
        raise ValueError("Source and snapshot directories must be separate")
    if snapshot.exists():
        existing = [entry for entry in snapshot.iterdir() if entry.name != ".venv"]
        if existing:
            raise ValueError(f"Snapshot target must be empty: {snapshot}")
    else:
        snapshot.mkdir(parents=True, exist_ok=True)

    capture_lock = snapshot / ".capture.lock"
    try:
        with capture_lock.open("x", encoding="ascii") as stream:
            stream.write(f"{os.getpid()}\n")
    except FileExistsError:
        raise ValueError(f"Snapshot capture already in progress: {capture_lock}") from None

    try:
        world_target = snapshot / args.world_id
        region_target = world_target / rel_region
        region_target.mkdir(parents=True, exist_ok=True)

        level_dat = source_resolved / "level.dat"
        level_sha256 = None
        if level_dat.is_file():
            unlinked_stat(level_dat)
            shutil.copy2(level_dat, world_target / "level.dat")
            level_sha256 = sha256(world_target / "level.dat")

        copied_mca = 0
        for entry in sorted(region_dir.iterdir()):
            if not entry.is_file() or not REGION_NAME.fullmatch(entry.name):
                continue
            unlinked_stat(entry)
            shutil.copy2(entry, region_target / entry.name)
            copied_mca += 1
        if copied_mca == 0:
            raise ValueError(f"No .mca region files found in {region_dir}")

        analysis_dir = snapshot / "analysis"
        analysis_dir.mkdir(parents=True, exist_ok=True)
        receipt = {
            "schemaVersion": 2,
            "sourceServer": str(server_resolved),
            "sourceWorld": str(source_resolved),
            "targetWorld": str(world_target.resolve()),
            "regionRelativePath": rel_region.as_posix(),
            "scanMode": "continent",
            "copiedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
            "copiedMcaFiles": copied_mca,
            "sourceLevelSha256": level_sha256,
        }
        _atomic_json(analysis_dir / "snapshot-receipt.json", receipt)
    finally:
        capture_lock.unlink(missing_ok=True)

    print(f"Snapshot captured ({copied_mca} MCA files). Dev can restart now.", flush=True)


def snapshot_source_server(receipt: dict) -> Path:
    if receipt.get("sourceServer"):
        return Path(receipt["sourceServer"]).resolve()
    source_world = Path(receipt["sourceWorld"])
    for parent in source_world.parents:
        if parent.name.lower() == "worlds":
            return parent.parent.resolve()
        if parent.name.lower() == "astralrecord" and parent.parent.name.lower() == "plugins":
            return parent.parent.parent.resolve()
    raise ValueError("Cannot identify the source server from this snapshot receipt; capture a new snapshot")


def completed_scan(snapshot: Path, world_dir: Path, world_id: str, receipt: dict, workers: int | None) -> Path:
    terrain = snapshot / "analysis" / TERRAIN_FILENAME
    lock = terrain.with_name(".scan.lock")
    if lock.exists():
        raise ValueError(f"Scan in progress or interrupted: {lock}")
    if terrain.is_file():
        return terrain
    if receipt.get("scanMode") != "continent":
        raise ValueError("Snapshot needs a completed continent scan or a new capture")
    try:
        with lock.open("x", encoding="ascii") as stream:
            stream.write(f"{os.getpid()}\n")
    except FileExistsError:
        raise ValueError(f"Scan in progress or interrupted: {lock}") from None

    can_unlock = True
    try:
        if not terrain.is_file():
            try:
                scan_world(world_dir, world_id, terrain, workers=workers)
            except BaseException:
                try:
                    terrain.unlink(missing_ok=True)
                except OSError as error:
                    can_unlock = False
                    raise ValueError(f"失敗した解析の未公開データを削除できません。{lock} は保持しました。{terrain}") from error
                raise
        return terrain
    finally:
        if can_unlock:
            lock.unlink(missing_ok=True)


def export_terrain(output: Path, terrain: dict, world: dict, fingerprint: str, revision: str) -> dict:
    identity = {
        "schemaVersion": 2,
        "worldId": world["id"],
        "terrainFingerprint": fingerprint,
        "exportRevision": revision,
    }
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
        **identity,
        "mode": "terrain-only",
        "previewOnly": True,
        "worldName": world["displayName"],
        "capturedAt": terrain["capturedAt"],
        "spawn": {key: world["spawnLocation"][key] for key in ("x", "y", "z")},
        "bounds": {key: terrain[key] for key in BOUNDS_FIELDS},
        "cellCount": len(cells),
        "files": {"cells": "cells.json", "regions": "regions.json", "proposals": {}},
        "radiusOptions": [],
        "reasons": reasons,
        "progressionPolicy": {},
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
    require_unlinked_tree(snapshot)
    snapshot = snapshot.resolve(strict=True)
    if (snapshot / ".capture.lock").exists():
        raise ValueError("Snapshot capture is still in progress or was interrupted")
    copied_world = snapshot / args.world_id
    receipt = json.loads((snapshot / "analysis" / "snapshot-receipt.json").read_text(encoding="utf-8-sig"))
    source = snapshot_source_server(receipt)
    if (snapshot.is_relative_to(source) or source.is_relative_to(snapshot) or
            Path(receipt["targetWorld"]) != copied_world or not copied_world.is_dir()):
        raise ValueError("Snapshot receipt does not identify this isolated copy")

    cache_world_raw = args.cache_root.absolute() / "worlds" / args.world_id
    require_unlinked_ancestors(cache_world_raw)
    destination = args.cache_root.resolve() / "worlds" / args.world_id
    if destination.is_relative_to(snapshot) or destination.is_relative_to(source):
        raise ValueError("Cache must be separate from the source and snapshot servers")
    policy = args.policy
    if policy is None and args.world_id == ERIVA_WORLD and not args.terrain_only:
        policy = TOOL_ROOT / "policies" / "eriva-westroad.json"

    terrain_path = completed_scan(snapshot, copied_world, args.world_id, receipt, args.workers)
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
    capture_parser = commands.add_parser("capture", help="copy an offline Dev world's Anvil region files")
    publish_parser = commands.add_parser("publish", help="scan the copy, render and publish its map")
    for command in (capture_parser, publish_parser):
        command.add_argument("--world-id", type=world_id_arg, required=True)
        command.add_argument("--filebase", type=Path, default=DEFAULT_FILEBASE)
        command.add_argument("--snapshot-root", type=Path, required=True)
    capture_parser.add_argument("--dev-server", type=Path, required=True)
    capture_parser.add_argument("--source-world", type=Path, help="override world directory within --dev-server")
    publish_parser.add_argument("--cache-root", type=Path, required=True)
    publish_parser.add_argument("--workers", type=int, help="parallel worker processes for MCA scanning")
    policy_args = publish_parser.add_mutually_exclusive_group()
    policy_args.add_argument("--policy", type=Path, help="override the spawner proposal policy")
    policy_args.add_argument("--terrain-only", action="store_true", help="publish without spawner proposals")
    args = parser.parse_args()
    try:
        (capture if args.command == "capture" else publish)(args)
    except (ImportError, OSError, ValueError, KeyError) as error:
        message = str(error)
        header = re.search(r"Truncated MCA location header(?: \((\d+/\d+) bytes\))?: (.+)", message)
        if header:
            read_size = f"（{header[1]} バイト）" if header[1] else ""
            message = f"MCA リージョンファイルのヘッダーが途中で途切れています{read_size}。対象ファイルは {header[2]} です"
        parser.exit(1, f"地図を更新できませんでした。{message}\n")


if __name__ == "__main__":
    main()
