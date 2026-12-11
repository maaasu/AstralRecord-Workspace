"""Generate the Java skill tree overview static tiles and lightweight dynamic overlay models.

The 4x4 static tiles bake all locked nodes and edges from
40_filebase/35.features.skilltree/structures/astral.json into 16 horizontal ItemDisplay quads
covering [-64, +64] around the root node (32x32 blocks per tile, 16 px/block).
The 5 dynamic overlay models provide unshaded fullbright flat quads for unlocked/available states.
"""

import argparse
import json
import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
WORKSPACE = ROOT.parent
SKILLTREE_DIR = WORKSPACE / "40_filebase/35.features.skilltree"
STRUCTURE_FILE = SKILLTREE_DIR / "structures/astral.json"
NODES_DIR = SKILLTREE_DIR / "nodes"

ITEMS = ROOT / "assets/astralrecord/items"
MODELS = ROOT / "assets/astralrecord/models/item"
ITEM_TEXTURES = ROOT / "assets/astralrecord/textures/item"

GRID = 4
TILE_BLOCKS = 32
PX_PER_BLOCK = 16
TILE_PX = TILE_BLOCKS * PX_PER_BLOCK  # 512
CANVAS_PX = GRID * TILE_PX  # 2048
HALF_SPAN = (GRID * TILE_BLOCKS) / 2.0  # 64.0

# Static base palette (calm astral backdrop so unlocked/available overlays pop clearly)
EDGE_LOCKED = (112, 86, 108, 175)
NODE_LOCKED_FILL = (38, 44, 62, 215)
NODE_LOCKED_RIM = (132, 144, 176, 230)
NODE_SKILL_FILL = (88, 70, 28, 225)
NODE_SKILL_RIM = (232, 196, 84, 245)
NODE_ROOT_RIM = (210, 170, 255, 255)

OVERLAY_NAMES = (
    "skilltree_edge_unlocked",
    "skilltree_edge_connected",
    "skilltree_node_unlocked",
    "skilltree_node_available",
    "skilltree_node_skill",
)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="compare the generated assets with the files on disk")
    args = parser.parse_args()
    outputs = generate()
    if args.check:
        stale = [path for path, data in outputs.items() if not same(path, data)]
        for path in stale:
            print(f"stale: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        if stale:
            return 1
        print(f"skilltree overview assets: {len(outputs)} files up to date")
    else:
        for path, data in outputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            if isinstance(data, Image.Image):
                data.save(path, optimize=True)
            else:
                path.write_text(data, encoding="utf-8")
        print(f"generated {len(outputs)} skilltree overview assets")
    return 0


def load_skilltree():
    structure = json.loads(STRUCTURE_FILE.read_text(encoding="utf-8"))
    root_id = str(structure["rootNodeId"])
    positions = {}
    for entry in structure["nodes"]:
        positions[str(entry["nodeId"])] = (float(entry["x"]), float(entry["z"]))

    edges = []
    for entry in structure["edges"]:
        a, b = str(entry["sourceNodeId"]), str(entry["targetNodeId"])
        if a in positions and b in positions and positions[a] != positions[b]:
            edges.append((a, b))

    skill_nodes = set()
    for node_file in NODES_DIR.glob("*.json"):
        data = json.loads(node_file.read_text(encoding="utf-8"))
        effects = data.get("effects") or []
        if any(isinstance(ef, dict) and ef.get("type") == "skill" for ef in effects):
            skill_nodes.add(str(data["nodeId"]))

    return root_id, positions, edges, skill_nodes


def world_to_canvas(x: float, z: float, root_x: float, root_z: float) -> tuple[float, float]:
    return (x - root_x + HALF_SPAN) * PX_PER_BLOCK, (z - root_z + HALF_SPAN) * PX_PER_BLOCK


def render_static_canvas(root_id, positions, edges, skill_nodes) -> Image.Image:
    canvas = Image.new("RGBA", (CANVAS_PX, CANVAS_PX), (0, 0, 0, 0))
    draw = ImageDraw.Draw(canvas, "RGBA")
    root_x, root_z = positions.get(root_id, (0.0, 0.0))

    for a, b in edges:
        pa = world_to_canvas(*positions[a], root_x, root_z)
        pb = world_to_canvas(*positions[b], root_x, root_z)
        draw.line((pa, pb), fill=EDGE_LOCKED, width=2)

    for nid, (x, z) in positions.items():
        cx, cy = world_to_canvas(x, z, root_x, root_z)
        if nid == root_id:
            r = 8
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_SKILL_FILL, outline=NODE_ROOT_RIM, width=2)
        elif nid in skill_nodes:
            r = 6
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_SKILL_FILL, outline=NODE_SKILL_RIM, width=2)
        else:
            r = 4
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_LOCKED_FILL, outline=NODE_LOCKED_RIM, width=1)

    return canvas


def beam_texture(core_rgb, glow_rgb) -> Image.Image:
    """Horizontal beam along X (U axis), centered on Z (V axis)."""
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(32):
        dist = abs(y - 15.5) / 15.5
        if dist <= 0.30:
            colour = (*core_rgb, 255)
        elif dist <= 0.65:
            t = (dist - 0.30) / 0.35
            alpha = round(235 * (1.0 - t * 0.55))
            colour = (*glow_rgb, alpha)
        elif dist <= 1.0:
            t = (dist - 0.65) / 0.35
            alpha = round(105 * (1.0 - t))
            colour = (*glow_rgb, alpha)
        else:
            colour = (0, 0, 0, 0)
        for x in range(32):
            pixels[x, y] = colour
    return image


def ring_texture(core_rgb, glow_rgb) -> Image.Image:
    """Crisp circular halo for unlocked/available/skill node overlays."""
    size = 32
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            dx = (x + 0.5) / size * 2.0 - 1.0
            dy = (y + 0.5) / size * 2.0 - 1.0
            r = math.hypot(dx, dy)
            if r > 1.0:
                continue
            if 0.62 <= r <= 0.86:
                pixels[x, y] = (*core_rgb, 250)
            elif r > 0.86:
                t = (r - 0.86) / 0.14
                pixels[x, y] = (*glow_rgb, round(220 * (1.0 - t)))
            elif r >= 0.42:
                t = (0.62 - r) / 0.20
                pixels[x, y] = (*glow_rgb, round(170 * (1.0 - t * 0.55)))
            else:
                pixels[x, y] = (*glow_rgb, 80)
    return image


def flat_model(name: str) -> dict:
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [{
            "from": [0, 7.99, 0],
            "to": [16, 8.01, 16],
            "shade": False,
            "light_emission": 15,
            "faces": {"up": face, "down": face},
        }],
    }


def register_flat_asset(outputs: dict, name: str, image: Image.Image) -> None:
    outputs[ITEM_TEXTURES / f"{name}.png"] = image
    outputs[MODELS / f"{name}.json"] = json.dumps(flat_model(name), indent=2) + "\n"
    outputs[ITEMS / f"{name}.json"] = json.dumps(
        {"model": {"type": "minecraft:model", "model": f"astralrecord:item/{name}"}}, indent=2
    ) + "\n"


def generate() -> dict:
    outputs = {}
    root_id, positions, edges, skill_nodes = load_skilltree()
    canvas = render_static_canvas(root_id, positions, edges, skill_nodes)

    for tz in range(GRID):
        for tx in range(GRID):
            tile = canvas.crop((tx * TILE_PX, tz * TILE_PX, (tx + 1) * TILE_PX, (tz + 1) * TILE_PX))
            register_flat_asset(outputs, f"skilltree_tile_{tx}_{tz}", tile)

    register_flat_asset(outputs, "skilltree_edge_unlocked", beam_texture((165, 255, 185), (72, 235, 118)))
    register_flat_asset(outputs, "skilltree_edge_connected", beam_texture((150, 220, 255), (70, 168, 255)))
    register_flat_asset(outputs, "skilltree_node_unlocked", ring_texture((145, 255, 168), (65, 228, 112)))
    register_flat_asset(outputs, "skilltree_node_available", ring_texture((135, 212, 255), (68, 165, 255)))
    register_flat_asset(outputs, "skilltree_node_skill", ring_texture((255, 236, 125), (242, 185, 55)))

    return outputs


def same(path: Path, data) -> bool:
    if not path.is_file():
        return False
    if isinstance(data, Image.Image):
        with Image.open(path) as current:
            return current.size == data.size and current.convert("RGBA").tobytes() == data.convert("RGBA").tobytes()
    return path.read_text(encoding="utf-8") == data


if __name__ == "__main__":
    sys.exit(main())
