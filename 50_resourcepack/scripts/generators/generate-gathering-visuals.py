"""Generate Java ItemDisplay aura models & animated textures for gathering nodes.

Creates two compact, crisp 32x32 4-frame interpolated glint overlays:
- gathering_node_mining: subtle amber/quartz mineral sparkles + thin ground ring
- gathering_node_harvesting: soft emerald/dew botanical motes + thin ground ring

These render exclusively for Java Edition clients with the resource pack applied.
Bedrock Edition and non-pack clients fall back to BlockDisplay + vanilla particles.
"""

import argparse
import json
from io import BytesIO
from pathlib import Path

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[2]
ITEMS_DIR = ROOT / "assets/astralrecord/items"
MODELS_DIR = ROOT / "assets/astralrecord/models/gathering"
TEXTURES_DIR = ROOT / "assets/astralrecord/textures/item/gathering"

FRAME = 32
FRAMES = 4


def _draw_spark(draw, cx, cy, r, core_rgba, halo_rgba):
    if r <= 0:
        return
    draw.point((cx, cy), fill=core_rgba)
    for d in range(1, r + 1):
        alpha = max(0, halo_rgba[3] - (d - 1) * 70)
        c = (halo_rgba[0], halo_rgba[1], halo_rgba[2], alpha)
        draw.point((cx + d, cy), fill=c)
        draw.point((cx - d, cy), fill=c)
        draw.point((cx, cy + d), fill=c)
        draw.point((cx, cy - d), fill=c)


def make_sparkle_strip(primary, secondary, ring_color):
    """Build a vertical 32x128 (4x 32x32) looping sparkle strip."""
    sheet = Image.new("RGBA", (FRAME, FRAME * FRAMES), (0, 0, 0, 0))
    # Subtle drifting motes arranged to loop smoothly across 4 frames.
    motes = [
        (7, 24, primary, 2, 0),
        (24, 21, secondary, 2, 1),
        (14, 15, primary, 1, 2),
        (20, 10, secondary, 2, 3),
        (10, 8, secondary, 1, 1),
        (25, 27, primary, 1, 3),
    ]
    for f in range(FRAMES):
        tile = Image.new("RGBA", (FRAME, FRAME), (0, 0, 0, 0))
        d = ImageDraw.Draw(tile)
        for bx, by, col, max_r, phase in motes:
            step = (f + phase) % FRAMES
            y = by - step * 3
            if y < 2:
                y += 14
            pulse = (0, 1, 2, 1)[step]
            r = min(max_r, pulse)
            if r == 0:
                continue
            core = (min(255, col[0] + 65), min(255, col[1] + 65), min(255, col[2] + 55), 220)
            halo = (col[0], col[1], col[2], 150 if step == 2 else 110)
            _draw_spark(d, bx, y, r, core, halo)
        # Very faint bottom accent dots to anchor the node silhouette.
        ring_alpha = (65, 95, 115, 85)[f]
        rc = (ring_color[0], ring_color[1], ring_color[2], ring_alpha)
        for rx in (4, 8, 12, 19, 23, 27):
            d.point((rx, 30), fill=rc)
        sheet.paste(tile, (0, f * FRAME))
    buf = BytesIO()
    sheet.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def make_ring_strip(ring_color, highlight):
    """Build a vertical 32x128 (4x 32x32) subtle circular ground halo."""
    sheet = Image.new("RGBA", (FRAME, FRAME * FRAMES), (0, 0, 0, 0))
    for f in range(FRAMES):
        tile = Image.new("RGBA", (FRAME, FRAME), (0, 0, 0, 0))
        d = ImageDraw.Draw(tile)
        alpha_base = (85, 125, 150, 110)[f]
        d.ellipse([2, 2, 29, 29], outline=(ring_color[0], ring_color[1], ring_color[2], alpha_base), width=1)
        d.ellipse([4, 4, 27, 27], outline=(highlight[0], highlight[1], highlight[2], alpha_base // 2), width=1)
        # Four subtle rotating highlight pips around the ring.
        pips = [
            [(16, 2), (29, 16), (15, 29), (2, 15)],
            [(23, 5), (26, 23), (8, 26), (5, 8)],
            [(29, 15), (16, 29), (2, 16), (15, 2)],
            [(26, 8), (8, 26), (5, 23), (23, 5)],
        ][f]
        for px, py in pips:
            d.point((px, py), fill=(highlight[0], highlight[1], highlight[2], min(255, alpha_base + 70)))
        sheet.paste(tile, (0, f * FRAME))
    buf = BytesIO()
    sheet.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def make_item_def(name):
    return (json.dumps({
        "model": {
            "type": "minecraft:model",
            "model": f"astralrecord:gathering/{name}",
        }
    }, indent=2) + "\n").encode("utf-8")


def make_model_def(name):
    """Crossed floating sparkle planes + subtle low ground ring around a 1x1 node."""
    spark_tex = f"astralrecord:item/gathering/{name}"
    ring_tex = f"astralrecord:item/gathering/{name}_ring"
    full_uv = [0, 0, 16, 16]
    return (json.dumps({
        "ambientocclusion": False,
        "textures": {
            "spark": spark_tex,
            "ring": ring_tex,
            "particle": spark_tex,
        },
        "display": {
            "fixed": {
                "scale": [1, 1, 1],
            }
        },
        "elements": [
            # Subtle ground halo ring sitting just above the floor
            {
                "from": [-3.0, 0.35, -3.0],
                "to": [19.0, 0.45, 19.0],
                "shade": False,
                "light_emission": 15,
                "faces": {
                    "up": {"uv": full_uv, "texture": "#ring"},
                    "down": {"uv": full_uv, "texture": "#ring"},
                },
            },
            # Crossed vertical glint planes wrapping the node silhouette
            {
                "from": [-2.0, 0.5, 7.95],
                "to": [18.0, 18.5, 8.05],
                "shade": False,
                "light_emission": 15,
                "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": 45.0},
                "faces": {
                    "north": {"uv": full_uv, "texture": "#spark"},
                    "south": {"uv": full_uv, "texture": "#spark"},
                },
            },
            {
                "from": [-2.0, 0.5, 7.95],
                "to": [18.0, 18.5, 8.05],
                "shade": False,
                "light_emission": 15,
                "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": -45.0},
                "faces": {
                    "north": {"uv": full_uv, "texture": "#spark"},
                    "south": {"uv": full_uv, "texture": "#spark"},
                },
            },
        ],
    }, indent=2) + "\n").encode("utf-8")


MCMETA = (json.dumps({
    "animation": {
        "interpolate": True,
        "frametime": 7,
    }
}, indent=2) + "\n").encode("utf-8")


SPECS = (
    (
        "gathering_node_mining",
        (244, 196, 98),   # warm amber ore glint
        (206, 224, 245),  # pale quartz highlight
        (232, 178, 86),   # ground ring
        (255, 232, 176),  # ring pip highlight
    ),
    (
        "gathering_node_harvesting",
        (134, 228, 146),  # fresh leaf dew mote
        (220, 246, 172),  # pale pollen sparkle
        (114, 212, 134),  # ground ring
        (214, 250, 186),  # ring pip highlight
    ),
)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    outputs = []
    for name, primary, secondary, ring_color, ring_hi in SPECS:
        outputs.extend([
            (ITEMS_DIR / f"{name}.json", make_item_def(name)),
            (MODELS_DIR / f"{name}.json", make_model_def(name)),
            (TEXTURES_DIR / f"{name}.png", make_sparkle_strip(primary, secondary, ring_color)),
            (TEXTURES_DIR / f"{name}.png.mcmeta", MCMETA),
            (TEXTURES_DIR / f"{name}_ring.png", make_ring_strip(ring_color, ring_hi)),
            (TEXTURES_DIR / f"{name}_ring.png.mcmeta", MCMETA),
        ])

    for path, content in outputs:
        if args.check:
            if not path.is_file() or path.read_bytes() != content:
                raise SystemExit(f"mismatch: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
    print("OK" if args.check else f"generated {len(outputs)} gathering visual files")


if __name__ == "__main__":
    main()
