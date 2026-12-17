"""Generate class-filtered Java skill tree static tiles and 3D luminous overlay models.

Reads:
  - 40_filebase/35.features.skilltree/structures/astral.json
  - 40_filebase/35.features.skilltree/nodes/*.json
  - 40_filebase/20.features.class/*.yml

Generates:
  - Class-filtered 6x6 static base tiles (skipping empty tiles) + skilltree-class-tiles.json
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

GRID = 6
TILE_BLOCKS = 32
PX_PER_BLOCK = 16
TILE_PX = TILE_BLOCKS * PX_PER_BLOCK  # 512
CANVAS_PX = GRID * TILE_PX  # 3072
HALF_SPAN = (GRID * TILE_BLOCKS) / 2.0  # 96.0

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
    orphans = find_orphan_tiles(outputs)
    if args.check:
        stale = [path for path, data in outputs.items() if not same(path, data)]
        for path in stale:
            print(f"stale: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        for path in orphans:
            print(f"orphan: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        if stale or orphans:
            return 1
        print(f"skilltree overview assets: {len(outputs)} files up to date")
    else:
        for path in orphans:
            path.unlink()
        for path, data in outputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            if isinstance(data, Image.Image):
                data.save(path, optimize=True)
            else:
                path.write_text(data, encoding="utf-8")
        print(f"generated {len(outputs)} skilltree overview assets (removed {len(orphans)} orphans)")
    return 0


def find_orphan_tiles(outputs: dict) -> list[Path]:
    expected = set(outputs.keys())
    orphans: list[Path] = []
    for directory, pattern in (
        (ITEMS, "skilltree_tile_*.json"),
        (MODELS, "skilltree_tile_*.json"),
        (ITEM_TEXTURES, "skilltree_tile_*.png"),
    ):
        if directory.is_dir():
            for existing in sorted(directory.glob(pattern)):
                if existing not in expected:
                    orphans.append(existing)
    return orphans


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


def pedestal_texture(base_rgb, edge_rgb, accent_rgb) -> Image.Image:
    """Crisp beveled astral stone/metal texture for 3D node pedestals."""
    size = 32
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            border = min(x, y, size - 1 - x, size - 1 - y)
            if border <= 1:
                c = edge_rgb
            elif border == 2:
                c = accent_rgb
            else:
                # Subtle vertical gradient + faceted highlight
                t = y / float(size - 1)
                diag = 1.0 - abs((x + y) / float(2 * size) - 0.5) * 0.22
                r = max(0, min(255, round(base_rgb[0] * (1.12 - 0.28 * t) * diag)))
                g = max(0, min(255, round(base_rgb[1] * (1.12 - 0.28 * t) * diag)))
                b = max(0, min(255, round(base_rgb[2] * (1.12 - 0.28 * t) * diag)))
                c = (r, g, b)
            pixels[x, y] = (*c, 255)
    return image


def conduit_locked_texture() -> Image.Image:
    """3D astral-steel conduit bar with a faint central starlight seam."""
    size = 32
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    pixels = image.load()
    for y in range(size):
        dist = abs(y - 15.5) / 15.5
        for x in range(size):
            rib = 1.12 if (x % 8 in (0, 1)) else 1.0
            if dist <= 0.18:
                c = (138, 162, 212)
            elif dist <= 0.32:
                c = (68, 82, 120)
            elif dist >= 0.82:
                c = (34, 42, 66)
            else:
                c = (48, 58, 88)
            r = max(0, min(255, round(c[0] * rib)))
            g = max(0, min(255, round(c[1] * rib)))
            b = max(0, min(255, round(c[2] * rib)))
            pixels[x, y] = (r, g, b, 240)
    return image


def layered_tile_model(name: str) -> dict:
    """Two-layer parallax star-chart tile (shadow base + elevated luminous chart) with zero extra textures."""
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [
            # Lower depth/shadow layer for 3D parallax
            {
                "from": [0, 3.0, 0],
                "to": [16, 3.02, 16],
                "shade": True,
                "light_emission": 4,
                "faces": {"up": face, "down": face},
            },
            # Elevated luminous star-chart layer
            {
                "from": [0, 9.5, 0],
                "to": [16, 9.52, 16],
                "shade": False,
                "light_emission": 15,
                "faces": {"up": face, "down": face},
            },
        ],
    }


def conduit_3d_model(tex_name: str) -> dict:
    """3D solid astral-steel conduit beam for locked nearby edges."""
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{tex_name}"},
        "elements": [
            {
                "from": [0, 6.4, 6.4],
                "to": [16, 9.6, 9.6],
                "shade": True,
                "light_emission": 7,
                "faces": {
                    "north": face,
                    "south": face,
                    "up": face,
                    "down": face,
                    "west": face,
                    "east": face,
                },
            }
        ],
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


def pedestal_elements(pedestal_tex: str, core_tex: str, is_skill: bool, core_emission: int) -> list[dict]:
    """Multi-tier octagonal 3D crystal pedestal grounded at y=0.0."""
    p_face = {"uv": [0, 0, 16, 16], "texture": pedestal_tex}
    c_face = {"uv": [0, 0, 16, 16], "texture": core_tex}
    all_p = {"north": p_face, "south": p_face, "east": p_face, "west": p_face, "up": p_face, "down": p_face}
    all_c = {"north": c_face, "south": c_face, "east": c_face, "west": c_face, "up": c_face, "down": c_face}
    elements = [
        # Lower octagonal base (square + 45-deg rotated square)
        {"from": [2.2, 0.0, 2.2], "to": [13.8, 1.8, 13.8], "shade": True, "light_emission": 4, "faces": all_p},
        {
            "from": [2.2, 0.05, 2.2],
            "to": [13.8, 1.75, 13.8],
            "rotation": {"origin": [8, 0.9, 8], "axis": "y", "angle": 45},
            "shade": True,
            "light_emission": 4,
            "faces": all_p,
        },
        # Mid stepped plinth
        {"from": [4.2, 1.8, 4.2], "to": [11.8, 3.8, 11.8], "shade": True, "light_emission": 6, "faces": all_p},
    ]
    if is_skill:
        # Extra upper altar tier for skill-granting nodes
        elements.append({
            "from": [5.2, 3.8, 5.2],
            "to": [10.8, 5.2, 10.8],
            "rotation": {"origin": [8, 4.5, 8], "axis": "y", "angle": 45},
            "shade": True,
            "light_emission": 8,
            "faces": all_p,
        })
        core_bottom, core_top = 5.0, 8.6
    else:
        core_bottom, core_top = 3.6, 6.8
    # Central rotated crystal core (lines up with elevated 3D conduits)
    elements.append({
        "from": [6.1, core_bottom, 6.1],
        "to": [9.9, core_top, 9.9],
        "rotation": {"origin": [8, (core_bottom + core_top) / 2.0, 8], "axis": "y", "angle": 45},
        "shade": False,
        "light_emission": core_emission,
        "faces": all_c,
    })
    return elements


def node_locked_3d_model(pedestal_name: str, core_name: str, is_skill: bool) -> dict:
    """3D solid crystal pedestal for locked nearby nodes (grounded at y=0.0)."""
    return {
        "ambientocclusion": False,
        "textures": {
            "pedestal": f"astralrecord:item/{pedestal_name}",
            "core": f"astralrecord:item/{core_name}",
        },
        "elements": pedestal_elements("#pedestal", "#core", is_skill=is_skill, core_emission=10 if is_skill else 8),
    }


def node_3d_model(pedestal_name: str, ring_name: str, aura_name: str, pillar_height: float, is_skill: bool = False) -> dict:
    """3D luminous node pedestal: stepped 3D pedestal + glowing ring + crossed rising light curtains."""
    ring_face = {"uv": [0, 0, 16, 16], "texture": "#ring"}
    aura_face = {"uv": [0, 0, 16, 16], "texture": "#aura"}
    base_y = 5.2 if is_skill else 3.8
    top_y = round(min(16.0, base_y + pillar_height), 2)
    elements = pedestal_elements("#pedestal", "#ring", is_skill=is_skill, core_emission=15)
    elements.extend([
        # Glowing collar ring floating around mid-pedestal
        {
            "from": [0.4, 2.05, 0.4],
            "to": [15.6, 2.07, 15.6],
            "shade": False,
            "light_emission": 15,
            "faces": {"up": ring_face, "down": ring_face},
        },
        # Crossed rising light curtain (Z-plane)
        {
            "from": [2.2, base_y, 7.99],
            "to": [13.8, top_y, 8.01],
            "shade": False,
            "light_emission": 15,
            "faces": {"north": aura_face, "south": aura_face},
        },
        # Crossed rising light curtain (X-plane)
        {
            "from": [7.99, base_y, 2.2],
            "to": [8.01, top_y, 13.8],
            "shade": False,
            "light_emission": 15,
            "faces": {"west": aura_face, "east": aura_face},
        },
    ])
    return {
        "ambientocclusion": False,
        "textures": {
            "pedestal": f"astralrecord:item/{pedestal_name}",
            "ring": f"astralrecord:item/{ring_name}",
            "aura": f"astralrecord:item/{aura_name}",
        },
        "elements": elements,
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
                register_item_model(outputs, name, layered_tile_model(name))
        sets_manifest[set_name] = non_empty_tiles

    # 3D locked conduit edge model
    outputs[ITEM_TEXTURES / "skilltree_edge_locked.png"] = conduit_locked_texture()
    register_item_model(outputs, "skilltree_edge_locked", conduit_3d_model("skilltree_edge_locked"))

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

    # 3D pedestal base textures
    outputs[ITEM_TEXTURES / "skilltree_pedestal_locked.png"] = pedestal_texture((44, 52, 78), (92, 108, 148), (64, 78, 114))
    outputs[ITEM_TEXTURES / "skilltree_core_locked.png"] = pedestal_texture((96, 122, 172), (162, 188, 235), (128, 152, 204))
    outputs[ITEM_TEXTURES / "skilltree_pedestal_skill_locked.png"] = pedestal_texture((78, 62, 34), (178, 142, 68), (124, 98, 46))
    outputs[ITEM_TEXTURES / "skilltree_core_skill_locked.png"] = pedestal_texture((184, 148, 58), (242, 212, 118), (212, 178, 86))
    outputs[ITEM_TEXTURES / "skilltree_pedestal_available.png"] = pedestal_texture((34, 68, 112), (112, 198, 255), (68, 136, 204))
    outputs[ITEM_TEXTURES / "skilltree_pedestal_unlocked.png"] = pedestal_texture((32, 94, 62), (128, 248, 168), (64, 178, 112))
    outputs[ITEM_TEXTURES / "skilltree_pedestal_skill.png"] = pedestal_texture((118, 88, 28), (255, 232, 128), (218, 172, 58))

    # 3D locked node pedestal models
    register_item_model(outputs, "skilltree_node_locked",
                        node_locked_3d_model("skilltree_pedestal_locked", "skilltree_core_locked", is_skill=False))
    register_item_model(outputs, "skilltree_node_skill_locked",
                        node_locked_3d_model("skilltree_pedestal_skill_locked", "skilltree_core_skill_locked", is_skill=True))

    # 3D animated luminous node pedestal models (stepped 3D pedestal + glowing ring + crossed rising light curtains)
    node_specs = [
        ("skilltree_node_unlocked", "skilltree_pedestal_unlocked", "skilltree_aura_unlocked",
         (165, 255, 185), (68, 232, 118), (28, 76, 46), 10.5, False),
        ("skilltree_node_available", "skilltree_pedestal_available", "skilltree_aura_available",
         (150, 222, 255), (68, 168, 255), (26, 56, 88), 9.2, False),
        ("skilltree_node_skill", "skilltree_pedestal_skill", "skilltree_aura_skill",
         (255, 240, 145), (242, 186, 58), (92, 70, 22), 10.8, True),
    ]
    for ring_name, ped_name, aura_name, core_rgb, glow_rgb, fill_rgb, pillar_h, is_skill in node_specs:
        register_animated_texture(outputs, ring_name,
                                  [ring_frame(core_rgb, glow_rgb, fill_rgb, p) for p in PULSE_FRAMES], frametime=3)
        register_animated_texture(outputs, aura_name,
                                  [aura_pillar_frame(core_rgb, glow_rgb, p) for p in PULSE_FRAMES], frametime=3)
        register_item_model(outputs, ring_name, node_3d_model(ped_name, ring_name, aura_name, pillar_h, is_skill=is_skill))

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
