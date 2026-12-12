"""Generate class-filtered Java skill tree static tiles and 3D luminous overlay models.

Reads:
  - 40_filebase/35.features.skilltree/structures/astral.json
  - 40_filebase/35.features.skilltree/nodes/*.json
  - 40_filebase/20.features.class/*.yml

Generates:
  - Class-filtered 4x4 static base tiles (skipping empty tiles) + skilltree-class-tiles.json
  - 3D luminous animated edge models (3D core tube + vertical/horizontal glow ribbons)
  - 3D luminous animated node pedestal models (ground glowing ring + crossed rising light curtains)
"""

import argparse
import json
import math
import re
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
WORKSPACE = ROOT.parent
SKILLTREE_DIR = WORKSPACE / "40_filebase/35.features.skilltree"
STRUCTURE_FILE = SKILLTREE_DIR / "structures/astral.json"
NODES_DIR = SKILLTREE_DIR / "nodes"
CLASSES_DIR = WORKSPACE / "40_filebase/20.features.class"

ITEMS = ROOT / "assets/astralrecord/items"
MODELS = ROOT / "assets/astralrecord/models/item"
ITEM_TEXTURES = ROOT / "assets/astralrecord/textures/item"
MANIFEST_OUT = ROOT / "skilltree-class-tiles.json"

GRID = 4
TILE_BLOCKS = 32
PX_PER_BLOCK = 16
TILE_PX = TILE_BLOCKS * PX_PER_BLOCK  # 512
CANVAS_PX = GRID * TILE_PX  # 2048
HALF_SPAN = (GRID * TILE_BLOCKS) / 2.0  # 64.0

# Static base palette (calm astral lines/sockets so 3D luminous overlays shine cleanly)
EDGE_LOCKED = (118, 130, 166, 200)
NODE_LOCKED_FILL = (28, 34, 54, 235)
NODE_LOCKED_RIM = (145, 162, 204, 245)
NODE_SKILL_FILL = (74, 56, 20, 240)
NODE_SKILL_RIM = (242, 206, 92, 255)
NODE_ROOT_RIM = (216, 178, 255, 255)

PULSE_FRAMES = (0.78, 0.90, 1.00, 0.90)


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


def load_class_ancestors() -> dict[str, set[str]]:
    """Parse 40_filebase/20.features.class/*.yml to resolve ancestor class IDs for each class."""
    parents: dict[str, set[str]] = {}
    for yml_file in sorted(CLASSES_DIR.glob("*.yml")):
        text = yml_file.read_text(encoding="utf-8")
        m_id = re.search(r"(?m)^id:\s*([A-Za-z0-9_]+)\s*$", text)
        if not m_id:
            continue
        cid = m_id.group(1).lower()
        p_set: set[str] = set()
        in_unlock = False
        for line in text.splitlines():
            if re.match(r"^unlockClassLevel\s*:", line):
                in_unlock = True
                continue
            if in_unlock:
                if line and not line[0].isspace():
                    in_unlock = False
                    continue
                m_cls = re.search(r"class:\s*([A-Za-z0-9_]+)", line)
                if m_cls:
                    p_set.add(m_cls.group(1).lower())
        parents[cid] = p_set

    resolved: dict[str, set[str]] = {}
    for cid in sorted(parents.keys()):
        allowed = {cid}
        stack = list(parents[cid])
        while stack:
            cur = stack.pop()
            if cur not in allowed:
                allowed.add(cur)
                stack.extend(parents.get(cur, ()))
        resolved[cid] = allowed
    return resolved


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
    node_classes: dict[str, str | None] = {}
    for node_file in NODES_DIR.glob("*.json"):
        data = json.loads(node_file.read_text(encoding="utf-8"))
        nid = str(data["nodeId"])
        effects = data.get("effects") or []
        if any(isinstance(ef, dict) and ef.get("type") == "skill" for ef in effects):
            skill_nodes.add(nid)
        uc = data.get("unlockCondition")
        req_cls = uc.get("classId").lower() if isinstance(uc, dict) and isinstance(uc.get("classId"), str) else None
        node_classes[nid] = req_cls

    return root_id, positions, edges, skill_nodes, node_classes


def world_to_canvas(x: float, z: float, root_x: float, root_z: float) -> tuple[float, float]:
    return (x - root_x + HALF_SPAN) * PX_PER_BLOCK, (z - root_z + HALF_SPAN) * PX_PER_BLOCK


def render_static_canvas(root_id, positions, edges, skill_nodes, visible_ids: set[str]) -> Image.Image:
    canvas = Image.new("RGBA", (CANVAS_PX, CANVAS_PX), (0, 0, 0, 0))
    draw = ImageDraw.Draw(canvas, "RGBA")
    root_x, root_z = positions.get(root_id, (0.0, 0.0))

    for a, b in edges:
        if a not in visible_ids or b not in visible_ids:
            continue
        pa = world_to_canvas(*positions[a], root_x, root_z)
        pb = world_to_canvas(*positions[b], root_x, root_z)
        draw.line((pa, pb), fill=EDGE_LOCKED, width=2)

    for nid in sorted(visible_ids):
        if nid not in positions:
            continue
        x, z = positions[nid]
        cx, cy = world_to_canvas(x, z, root_x, root_z)
        if nid == root_id:
            r = 8
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_SKILL_FILL, outline=NODE_ROOT_RIM, width=2)
        elif nid in skill_nodes:
            r = 7
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_SKILL_FILL, outline=NODE_SKILL_RIM, width=2)
        else:
            r = 5
            draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=NODE_LOCKED_FILL, outline=NODE_LOCKED_RIM, width=1)

    return canvas


def animated_sheet(frames: list[Image.Image]) -> Image.Image:
    sheet = Image.new("RGBA", (frames[0].width, frames[0].height * len(frames)))
    for i, frame in enumerate(frames):
        sheet.paste(frame, (0, i * frame.height))
    return sheet


def beam_core_frame(core_rgb, highlight_rgb, phase: float) -> Image.Image:
    """Scrolling luminous energy wave along the 3D core fiber."""
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    pixels = image.load()
    for x in range(32):
        wave = 0.5 + 0.5 * math.sin(2.0 * math.pi * (x / 32.0 - phase))
        r = round(core_rgb[0] + (highlight_rgb[0] - core_rgb[0]) * wave)
        g = round(core_rgb[1] + (highlight_rgb[1] - core_rgb[1]) * wave)
        b = round(core_rgb[2] + (highlight_rgb[2] - core_rgb[2]) * wave)
        for y in range(32):
            pixels[x, y] = (r, g, b, 255)
    return image


def beam_glow_frame(core_rgb, glow_rgb, phase: float, pulse: float) -> Image.Image:
    """Soft volumetric light ribbon fading out perpendicularly from the core."""
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(32):
        dist = abs(y - 15.5) / 15.5
        if dist >= 1.0:
            continue
        falloff = (1.0 - dist) ** 1.8
        for x in range(32):
            wave = 0.82 + 0.18 * math.sin(2.0 * math.pi * (x / 32.0 - phase))
            if dist <= 0.24:
                colour = (*core_rgb, round(235 * pulse * wave))
            else:
                colour = (*glow_rgb, round(185 * falloff * pulse * wave))
            pixels[x, y] = colour
    return image


def ring_frame(core_rgb, glow_rgb, fill_rgb, pulse: float) -> Image.Image:
    """Crisp circular glowing socket matching static base geometry."""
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
            if 0.64 <= r <= 0.84:
                pixels[x, y] = (*core_rgb, round(255 * pulse))
            elif r > 0.84:
                t = (r - 0.84) / 0.16
                pixels[x, y] = (*glow_rgb, round(195 * (1.0 - t) * pulse))
            else:
                pixels[x, y] = (*fill_rgb, round(200 * pulse))
    return image


def aura_pillar_frame(core_rgb, glow_rgb, pulse: float) -> Image.Image:
    """Soft vertical rising light curtain (bright at base y=31, fades cleanly to 0 at top y=0)."""
    size = 32
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(size):
        # y=31 is base (bottom of element), y=0 is top
        v = y / 31.0  # 0 at top, 1 at base
        v_fade = v ** 2.1
        for x in range(size):
            u = abs((x + 0.5) / size * 2.0 - 1.0)
            if u >= 1.0:
                continue
            h_fade = (1.0 - u) ** 1.4
            alpha = round(175 * v_fade * h_fade * pulse)
            if alpha <= 0:
                continue
            mix = v * (1.0 - u)
            r = round(glow_rgb[0] + (core_rgb[0] - glow_rgb[0]) * mix)
            g = round(glow_rgb[1] + (core_rgb[1] - glow_rgb[1]) * mix)
            b = round(glow_rgb[2] + (core_rgb[2] - glow_rgb[2]) * mix)
            pixels[x, y] = (r, g, b, alpha)
    return image


def flat_tile_model(name: str) -> dict:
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


def beam_3d_model(core_name: str, glow_name: str) -> dict:
    """3D luminous light beam: central 3D glowing fiber + vertical & horizontal light ribbons."""
    core_face = {"uv": [0, 0, 16, 16], "texture": "#core"}
    glow_face = {"uv": [0, 0, 16, 16], "texture": "#glow"}
    return {
        "ambientocclusion": False,
        "textures": {
            "core": f"astralrecord:item/{core_name}",
            "glow": f"astralrecord:item/{glow_name}",
        },
        "elements": [
            # 3D glowing core fiber (visible from all angles)
            {
                "from": [0, 7.65, 7.65],
                "to": [16, 8.35, 8.35],
                "shade": False,
                "light_emission": 15,
                "faces": {
                    "north": core_face,
                    "south": core_face,
                    "up": core_face,
                    "down": core_face,
                    "west": core_face,
                    "east": core_face,
                },
            },
            # Vertical volumetric glow ribbon (gives 3D height when viewed from ground)
            {
                "from": [0, 5.4, 7.99],
                "to": [16, 10.6, 8.01],
                "shade": False,
                "light_emission": 15,
                "faces": {"north": glow_face, "south": glow_face},
            },
            # Horizontal glow ribbon (gives luminous halo from above & overview)
            {
                "from": [0, 7.99, 4.4],
                "to": [16, 8.01, 11.6],
                "shade": False,
                "light_emission": 15,
                "faces": {"up": glow_face, "down": glow_face},
            },
        ],
    }


def node_3d_model(ring_name: str, aura_name: str, pillar_height: float) -> dict:
    """3D luminous node pedestal: ground glowing ring + crossed rising light curtains."""
    ring_face = {"uv": [0, 0, 16, 16], "texture": "#ring"}
    aura_face = {"uv": [0, 0, 16, 16], "texture": "#aura"}
    top_y = round(8.0 + pillar_height, 2)
    return {
        "ambientocclusion": False,
        "textures": {
            "ring": f"astralrecord:item/{ring_name}",
            "aura": f"astralrecord:item/{aura_name}",
        },
        "elements": [
            # Ground glowing socket ring
            {
                "from": [0, 7.99, 0],
                "to": [16, 8.01, 16],
                "shade": False,
                "light_emission": 15,
                "faces": {"up": ring_face, "down": ring_face},
            },
            # Crossed rising light curtain (Z-plane)
            {
                "from": [2.2, 8.0, 7.99],
                "to": [13.8, top_y, 8.01],
                "shade": False,
                "light_emission": 15,
                "faces": {"north": aura_face, "south": aura_face},
            },
            # Crossed rising light curtain (X-plane)
            {
                "from": [7.99, 8.0, 2.2],
                "to": [8.01, top_y, 13.8],
                "shade": False,
                "light_emission": 15,
                "faces": {"west": aura_face, "east": aura_face},
            },
        ],
    }


def register_item_model(outputs: dict, name: str, model_json: dict) -> None:
    outputs[MODELS / f"{name}.json"] = json.dumps(model_json, indent=2) + "\n"
    outputs[ITEMS / f"{name}.json"] = json.dumps(
        {"model": {"type": "minecraft:model", "model": f"astralrecord:item/{name}"}}, indent=2
    ) + "\n"


def register_animated_texture(outputs: dict, name: str, frames: list[Image.Image], frametime: int) -> None:
    outputs[ITEM_TEXTURES / f"{name}.png"] = animated_sheet(frames)
    outputs[ITEM_TEXTURES / f"{name}.png.mcmeta"] = json.dumps(
        {"animation": {"frametime": frametime, "interpolate": True}}, indent=1
    ) + "\n"


def generate() -> dict:
    outputs = {}
    root_id, positions, edges, skill_nodes, node_classes = load_skilltree()
    class_ancestors = load_class_ancestors()

    # Deduplicate classes that see the exact same subset of nodes (e.g. Tier 3 inherits Tier 2's nodes).
    canonical_sets: dict[frozenset[str], str] = {}
    class_to_set: dict[str, str] = {}

    shared_ids = {nid for nid in positions if node_classes.get(nid) is None}
    canonical_sets[frozenset(shared_ids)] = "shared"

    # Prefer shorter/lower-tier class name as canonical set name
    for cid in sorted(class_ancestors.keys(), key=lambda c: (len(class_ancestors[c]), c)):
        allowed = class_ancestors[cid]
        visible = frozenset(
            nid for nid in positions if node_classes.get(nid) is None or node_classes.get(nid) in allowed
        )
        if visible not in canonical_sets:
            canonical_sets[visible] = cid
        class_to_set[cid] = canonical_sets[visible]

    sets_manifest: dict[str, list[list[int]]] = {}
    for visible_ids, set_name in sorted(canonical_sets.items(), key=lambda kv: kv[1]):
        canvas = render_static_canvas(root_id, positions, edges, skill_nodes, set(visible_ids))
        non_empty_tiles: list[list[int]] = []
        for tz in range(GRID):
            for tx in range(GRID):
                tile = canvas.crop((tx * TILE_PX, tz * TILE_PX, (tx + 1) * TILE_PX, (tz + 1) * TILE_PX))
                if tile.getbbox() is None:
                    continue
                non_empty_tiles.append([tx, tz])
                name = f"skilltree_tile_{set_name}_{tx}_{tz}"
                outputs[ITEM_TEXTURES / f"{name}.png"] = tile
                register_item_model(outputs, name, flat_tile_model(name))
        sets_manifest[set_name] = non_empty_tiles

    # 3D animated luminous edge models
    unlocked_core_frames = [beam_core_frame((130, 255, 165), (235, 255, 240), i / 4.0) for i in range(4)]
    unlocked_glow_frames = [beam_glow_frame((150, 255, 178), (62, 232, 118), i / 4.0, p) for i, p in enumerate(PULSE_FRAMES)]
    register_animated_texture(outputs, "skilltree_edge_unlocked_core", unlocked_core_frames, frametime=2)
    register_animated_texture(outputs, "skilltree_edge_unlocked", unlocked_glow_frames, frametime=2)
    register_item_model(outputs, "skilltree_edge_unlocked",
                        beam_3d_model("skilltree_edge_unlocked_core", "skilltree_edge_unlocked"))

    connected_core_frames = [beam_core_frame((120, 205, 255), (225, 245, 255), i / 4.0) for i in range(4)]
    connected_glow_frames = [beam_glow_frame((140, 215, 255), (65, 165, 255), i / 4.0, p) for i, p in enumerate(PULSE_FRAMES)]
    register_animated_texture(outputs, "skilltree_edge_connected_core", connected_core_frames, frametime=3)
    register_animated_texture(outputs, "skilltree_edge_connected", connected_glow_frames, frametime=3)
    register_item_model(outputs, "skilltree_edge_connected",
                        beam_3d_model("skilltree_edge_connected_core", "skilltree_edge_connected"))

    # 3D animated luminous node pedestal models (ground ring + crossed rising light curtains)
    node_specs = [
        ("skilltree_node_unlocked", "skilltree_aura_unlocked", (165, 255, 185), (68, 232, 118), (28, 76, 46), 7.5),
        ("skilltree_node_available", "skilltree_aura_available", (150, 222, 255), (68, 168, 255), (26, 56, 88), 6.5),
        ("skilltree_node_skill", "skilltree_aura_skill", (255, 240, 145), (242, 186, 58), (92, 70, 22), 8.0),
    ]
    for ring_name, aura_name, core_rgb, glow_rgb, fill_rgb, pillar_h in node_specs:
        register_animated_texture(outputs, ring_name,
                                  [ring_frame(core_rgb, glow_rgb, fill_rgb, p) for p in PULSE_FRAMES], frametime=3)
        register_animated_texture(outputs, aura_name,
                                  [aura_pillar_frame(core_rgb, glow_rgb, p) for p in PULSE_FRAMES], frametime=3)
        register_item_model(outputs, ring_name, node_3d_model(ring_name, aura_name, pillar_h))

    manifest = {
        "fallback": "shared",
        "sets": sets_manifest,
        "classes": dict(sorted(class_to_set.items())),
    }
    outputs[MANIFEST_OUT] = json.dumps(manifest, indent=2) + "\n"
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
