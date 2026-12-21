"""Shared Anvil (.mca) NBT reader and direct Minestom 26.3 continent terrain scanner.

Supports both legacy Minecraft 1.21 Anvil chunks (Name/Properties/Status/Heightmaps,
`<world>/region`) and Minestom 26.3 / Minecraft 26.x chunks (id/properties/status,
missing Heightmaps, `<world>/dimensions/minecraft/overworld/region`).
"""

from __future__ import annotations

import concurrent.futures
from datetime import datetime, timezone
import gzip
import json
import os
from pathlib import Path
import re
import struct
import zlib


REGION_NAME = re.compile(r"r\.(-?\d+)\.(-?\d+)\.mca$")
OVERWORLD_REGION_RELATIVE = Path("dimensions") / "minecraft" / "overworld" / "region"
LEGACY_REGION_RELATIVE = Path("region")
PAPER_WORLDS_PREFIX = "plugins/astralrecord/worlds/"
U64 = (1 << 64) - 1

AIR_BLOCKS = frozenset({"minecraft:air", "minecraft:cave_air", "minecraft:void_air"})
HAZARD_BLOCKS = frozenset({
    "minecraft:magma_block",
    "minecraft:cactus",
    "minecraft:campfire",
    "minecraft:soul_campfire",
    "minecraft:powder_snow",
})
UNCLEAR_BLOCKS = frozenset({
    "minecraft:powder_snow",
    "minecraft:fire",
    "minecraft:soul_fire",
    "minecraft:sweet_berry_bush",
    "minecraft:cobweb",
    "minecraft:wither_rose",
    "minecraft:nether_portal",
    "minecraft:end_portal",
    "minecraft:end_gateway",
})
TREE_EXACT = frozenset({
    "minecraft:mangrove_roots",
    "minecraft:muddy_mangrove_roots",
    "minecraft:nether_wart_block",
    "minecraft:warped_wart_block",
})
FULL_CHUNK_STATUSES = frozenset({"minecraft:full", "full"})
MAX_CONTINENT_CHUNKS_PER_SIDE = 512  # 8192 blocks

_BLOCK_PROPS_CACHE: dict[str, frozenset[str]] | None = None


def load_block_properties() -> dict[str, frozenset[str]]:
    global _BLOCK_PROPS_CACHE
    if _BLOCK_PROPS_CACHE is None:
        props_path = Path(__file__).resolve().with_name("block_properties.json")
        raw = json.loads(props_path.read_text(encoding="utf-8"))
        _BLOCK_PROPS_CACHE = {
            key: frozenset(raw[key])
            for key in ("air", "liquid", "solid", "occluding", "passable")
        }
    return _BLOCK_PROPS_CACHE


def find_region_dir(world_dir: Path) -> Path:
    """Return the active region directory for a Minestom 26.x or legacy Anvil world."""
    for relative in (OVERWORLD_REGION_RELATIVE, LEGACY_REGION_RELATIVE):
        candidate = world_dir / relative
        if candidate.is_dir():
            return candidate
    raise ValueError(f"World has no region directory: {world_dir}")


def region_relative_path(world_dir: Path) -> Path:
    """Return the relative path from `world_dir` to its active region directory."""
    return find_region_dir(world_dir).relative_to(world_dir)


def resolve_world_dir(server_root: Path, base_world_path: str | None, world_id: str) -> Path:
    """Resolve a world's directory inside a Minestom (or legacy) server root.

    Matches `05_minestom`'s `Worlds.java` mapping: `plugins/AstralRecord/worlds/<rel>`
    maps to `<server_root>/worlds/<rel>`. Rejects paths escaping `server_root`.
    """
    server_resolved = server_root.resolve()
    normalized = (base_world_path or "").replace("\\", "/").strip("/")
    candidates: list[Path] = []
    if normalized.lower().startswith(PAPER_WORLDS_PREFIX):
        relative = normalized[len(PAPER_WORLDS_PREFIX):]
        candidates.append(server_root / "worlds" / Path(*relative.split("/")))
    if normalized:
        candidates.append(server_root / Path(*normalized.split("/")))
    candidates.append(server_root / "worlds" / world_id)

    seen: set[Path] = set()
    for candidate in candidates:
        if ".." in candidate.parts:
            continue
        try:
            resolved = candidate.resolve()
        except OSError:
            continue
        if not resolved.is_relative_to(server_resolved) or resolved == server_resolved:
            continue
        if resolved in seen:
            continue
        seen.add(resolved)
        if resolved.is_dir():
            try:
                find_region_dir(resolved)
                return resolved
            except ValueError:
                continue
    checked = ", ".join(str(path) for path in candidates)
    raise ValueError(f"World '{world_id}' with region data was not found under {server_root} (checked: {checked})")


def _normalize_id(value: str) -> str:
    return value if ":" in value else f"minecraft:{value}"


def is_tree(block_id: str) -> bool:
    return (
        block_id.endswith("_leaves")
        or block_id.endswith("_log")
        or block_id.endswith("_wood")
        or block_id in TREE_EXACT
    )


def supports_feet(block_id: str, occluding: frozenset[str]) -> bool:
    return (
        block_id in occluding
        or block_id.endswith("_slab")
        or block_id.endswith("_stairs")
        or block_id == "minecraft:dirt_path"
        or block_id == "minecraft:farmland"
    )


def is_waterlogged_value(value) -> bool:
    if isinstance(value, str):
        return value.lower() == "true"
    return bool(value)


class NbtReader:
    """Minimal fast NBT reader keeping only chunk tags needed for scanning and rendering."""

    SELECTED_TAGS = frozenset({
        "sections",
        "Y",
        "block_states",
        "biomes",
        "palette",
        "Name",
        "id",
        "Properties",
        "properties",
        "waterlogged",
        "data",
        "Heightmaps",
        "WORLD_SURFACE",
        "yPos",
        "status",
        "Status",
    })

    def __init__(self, data: bytes):
        self.data = memoryview(data)
        self.pos = 0

    def take(self, count: int) -> memoryview:
        end = self.pos + count
        if count < 0 or end > len(self.data):
            raise ValueError("truncated NBT")
        result = self.data[self.pos:end]
        self.pos = end
        return result

    def number(self, fmt: str) -> int:
        size = struct.calcsize(fmt)
        return struct.unpack(fmt, self.take(size))[0]

    def string(self) -> str:
        return self.take(self.number(">H")).tobytes().decode("utf-8")

    def payload(self, kind: int, keep: bool = True):
        if kind == 1:
            value = self.number(">b")
            return value if keep else None
        if kind == 2:
            value = self.number(">h")
            return value if keep else None
        if kind == 3:
            value = self.number(">i")
            return value if keep else None
        if kind == 4:
            value = self.number(">q")
            return value if keep else None
        if kind == 5:
            self.take(4)
            return None
        if kind == 6:
            self.take(8)
            return None
        if kind == 8:
            length = self.number(">H")
            raw = self.take(length)
            return raw.tobytes().decode("utf-8") if keep else None
        if kind == 7:
            count = self.number(">i")
            raw = self.take(count)
            return raw.tobytes() if keep else None
        if kind == 11:
            count = self.number(">i")
            raw = self.take(count * 4)
            return raw.tobytes() if keep else None
        if kind == 12:
            count = self.number(">i")
            raw = self.take(count * 8)
            if not keep:
                return None
            return tuple(value[0] & U64 for value in struct.iter_unpack(">q", raw))
        if kind == 9:
            element = self.number(">B")
            count = self.number(">i")
            if count < 0:
                raise ValueError("negative NBT list size")
            if not keep:
                self.skip_list(element, count)
                return None
            return [self.payload(element, True) for _ in range(count)]
        if kind == 10:
            result = {} if keep else None
            while (child := self.number(">B")) != 0:
                name = self.string()
                selected = keep and name in self.SELECTED_TAGS
                value = self.payload(child, selected)
                if selected:
                    result[name] = value
            return result
        raise ValueError(f"unsupported NBT tag {kind}")

    def skip_list(self, element: int, count: int) -> None:
        if element in (1, 2, 3, 4, 5, 6):
            size = {1: 1, 2: 2, 3: 4, 4: 8, 5: 4, 6: 8}[element]
            self.take(count * size)
            return
        for _ in range(count):
            self.payload(element, False)


def read_chunk_nbt(raw: bytes) -> dict:
    reader = NbtReader(raw)
    if reader.number(">B") != 10:
        raise ValueError("chunk NBT root must be a compound")
    reader.string()
    return reader.payload(10)


def unpack_index(data: tuple[int, ...], index: int, bits: int) -> int:
    per_long = 64 // bits
    return (data[index // per_long] >> ((index % per_long) * bits)) & ((1 << bits) - 1)


def palette_block_entry(entry: dict) -> tuple[str, bool]:
    """Extract `(block_id, waterlogged)` from a MC 1.21 (`Name`/`Properties`) or Minestom 26.3 (`id`/`properties`) entry."""
    raw_name = entry.get("Name") or entry.get("id")
    if not raw_name:
        raise ValueError("block palette entry missing Name/id")
    props = entry.get("Properties") or entry.get("properties")
    waterlogged = is_waterlogged_value(props.get("waterlogged")) if isinstance(props, dict) else False
    return _normalize_id(raw_name), waterlogged


def parse_block_sections(chunk: dict) -> dict[int, tuple[list[tuple[str, bool]], tuple[int, ...], int]]:
    """Return `{section_y: (palette[(name, waterlogged)], data_longs, bits)}` for sections with block states."""
    sections: dict[int, tuple[list[tuple[str, bool]], tuple[int, ...], int]] = {}
    for section in chunk.get("sections", []):
        if "Y" not in section or "block_states" not in section:
            continue
        state = section["block_states"]
        raw_palette = state.get("palette")
        if not raw_palette:
            continue
        palette = [palette_block_entry(item) for item in raw_palette]
        data = state.get("data", ())
        bits = max(4, (len(palette) - 1).bit_length()) if len(palette) > 1 else 0
        sections[section["Y"]] = (palette, data, bits)
    return sections


def parse_biome_sections(chunk: dict) -> dict[int, tuple[list[str], tuple[int, ...], int]]:
    """Return `{section_y: (biome_palette, data_longs, bits)}` for sections with biome data."""
    sections: dict[int, tuple[list[str], tuple[int, ...], int]] = {}
    for section in chunk.get("sections", []):
        if "Y" not in section or "biomes" not in section:
            continue
        biomes = section["biomes"]
        raw_palette = biomes.get("palette")
        if not raw_palette:
            continue
        palette = [_normalize_id(str(item)) for item in raw_palette]
        data = biomes.get("data", ())
        bits = max(1, (len(palette) - 1).bit_length()) if len(palette) > 1 else 0
        sections[section["Y"]] = (palette, data, bits)
    return sections


def get_block_at(
    sections: dict[int, tuple[list[tuple[str, bool]], tuple[int, ...], int]],
    dx: int,
    y: int,
    dz: int,
) -> tuple[str, bool]:
    section = sections.get(y >> 4)
    if section is None:
        return "minecraft:air", False
    palette, data, bits = section
    if not data or bits == 0:
        return palette[0]
    block_index = ((y & 15) << 8) | (dz << 4) | dx
    palette_index = unpack_index(data, block_index, bits)
    if palette_index >= len(palette):
        return "minecraft:air", False
    return palette[palette_index]


def get_biome_at(
    biome_sections: dict[int, tuple[list[str], tuple[int, ...], int]],
    dx: int,
    y: int,
    dz: int,
) -> str | None:
    section = biome_sections.get(y >> 4)
    if section is None:
        return None
    palette, data, bits = section
    if not data or bits == 0:
        return palette[0]
    biome_index = (((y & 15) >> 2) << 4) | ((dz >> 2) << 2) | (dx >> 2)
    palette_index = unpack_index(data, biome_index, bits)
    if palette_index >= len(palette):
        return None
    return palette[palette_index]


def find_top_block(
    sections: dict[int, tuple[list[tuple[str, bool]], tuple[int, ...], int]],
    non_air_section_ys: list[int],
    dx: int,
    dz: int,
    min_world_y: int,
    air_blocks: frozenset[str] = AIR_BLOCKS,
) -> tuple[int, str, bool]:
    """Find the highest non-air block `(top_y, block_id, waterlogged)` in column `(dx, dz)`."""
    col_offset = (dz << 4) | dx
    for sy in non_air_section_ys:
        palette, data, bits = sections[sy]
        base_y = sy << 4
        if not data or bits == 0:
            name, waterlogged = palette[0]
            if name not in air_blocks:
                return base_y + 15, name, waterlogged
            continue
        per_long = 64 // bits
        mask = (1 << bits) - 1
        for local_y in range(15, -1, -1):
            block_index = (local_y << 8) | col_offset
            palette_index = (data[block_index // per_long] >> ((block_index % per_long) * bits)) & mask
            if palette_index < len(palette):
                name, waterlogged = palette[palette_index]
                if name not in air_blocks:
                    return base_y + local_y, name, waterlogged
    return min_world_y, "minecraft:air", False


def read_region_chunks(path: Path):
    match = REGION_NAME.fullmatch(path.name)
    if match is None:
        return
    region_x, region_z = map(int, match.groups())
    with path.open("rb") as source:
        locations = source.read(4096)
        if not locations:
            return
        if len(locations) != 4096:
            raise ValueError(f"Truncated MCA location header ({len(locations)}/4096 bytes): {path}")
        for index in range(1024):
            offset = int.from_bytes(locations[index * 4:index * 4 + 3], "big")
            sectors = locations[index * 4 + 3]
            if not offset or not sectors:
                continue
            chunk_x = region_x * 32 + index % 32
            chunk_z = region_z * 32 + index // 32
            yield chunk_x, chunk_z, source, offset, sectors


def load_chunk(source, offset: int, sectors: int) -> dict:
    source.seek(offset * 4096)
    length = int.from_bytes(source.read(4), "big")
    if length < 2 or length > sectors * 4096 - 4:
        raise ValueError("invalid MCA chunk length")
    compression = source.read(1)
    payload = source.read(length - 1)
    if len(payload) != length - 1:
        raise ValueError("truncated MCA chunk")
    if compression == b"\x02":
        raw = zlib.decompress(payload)
    elif compression == b"\x01":
        raw = gzip.decompress(payload)
    elif compression == b"\x03":
        raw = payload
    else:
        raise ValueError(f"unsupported MCA compression: {compression!r}")
    return read_chunk_nbt(raw)


def _most_common(counts: dict[str, int]) -> str | None:
    if not counts:
        return None
    return max(counts.items(), key=lambda item: item[1])[0]


def scan_chunk_cell(cx: int, cz: int, chunk: dict, props: dict[str, frozenset[str]]) -> dict:
    """Compute a schemaVersion 2 continent cell dict for one Anvil chunk."""
    x = cx * 16
    z = cz * 16
    status = chunk.get("status") or chunk.get("Status") or ""
    if status not in FULL_CHUNK_STATUSES:
        return {"x": x, "z": z, "status": "failed", "reason": "chunk_not_generated"}

    sections = parse_block_sections(chunk)
    if not sections:
        return {"x": x, "z": z, "status": "failed", "reason": "chunk_not_generated"}
    biome_sections = parse_biome_sections(chunk)

    air_blocks = props["air"]
    liquid_blocks = props["liquid"]
    solid_blocks = props["solid"]
    occluding_blocks = props["occluding"]
    passable_blocks = props["passable"]

    min_section_y = min(sections)
    max_section_y = max(sections)
    y_pos = chunk.get("yPos")
    min_world_y = (y_pos if isinstance(y_pos, int) else min_section_y) * 16
    max_world_y = max((max_section_y + 1) * 16, 320)

    non_air_section_ys = sorted(
        (
            sy
            for sy, (palette, _, _) in sections.items()
            if any(name not in air_blocks for name, _ in palette)
        ),
        reverse=True,
    )

    surfaces: dict[str, int] = {}
    grounds: dict[str, int] = {}
    biomes: dict[str, int] = {}
    safe: list[tuple[int, int, int]] = []
    water_count = 0
    tree_count = 0

    for dz in range(16):
        block_z = z + dz
        for dx in range(16):
            block_x = x + dx
            top_y, top_name, _ = find_top_block(sections, non_air_section_ys, dx, dz, min_world_y, air_blocks)
            surfaces[top_name] = surfaces.get(top_name, 0) + 1
            biome = get_biome_at(biome_sections, dx, top_y, dz)
            if biome is not None:
                biomes[biome] = biomes.get(biome, 0) + 1
            if top_name in liquid_blocks or top_name == "minecraft:water":
                water_count += 1
            if is_tree(top_name):
                tree_count += 1

            floor = max(min_world_y, top_y - 32)
            for y in range(top_y, floor - 1, -1):
                g_name, _ = get_block_at(sections, dx, y, dz)
                if g_name not in solid_blocks or is_tree(g_name):
                    continue
                grounds[g_name] = grounds.get(g_name, 0) + 1
                feet_y = y + 1
                if (
                    supports_feet(g_name, occluding_blocks)
                    and g_name not in HAZARD_BLOCKS
                    and feet_y + 1 < max_world_y
                ):
                    feet_name, feet_wl = get_block_at(sections, dx, feet_y, dz)
                    if (
                        feet_name in passable_blocks
                        and feet_name not in liquid_blocks
                        and not feet_wl
                        and feet_name not in UNCLEAR_BLOCKS
                    ):
                        head_name, head_wl = get_block_at(sections, dx, feet_y + 1, dz)
                        if (
                            head_name in passable_blocks
                            and head_name not in liquid_blocks
                            and not head_wl
                            and head_name not in UNCLEAR_BLOCKS
                        ):
                            safe.append((block_x, feet_y, block_z))
                break

    candidate = None
    min_y = None
    max_y = None
    if safe:
        elevations = sorted(item[1] for item in safe)
        median = elevations[len(elevations) // 2]
        candidate = min(
            safe,
            key=lambda item: (abs(item[1] - median), abs(item[0] - (x + 8)) + abs(item[2] - (z + 8))),
        )
        min_y = elevations[0]
        max_y = elevations[-1]

    return {
        "x": x,
        "z": z,
        "y": candidate[1] if candidate else None,
        "surface": _most_common(surfaces),
        "ground": _most_common(grounds),
        "biome": _most_common(biomes),
        "safeCount": len(safe),
        "waterCount": water_count,
        "treeCount": tree_count,
        "minY": min_y,
        "maxY": max_y,
        "candidateX": candidate[0] if candidate else None,
        "candidateZ": candidate[2] if candidate else None,
        "candidateY": candidate[1] if candidate else None,
        "groundCounts": grounds,
        "biomeCounts": biomes,
        "status": "ok",
    }


def _scan_region_file(path_str: str) -> dict[tuple[int, int], dict]:
    path = Path(path_str)
    props = load_block_properties()
    results: dict[tuple[int, int], dict] = {}
    for cx, cz, source, offset, sectors in read_region_chunks(path):
        try:
            chunk = load_chunk(source, offset, sectors)
            results[(cx, cz)] = scan_chunk_cell(cx, cz, chunk, props)
        except (OSError, ValueError, IndexError, KeyError, TypeError, zlib.error):
            results[(cx, cz)] = {"x": cx * 16, "z": cz * 16, "status": "failed", "reason": "chunk_load_failed"}
    return results


def scan_world(world_dir: Path, world_id: str, output_path: Path, *, workers: int | None = None) -> dict:
    """Scan all allocated chunks in `world_dir` and atomically write schemaVersion 2 `continent-terrain.json`."""
    region_dir = find_region_dir(world_dir)
    mca_files = sorted(path for path in region_dir.iterdir() if path.is_file() and REGION_NAME.fullmatch(path.name))

    allocated: set[tuple[int, int]] = set()
    active_files: list[Path] = []
    for mca in mca_files:
        match = REGION_NAME.fullmatch(mca.name)
        assert match is not None
        region_x, region_z = map(int, match.groups())
        with mca.open("rb") as source:
            header = source.read(4096)
        if not header:
            continue
        if len(header) != 4096:
            raise ValueError(f"Truncated MCA location header ({len(header)}/4096 bytes): {mca}")
        file_has_chunks = False
        for index in range(1024):
            offset = int.from_bytes(header[index * 4:index * 4 + 3], "big")
            sectors = header[index * 4 + 3]
            if offset and sectors:
                allocated.add((region_x * 32 + index % 32, region_z * 32 + index // 32))
                file_has_chunks = True
        if file_has_chunks:
            active_files.append(mca)

    if not allocated:
        raise ValueError(f"No allocated MCA chunks: {region_dir}")

    min_cx = min(cx for cx, _ in allocated)
    max_cx = max(cx for cx, _ in allocated)
    min_cz = min(cz for _, cz in allocated)
    max_cz = max(cz for _, cz in allocated)
    width_chunks = max_cx - min_cx + 1
    height_chunks = max_cz - min_cz + 1
    if width_chunks > MAX_CONTINENT_CHUNKS_PER_SIDE or height_chunks > MAX_CONTINENT_CHUNKS_PER_SIDE:
        raise ValueError("Continent bounds exceed 8192 blocks")

    scanned: dict[tuple[int, int], dict] = {}
    max_workers = workers if workers is not None else min(os.cpu_count() or 1, 8, len(active_files))
    if max_workers > 1 and len(active_files) > 1:
        with concurrent.futures.ProcessPoolExecutor(max_workers=max_workers) as pool:
            for chunk_map in pool.map(_scan_region_file, (str(path) for path in active_files)):
                scanned.update(chunk_map)
    else:
        for path in active_files:
            scanned.update(_scan_region_file(str(path)))

    cells: list[dict] = []
    ok_cells = 0
    absent_cells = 0
    failed_cells = 0
    for cz in range(min_cz, max_cz + 1):
        for cx in range(min_cx, max_cx + 1):
            if (cx, cz) not in allocated:
                cells.append({"x": cx * 16, "z": cz * 16, "status": "absent", "reason": "chunk_not_allocated"})
                absent_cells += 1
            else:
                cell = scanned.get((cx, cz))
                if cell is None:
                    cell = {"x": cx * 16, "z": cz * 16, "status": "failed", "reason": "chunk_load_failed"}
                cells.append(cell)
                if cell["status"] == "ok":
                    ok_cells += 1
                else:
                    failed_cells += 1

    terrain = {
        "schemaVersion": 2,
        "world": world_id,
        "minX": min_cx * 16,
        "minZ": min_cz * 16,
        "width": width_chunks * 16,
        "height": height_chunks * 16,
        "cellSize": 16,
        "capturedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "allocatedChunks": len(allocated),
        "totalChunks": width_chunks * height_chunks,
        "connectivity": "not_evaluated",
        "outsideBoundsStatus": "outside",
        "cells": cells,
    }

    output_path.parent.mkdir(parents=True, exist_ok=True)
    partial = output_path.with_name(output_path.name + ".part")
    partial.write_text(json.dumps(terrain, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    os.replace(partial, output_path)
    print(
        f"Terrain scan complete: {output_path}; ok cells={ok_cells}; absent cells={absent_cells}; failed cells={failed_cells}",
        flush=True,
    )
    return terrain
