"""Render a read-only, one-block-per-pixel surface map from copied Anvil regions."""

from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import zlib

import numpy as np
from PIL import Image

from anvil import (
    AIR_BLOCKS,
    find_region_dir,
    find_top_block,
    load_chunk,
    parse_block_sections,
    read_region_chunks,
    unpack_index,
)


def color(block: str) -> tuple[int, int, int]:
    name = block.removeprefix("minecraft:")
    if name in ("water", "bubble_column") or name.endswith("_water"):
        return (50, 104, 174)
    if name in ("lava", "magma_block"):
        return (230, 103, 35)
    if name in ("grass_block", "short_grass", "tall_grass", "fern", "large_fern", "moss_block"):
        return (105, 155, 78)
    if "leaves" in name or name in ("vine", "azalea", "flowering_azalea"):
        return (60, 118, 55) if "spruce" not in name else (62, 103, 73)
    if name in ("snow", "snow_block", "powder_snow") or name.endswith("_ice") or name in ("ice", "packed_ice", "blue_ice"):
        return (219, 229, 227)
    if name in ("sand", "sandstone", "smooth_sandstone", "cut_sandstone"):
        return (217, 203, 146)
    if name in ("red_sand", "red_sandstone"):
        return (184, 103, 64)
    if name in ("dirt", "coarse_dirt", "rooted_dirt", "farmland", "mud"):
        return (131, 102, 72)
    if name in ("dirt_path", "gravel"):
        return (151, 139, 106)
    if name in ("stone", "andesite", "tuff", "calcite", "cobblestone") or "stone" in name or name in ("deepslate", "bedrock"):
        return (131, 132, 130)
    if "log" in name or "wood" in name or "planks" in name:
        return (118, 91, 61)
    if name in ("clay",):
        return (157, 166, 172)
    if name in ("netherrack", "crimson_nylium"):
        return (141, 74, 67)
    if "terracotta" in name:
        return (172, 119, 91)
    if name in ("air", "cave_air", "void_air"):
        return (0, 0, 0)
    return (139, 137, 122)


def render_chunk(chunk: dict, rgba: np.ndarray, heights: np.ndarray, x0: int, z0: int):
    sections = parse_block_sections(chunk)
    if not sections:
        raise ValueError("no block sections")
    bottom = chunk.get("yPos", min(sections)) * 16
    heightmap = chunk.get("Heightmaps", {}).get("WORLD_SURFACE")
    bits = None
    if heightmap:
        possible_bits = [candidate for candidate in range(1, 17) if math.ceil(256 / (64 // candidate)) == len(heightmap)]
        if len(possible_bits) == 1:
            bits = possible_bits[0]

    palette_colors = {sy: [color(name) for name, _ in palette] for sy, (palette, _, _) in sections.items()}

    if heightmap and bits is not None:
        for z in range(16):
            for x in range(16):
                index = z * 16 + x
                y = bottom + unpack_index(heightmap, index, bits) - 1
                section_y = y >> 4
                if section_y not in sections:
                    continue
                palette, data, section_bits = sections[section_y]
                block_index = ((y & 15) << 8) | (z << 4) | x
                palette_index = unpack_index(data, block_index, section_bits) if (data and section_bits) else 0
                if palette_index >= len(palette) or palette[palette_index][0] in AIR_BLOCKS:
                    continue
                rgb = palette_colors[section_y][palette_index]
                rgba[z0 + z, x0 + x] = (*rgb, 255)
                heights[z0 + z, x0 + x] = y
        return

    # Minestom 26.3 chunks omit Heightmaps; derive surface top-down directly from sections.
    non_air_section_ys = sorted(
        (
            sy
            for sy, (palette, _, _) in sections.items()
            if any(name not in AIR_BLOCKS for name, _ in palette)
        ),
        reverse=True,
    )
    for z in range(16):
        for x in range(16):
            y, name, _ = find_top_block(sections, non_air_section_ys, x, z, bottom, AIR_BLOCKS)
            if name in AIR_BLOCKS:
                continue
            rgba[z0 + z, x0 + x] = (*color(name), 255)
            heights[z0 + z, x0 + x] = y


def render(world: Path, terrain: Path, output: Path, *, require_rendered_chunks: bool = False) -> dict:
    raw = terrain.read_bytes()
    fingerprint = hashlib.sha256(raw).hexdigest()
    source = json.loads(raw)
    min_x, min_z = source["minX"], source["minZ"]
    width, height = source["width"], source["height"]
    if source.get("cellSize") != 16 or min_x % 16 or min_z % 16 or width % 16 or height % 16 or not 0 < width <= 8192 or not 0 < height <= 8192:
        raise ValueError("terrain bounds must be chunk-aligned and at most 8192 blocks per dimension")
    if world.name != source.get("world"):
        raise ValueError("world folder does not match terrain.world")
    ok = {(cell["x"] // 16, cell["z"] // 16) for cell in source["cells"] if cell["status"] == "ok"}
    rgba = np.zeros((height, width, 4), dtype=np.uint8)
    heights = np.zeros((height, width), dtype=np.int16)
    rendered = 0
    failures = []
    region_dir = find_region_dir(world)
    for region in sorted(region_dir.glob("r.*.*.mca")):
        for cx, cz, stream, offset, sectors in read_region_chunks(region):
            if (cx, cz) not in ok:
                continue
            x0, z0 = cx * 16 - min_x, cz * 16 - min_z
            if x0 < 0 or z0 < 0 or x0 + 16 > width or z0 + 16 > height:
                continue
            try:
                render_chunk(load_chunk(stream, offset, sectors), rgba, heights, x0, z0)
                rendered += 1
            except (OSError, ValueError, IndexError, KeyError, TypeError, zlib.error) as error:
                rgba[z0:z0 + 16, x0:x0 + 16] = 0
                heights[z0:z0 + 16, x0:x0 + 16] = 0
                failures.append(f"{cx},{cz}: {error}")
            if rendered % 10000 == 0 and rendered:
                print(f"rendered {rendered} chunks", flush=True)
    if require_rendered_chunks and not rendered:
        raise ValueError("No measured chunk could be rendered from the copied world")
    # Use a north-west light source; normalize slopes while preserving material color.
    valid = rgba[:, :, 3] != 0
    north = np.empty_like(heights)
    west = np.empty_like(heights)
    north[0] = heights[0]
    north[1:] = heights[:-1]
    west[:, 0] = heights[:, 0]
    west[:, 1:] = heights[:, :-1]
    north[~np.vstack((valid[0:1], valid[:-1]))] = heights[~np.vstack((valid[0:1], valid[:-1]))]
    west[~np.hstack((valid[:, 0:1], valid[:, :-1]))] = heights[~np.hstack((valid[:, 0:1], valid[:, :-1]))]
    slope = np.clip((heights.astype(np.int32) - north.astype(np.int32)) + (heights.astype(np.int32) - west.astype(np.int32)), -8, 8)
    shade = (1.0 + slope * 0.035).astype(np.float32)
    rgba[:, :, :3] = np.clip(rgba[:, :, :3].astype(np.float32) * shade[:, :, None], 0, 255).astype(np.uint8)
    rgba[~valid] = 0
    output.mkdir(parents=True, exist_ok=True)
    image = output / "terrain-detail.png"
    pending_image = output / "terrain-detail.png.part"
    Image.fromarray(rgba).save(pending_image, format="PNG", optimize=True)
    pending_image.replace(image)
    with image.open("rb") as image_stream:
        image_sha256 = hashlib.file_digest(image_stream, "sha256").hexdigest()
    metadata = {"schemaVersion": 1, "terrainFingerprint": fingerprint, "minX": min_x, "minZ": min_z,
                "width": width, "height": height, "blocksPerPixel": 1, "image": image.name,
                "imageSha256": image_sha256}
    pending_metadata = output / "terrain-detail.json.part"
    pending_metadata.write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    pending_metadata.replace(output / "terrain-detail.json")
    print(f"rendered chunks: {rendered}; failed chunks: {len(failures)}; unrendered known chunks: {len(ok) - rendered}")
    for failure in failures[:20]:
        print(f"warning: {failure}")
    return metadata


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--world", type=Path, required=True, help="copied read-only world directory")
    parser.add_argument("--terrain", type=Path, required=True, help="completed continent-terrain.json")
    parser.add_argument("--output", type=Path, required=True, help="output directory")
    args = parser.parse_args()
    render(args.world, args.terrain, args.output)


if __name__ == "__main__":
    main()
