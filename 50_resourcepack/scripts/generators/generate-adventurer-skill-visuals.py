"""Generate Java-edition 3D models and animated textures for adventurer skills (other than Astral Edge).

  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-adventurer-skill-visuals.py
  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-adventurer-skill-visuals.py --check
"""

import argparse
from io import BytesIO
import json
import math
from pathlib import Path

import numpy as np
from PIL import Image


ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "assets" / "astralrecord"


def png_bytes(rgba: np.ndarray) -> bytes:
    img = Image.fromarray(np.clip(rgba, 0, 255).astype(np.uint8), mode="RGBA")
    buf = BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def json_bytes(obj) -> bytes:
    return (json.dumps(obj, indent=2, ensure_ascii=False) + "\n").encode("utf-8")


def lerp_rgb(a, b, t):
    t = np.clip(t, 0.0, 1.0)[..., None]
    return np.array(a, dtype=np.float32) * (1.0 - t) + np.array(b, dtype=np.float32) * t


def build_ribbon_texture(c_deep, c_mid, c_bright, frames: int, seed: int, size: int = 128) -> bytes:
    """Flowing crescent / wave ribbon texture with bright outer edge and energy streaks."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size
    v = (yy + 0.5) / size
    rng = np.random.default_rng(seed)
    sparks = [(rng.uniform(0.1, 0.92), rng.uniform(0.25, 0.90), rng.uniform(0.018, 0.042)) for _ in range(20)]

    for f in range(frames):
        phase = f / frames
        arc_env = np.power(np.clip(u / 0.85, 0.0, 1.0), 1.2) * np.power(np.clip((1.0 - u) / 0.16, 0.0, 1.0), 0.6)
        edge = np.exp(-((v - 0.86) / 0.085) ** 2)
        body = np.exp(-((v - 0.58) / 0.25) ** 2) * 0.72
        mist = np.exp(-((v - 0.30) / 0.22) ** 2) * 0.34
        wave = 0.68 + 0.32 * np.sin((u * 5.0 - phase * 2.0) * math.tau + v * 6.0)
        intensity = arc_env * (edge * 1.35 + body * wave + mist)

        rgb = lerp_rgb(c_deep, c_mid, np.clip((v - 0.15) / 0.45, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip((v - 0.56) / 0.26, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(edge * 1.1 * arc_env, 0.0, 1.0))

        mote = np.zeros_like(u)
        for sx, sy, sr in sparks:
            du = ((u - (sx + phase * 0.4) + 0.5) % 1.0) - 0.5
            dv = v - sy
            mote += np.exp(-((du * du + dv * dv) / (sr * sr))) * arc_env
        mote = np.clip(mote, 0.0, 1.0)
        rgb = lerp_rgb(rgb, (255, 255, 255), mote * 0.8)
        alpha = np.clip((intensity + mote * 0.55) * 0.94, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_beam_texture(c_deep, c_mid, c_bright, frames: int, zigzag: bool = False, size: int = 128) -> bytes:
    """Longitudinal projectile / lightning beam texture (u=width, v=length)."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size
    v = (yy + 0.5) / size

    for f in range(frames):
        phase = f / frames
        center_u = 0.5
        if zigzag:
            center_u = 0.5 + 0.14 * np.sin((v * 5.0 + phase * 2.0) * math.tau) \
                + 0.07 * np.sin((v * 11.0 - phase * 3.0) * math.tau)
        r = np.abs(u - center_u) * 2.0
        length_env = np.clip(v / 0.10, 0.0, 1.0) * np.clip((1.0 - v) / 0.08, 0.0, 1.0)
        width = 0.26 + (0.24 * np.exp(-((v - 0.84) / 0.12) ** 2) if not zigzag else 0.04)
        core = np.exp(-(r / (width * 0.40)) ** 2)
        halo = np.exp(-(r / (width * 1.40)) ** 2)
        pulse = 0.72 + 0.28 * np.sin((v * 4.0 - phase * 2.0) * math.tau)

        rgb = lerp_rgb(c_deep, c_mid, np.clip(1.0 - r * 0.85, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(halo * pulse, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core * 1.2, 0.0, 1.0))
        alpha = np.clip(length_env * (core * 1.2 + halo * 0.65 * pulse), 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_burst_texture(c_deep, c_mid, c_bright, frames: int, ring_heavy: bool = False, size: int = 64) -> bytes:
    """Radial burst / shockwave / explosion texture."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    dx = (xx + 0.5) / size * 2.0 - 1.0
    dy = (yy + 0.5) / size * 2.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    for f in range(frames):
        t = f / max(1, frames - 1)
        fade = 1.0 - 0.50 * (t ** 1.5)
        star = (
            np.exp(-np.abs(dx) / (0.095 - 0.025 * t)) * np.exp(-np.abs(dy) / (0.68 + 0.22 * t))
            + np.exp(-np.abs(dy) / (0.095 - 0.025 * t)) * np.exp(-np.abs(dx) / (0.68 + 0.22 * t))
        )
        ring_r = 0.24 + 0.62 * t
        ring = np.exp(-((dist - ring_r) / (0.10 if ring_heavy else 0.065)) ** 2) * (0.95 - 0.35 * t)
        rays = np.exp(-((dist - ring_r * 0.85) / 0.18) ** 2) * (0.5 + 0.5 * np.cos(ang * 8.0 + t * 2.5)) * 0.55
        core = np.exp(-(dist / (0.36 if ring_heavy else 0.22)) ** 2)

        energy = np.clip(((ring * 1.25 + core * 1.1 + rays) if ring_heavy else (star + ring + core + rays * 0.5)) * fade, 0.0, 1.5)
        rgb = lerp_rgb(c_deep, c_mid, np.clip(1.0 - dist * 0.75, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(ring + rays, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core + (0.0 if ring_heavy else star * 0.7), 0.0, 1.0))
        alpha = np.clip(energy, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_vertical_arc_model(texture_key: str) -> dict:
    """Vertical overhead cleave crescent along +Z/Y around [8, 8, 8] with fixed Y180 rotation."""
    elements = []
    segments = 8
    r_inner, r_outer = 6.5, 16.0
    r_mid = (r_inner + r_outer) / 2.0
    depth = r_outer - r_inner
    for i in range(segments):
        a0 = -45.0 + 90.0 * i / segments
        a1 = -45.0 + 90.0 * (i + 1) / segments
        amid = (a0 + a1) / 2.0
        rad = math.radians(amid)
        chord = 2.0 * r_outer * math.sin(math.radians((a1 - a0) / 2.0)) * 1.15
        cy = 8.0 + r_mid * math.sin(rad)
        cz = 8.0 + r_mid * math.cos(rad)
        rot = max(-45.0, min(45.0, round(-amid, 2)))
        u0 = round(16.0 * i / segments, 3)
        u1 = round(16.0 * (i + 1) / segments, 3)
        elements.append({
            "from": [7.88, round(cy - chord / 2.0, 3), round(cz - depth / 2.0, 3)],
            "to": [8.12, round(cy + chord / 2.0, 3), round(cz + depth / 2.0, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, round(cy, 3), round(cz, 3)], "axis": "x", "angle": rot},
            "faces": {
                "west": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex", "rotation": 90},
                "east": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex", "rotation": 270},
            },
        })
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"rotation": [0, 180, 0], "scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_cone_wave_model(texture_key: str) -> dict:
    """Horizontal 80-degree arched mana wave curtain extending forward along +Z with fixed Y180."""
    elements = []
    segments = 8
    half_angle = 40.0
    r_inner, r_outer = 7.5, 16.0
    r_mid = (r_inner + r_outer) / 2.0
    depth = r_outer - r_inner
    for i in range(segments):
        a0 = -half_angle + (2.0 * half_angle) * i / segments
        a1 = -half_angle + (2.0 * half_angle) * (i + 1) / segments
        amid = (a0 + a1) / 2.0
        rad = math.radians(amid)
        chord = 2.0 * r_outer * math.sin(math.radians((a1 - a0) / 2.0)) * 1.14
        cx = 8.0 + r_mid * math.sin(rad)
        cz = 8.0 + r_mid * math.cos(rad)
        rot = max(-45.0, min(45.0, round(amid, 2)))
        u0 = round(16.0 * i / segments, 3)
        u1 = round(16.0 * (i + 1) / segments, 3)
        # Main floor-parallel wave ribbon
        elements.append({
            "from": [round(cx - chord / 2.0, 3), 7.92, round(cz - depth / 2.0, 3)],
            "to": [round(cx + chord / 2.0, 3), 8.08, round(cz + depth / 2.0, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [round(cx, 3), 8.0, round(cz, 3)], "axis": "y", "angle": rot},
            "faces": {
                "up": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex"},
                "down": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex"},
            },
        })
        # Upright arched mana curtain along leading edge
        ex = 8.0 + (r_outer - 0.5) * math.sin(rad)
        ez = 8.0 + (r_outer - 0.5) * math.cos(rad)
        h = 3.2 * math.sin(math.pi * (i + 0.5) / segments) + 0.8
        elements.append({
            "from": [round(ex - chord / 2.0, 3), round(8.0 - h / 2.0, 3), round(ez - 0.06, 3)],
            "to": [round(ex + chord / 2.0, 3), round(8.0 + h / 2.0, 3), round(ez + 0.06, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [round(ex, 3), 8.0, round(ez, 3)], "axis": "y", "angle": rot},
            "faces": {
                "north": {"uv": [u0, 6.0, u1, 16.0], "texture": "#tex"},
                "south": {"uv": [u0, 6.0, u1, 16.0], "texture": "#tex"},
            },
        })
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"rotation": [0, 180, 0], "scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_beam_model(texture_key: str, centered: bool = False) -> dict:
    """4-plane intersecting projectile / chain lightning beam along +Z with fixed Y180."""
    z0, z1 = (0.0, 16.0) if centered else (8.0, 24.0)
    z_mid = (z0 + z1) / 2.0
    elements = []
    for angle in (0.0, 45.0, -45.0):
        elements.append({
            "from": [2.0, 7.95, z0],
            "to": [14.0, 8.05, z1],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, z_mid], "axis": "z", "angle": angle},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        })
    elements.append({
        "from": [7.95, 2.0, z0],
        "to": [8.05, 14.0, z1],
        "shade": False,
        "light_emission": 15,
        "faces": {
            "west": {"uv": [0, 0, 16, 16], "texture": "#tex", "rotation": 90},
            "east": {"uv": [0, 0, 16, 16], "texture": "#tex", "rotation": 270},
        },
    })
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"rotation": [0, 180, 0], "scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_burst_model(texture_key: str, floor_ring: bool = False) -> dict:
    """3D multi-plane burst / shockwave / explosion dome centered at [8, 8, 8]."""
    elements = [
        {
            "from": [0.0, 7.95, 0.0],
            "to": [16.0, 8.05, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [0.0, 0.0 if not floor_ring else 7.5, 7.95],
            "to": [16.0, 16.0 if not floor_ring else 15.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [7.95, 0.0 if not floor_ring else 7.5, 0.0],
            "to": [8.05, 16.0 if not floor_ring else 15.5, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "west": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "east": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [1.5, 1.5 if not floor_ring else 7.5, 7.95],
            "to": [14.5, 14.5 if not floor_ring else 14.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": 45.0},
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
    ]
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"scale": [1, 1, 1]}},
        "elements": elements,
    }


def item_def(model_id: str) -> dict:
    return {"model": {"type": "minecraft:model", "model": model_id}}


def anim_mcmeta(frametime: int = 1) -> dict:
    return {"animation": {"interpolate": True, "frametime": frametime}}


SPECS = (
    ("smash_arc", lambda t: build_vertical_arc_model(t),
     lambda: build_ribbon_texture((185, 68, 26), (242, 148, 42), (255, 226, 118), 8, 0x5A1)),
    ("smash_shockwave", lambda t: build_burst_model(t, floor_ring=True),
     lambda: build_burst_texture((180, 74, 28), (245, 165, 55), (255, 232, 138), 6, ring_heavy=True)),
    ("quick_shot_bolt", lambda t: build_beam_model(t, centered=True),
     lambda: build_beam_texture((48, 175, 112), (110, 238, 165), (245, 235, 135), 6)),
    ("quick_shot_impact", lambda t: build_burst_model(t),
     lambda: build_burst_texture((48, 175, 112), (118, 242, 178), (250, 238, 145), 6)),
    ("blast_arrow_bolt", lambda t: build_beam_model(t, centered=True),
     lambda: build_beam_texture((210, 48, 24), (255, 122, 36), (255, 224, 105), 6)),
    ("blast_arrow_explosion", lambda t: build_burst_model(t, floor_ring=True),
     lambda: build_burst_texture((205, 42, 22), (255, 115, 34), (255, 225, 110), 8, ring_heavy=True)),
    ("mana_burst_wave", lambda t: build_cone_wave_model(t),
     lambda: build_ribbon_texture((96, 54, 225), (146, 118, 255), (138, 228, 255), 8, 0x5A4)),
    ("mana_burst_hit", lambda t: build_burst_model(t),
     lambda: build_burst_texture((112, 62, 232), (176, 130, 255), (165, 236, 255), 6)),
    ("lightning_bolt_orb", lambda t: build_burst_model(t),
     lambda: build_burst_texture((64, 132, 255), (188, 242, 92), (245, 255, 168), 6)),
    ("lightning_bolt_chain", lambda t: build_beam_model(t, centered=False),
     lambda: build_beam_texture((68, 138, 255), (195, 246, 98), (248, 255, 185), 6, zigzag=True)),
    ("lightning_bolt_impact", lambda t: build_burst_model(t),
     lambda: build_burst_texture((72, 140, 255), (210, 248, 104), (252, 255, 200), 6)),
)


def generate_all() -> dict[Path, bytes]:
    files: dict[Path, bytes] = {}
    tex_dir = ASSETS / "textures" / "item" / "skill"
    model_dir = ASSETS / "models" / "skill"
    item_dir = ASSETS / "items"

    for name, model_fn, tex_fn in SPECS:
        tex_key = f"astralrecord:item/skill/{name}"
        model_id = f"astralrecord:skill/{name}"
        files[tex_dir / f"{name}.png"] = tex_fn()
        files[tex_dir / f"{name}.png.mcmeta"] = json_bytes(anim_mcmeta(1))
        files[model_dir / f"{name}.json"] = json_bytes(model_fn(tex_key))
        files[item_dir / f"skill_{name}.json"] = json_bytes(item_def(model_id))
    return files


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    outputs = generate_all()
    if args.check:
        for path, expected in outputs.items():
            if not path.is_file() or path.read_bytes() != expected:
                raise SystemExit(f"mismatch: {path}")
        print(f"OK ({len(outputs)} files)")
    else:
        for path, content in outputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
        print(f"generated {len(outputs)} files")


if __name__ == "__main__":
    main()
