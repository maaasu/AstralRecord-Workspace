"""Minimal core tests for Minestom 26.3 Anvil map scanning, rendering, and publishing."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

import anvil
import refresh_world_map
import terrain_detail


def _nbt_str(value: str) -> bytes:
    raw = value.encode("utf-8")
    return struct.pack(">H", len(raw)) + raw


def _nbt_tag(kind: int, name: str, payload: bytes) -> bytes:
    return struct.pack(">B", kind) + _nbt_str(name) + payload


def _nbt_compound(fields: list[bytes]) -> bytes:
    return b"".join(fields) + b"\x00"


def _nbt_list(element_kind: int, items: list[bytes]) -> bytes:
    return struct.pack(">Bi", element_kind, len(items)) + b"".join(items)


def _pack_longs(indices: list[int], bits: int) -> bytes:
    per_long = 64 // bits
    longs = []
    for start in range(0, len(indices), per_long):
        value = 0
        for slot, entry in enumerate(indices[start:start + per_long]):
            value |= (entry & ((1 << bits) - 1)) << (slot * bits)
        longs.append(struct.pack(">Q", value))
    return struct.pack(">i", len(longs)) + b"".join(longs)


def _make_minestom_chunk_nbt(*, status: str = "minecraft:full", block_id: str = "minecraft:grass_block") -> bytes:
    """Build a Minestom 26.3 DV 5023 chunk NBT (id/properties, lowercase status, no Heightmaps)."""
    # Palette: 0 = air, 1 = block_id. Place block_id at localY=4 across all 16x16 columns (world Y=68).
    palette_items = [
        _nbt_compound([_nbt_tag(8, "id", _nbt_str("minecraft:air"))]),
        _nbt_compound([
            _nbt_tag(8, "id", _nbt_str(block_id)),
            _nbt_tag(10, "properties", _nbt_compound([_nbt_tag(8, "waterlogged", _nbt_str("false"))])),
        ]),
    ]
    block_indices = [0] * 4096
    for z in range(16):
        for x in range(16):
            block_indices[4 * 256 + z * 16 + x] = 1
    block_states = _nbt_compound([
        _nbt_tag(9, "palette", _nbt_list(10, palette_items)),
        _nbt_tag(12, "data", _pack_longs(block_indices, 4)),
    ])
    biomes = _nbt_compound([
        _nbt_tag(9, "palette", _nbt_list(8, [_nbt_str("minecraft:plains")])),
    ])
    section = _nbt_compound([
        _nbt_tag(1, "Y", struct.pack(">b", 4)),
        _nbt_tag(10, "block_states", block_states),
        _nbt_tag(10, "biomes", biomes),
    ])
    root = _nbt_compound([
        _nbt_tag(8, "status", _nbt_str(status)),
        _nbt_tag(3, "yPos", struct.pack(">i", -4)),
        _nbt_tag(9, "sections", _nbt_list(10, [section])),
    ])
    return _nbt_tag(10, "", root)


def _write_mca(path: Path, chunks: dict[tuple[int, int], bytes]) -> None:
    locations = bytearray(4096)
    timestamps = bytearray(4096)
    body = bytearray()
    sector_offset = 2
    for (local_x, local_z), nbt in chunks.items():
        compressed = zlib.compress(nbt)
        entry = struct.pack(">IB", len(compressed) + 1, 2) + compressed
        sectors = (len(entry) + 4095) // 4096
        padded = entry + b"\x00" * (sectors * 4096 - len(entry))
        index = local_z * 32 + local_x
        locations[index * 4:index * 4 + 3] = sector_offset.to_bytes(3, "big")
        locations[index * 4 + 3] = sectors
        body.extend(padded)
        sector_offset += sectors
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(bytes(locations) + bytes(timestamps) + bytes(body))


class MinestomWorldMapTests(unittest.TestCase):
    def test_resolve_world_dir_maps_paper_prefix_and_dimensions_region(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            server = Path(tmp) / "10_Dev"
            region = server / "worlds" / "overworld" / "arneria_island" / "dimensions" / "minecraft" / "overworld" / "region"
            region.mkdir(parents=True)
            resolved = anvil.resolve_world_dir(server, "plugins/AstralRecord/worlds/overworld/arneria_island", "arneria_island")
            self.assertEqual(resolved, server / "worlds" / "overworld" / "arneria_island")
            self.assertEqual(anvil.find_region_dir(resolved), region)

    def test_capture_scan_render_and_publish_minestom_dv5023_world(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            filebase = root / "40_filebase"
            (filebase / "60.features.world").mkdir(parents=True)
            (filebase / "60.features.world" / "v1.test_island.yml").write_text(
                "schemaVersion: 1\n"
                "id: test_island\n"
                "displayName: \"テスト島\"\n"
                "baseWorldPath: \"plugins/AstralRecord/worlds/overworld/test_island\"\n"
                "spawnLocation:\n"
                "  x: 8.5\n"
                "  y: 69.0\n"
                "  z: 8.5\n",
                encoding="utf-8",
            )
            server = root / "10_Dev"
            mca_path = server / "worlds" / "overworld" / "test_island" / "dimensions" / "minecraft" / "overworld" / "region" / "r.0.0.mca"
            _write_mca(mca_path, {
                (0, 0): _make_minestom_chunk_nbt(status="minecraft:full"),
                (1, 0): _make_minestom_chunk_nbt(status="minecraft:features"),
            })
            (server / "worlds" / "overworld" / "test_island" / "level.dat").write_bytes(b"stub")

            snapshot = root / "snapshots" / "run1"
            cache = root / "cache"
            refresh_world_map.capture(argparse.Namespace(
                world_id="test_island", filebase=filebase, snapshot_root=snapshot,
                dev_server=server, source_world=None,
            ))
            refresh_world_map.publish(argparse.Namespace(
                world_id="test_island", filebase=filebase, snapshot_root=snapshot,
                cache_root=cache, workers=1, policy=None, terrain_only=True,
            ))

            world_cache = cache / "worlds" / "test_island"
            revision = (world_cache / "current.txt").read_text(encoding="ascii").strip()
            rev_dir = world_cache / revision
            manifest = json.loads((rev_dir / "manifest.json").read_text(encoding="utf-8"))
            cells = json.loads((rev_dir / "cells.json").read_text(encoding="utf-8"))["cells"]
            self.assertEqual(manifest["worldId"], "test_island")
            self.assertEqual(manifest["mode"], "terrain-only")
            self.assertEqual([c["status"] for c in cells], ["ok", "failed"])
            self.assertEqual(cells[0]["safeCount"], 256)
            self.assertEqual(cells[0]["candidateY"], 69)
            self.assertTrue((rev_dir / "terrain-detail.png").is_file())
            detail = json.loads((rev_dir / "terrain-detail.json").read_text(encoding="utf-8"))
            self.assertEqual((detail["width"], detail["height"]), (32, 16))

    def test_truncated_mca_header_raises(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            world = Path(tmp) / "broken"
            mca = world / "region" / "r.0.0.mca"
            mca.parent.mkdir(parents=True)
            mca.write_bytes(b"\x00" * 128)
            with self.assertRaisesRegex(ValueError, "Truncated MCA location header"):
                anvil.scan_world(world, "broken", Path(tmp) / "out.json", workers=1)


if __name__ == "__main__":
    unittest.main()
