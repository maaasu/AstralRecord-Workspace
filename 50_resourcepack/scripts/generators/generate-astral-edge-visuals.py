"""Generate Java-edition 3D models, animated textures, and shader VFX glyphs for Astral Edge.

  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-astral-edge-visuals.py
  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-astral-edge-visuals.py --check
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


def build_slash_texture(trail: bool = False) -> bytes:
    """128x128 x 8 frames: sweeping crescent starlight ribbon with flowing energy streaks."""
    size = 128
    frames = 8
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size  # along arc (0=trailing tail, 1=leading blade tip)
    v = (yy + 0.5) / size  # across radius (0=inner fade, 1=outer razor edge)

    rng = np.random.default_rng(0xA5741 if not trail else 0xA5742)
    stars = [(rng.uniform(0.08, 0.94), rng.uniform(0.22, 0.90), rng.uniform(0.015, 0.042))
             for _ in range(28 if not trail else 18)]

    for f in range(frames):
        phase = f / frames
        # Crescent taper along arc length (sharp leading edge near u=1, graceful tail near u=0)
        arc_env = np.power(np.clip(u / 0.88, 0.0, 1.0), 1.35) * np.power(np.clip((1.0 - u) / 0.14, 0.0, 1.0), 0.55)
        # Radial profile: razor-bright outer edge at v~0.86, soft misty inner trail
        edge_band = np.exp(-((v - 0.87) / (0.075 if not trail else 0.095)) ** 2)
        body_band = np.exp(-((v - 0.62) / 0.24) ** 2) * (0.72 if not trail else 0.45)
        inner_mist = np.exp(-((v - 0.34) / 0.22) ** 2) * (0.34 if not trail else 0.24)

        # Flowing energy streaks racing along u
        wave1 = 0.5 + 0.5 * np.sin((u * 5.0 - phase * 2.0) * math.tau + v * 5.5)
        wave2 = 0.5 + 0.5 * np.sin((u * 9.0 - phase * 3.0) * math.tau - v * 8.0)
        streaks = (0.68 + 0.32 * wave1) * (0.80 + 0.20 * wave2)

        intensity = arc_env * (edge_band * 1.35 + body_band * streaks + inner_mist * wave1)

        # Color ramp: deep astral indigo -> astral blue -> ice cyan -> incandescent white core
        c_deep = (88, 72, 210) if trail else (42, 92, 235)
        c_mid = (158, 132, 255) if trail else (87, 156, 255)
        c_cyan = (196, 232, 255) if trail else (120, 238, 255)
        c_core = (255, 255, 255)

        rgb = lerp_rgb(c_deep, c_mid, np.clip((v - 0.15) / 0.45, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_cyan, np.clip((v - 0.58) / 0.25, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_core, np.clip(edge_band * 1.15 * arc_env, 0.0, 1.0))

        # Starlight motes drifting along the blade
        sparkle = np.zeros_like(u)
        for sx, sy, sr in stars:
            du = ((u - (sx + phase * 0.45) + 0.5) % 1.0) - 0.5
            dv = v - sy
            d = np.sqrt(du * du + dv * dv)
            cross = np.exp(-np.abs(du) / (sr * 0.35)) * np.exp(-np.abs(dv) / (sr * 1.4)) \
                + np.exp(-np.abs(dv) / (sr * 0.35)) * np.exp(-np.abs(du) / (sr * 1.4))
            sparkle += (np.exp(-(d / sr) ** 2) + 0.45 * cross) * arc_env
        sparkle = np.clip(sparkle, 0.0, 1.0)
        rgb = lerp_rgb(rgb, c_core, sparkle * 0.85)

        alpha = np.clip((intensity + sparkle * 0.65) * (0.94 if not trail else 0.72), 0.0, 1.0) * 255.0
        frame_rgba = np.concatenate([rgb, alpha[..., None]], axis=-1)
        sheet[f * size:(f + 1) * size] = frame_rgba

    return png_bytes(sheet)


def build_thrust_texture() -> bytes:
    """128x128 x 6 frames: piercing starlight lance beam with racing energy core."""
    size = 128
    frames = 6
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size  # radial width across beam (0.5 = center axis)
    v = (yy + 0.5) / size  # along beam length (0 = caster, 1 = impact tip)
    r = np.abs(u - 0.5) * 2.0

    for f in range(frames):
        phase = f / frames
        # Slight taper at start, sharp spear flare near tip
        length_env = np.clip(v / 0.12, 0.0, 1.0) * np.clip((1.0 - v) / 0.08, 0.0, 1.0)
        spear_width = 0.28 + 0.24 * np.exp(-((v - 0.84) / 0.12) ** 2)
        core = np.exp(-(r / (spear_width * 0.42)) ** 2)
        halo = np.exp(-(r / (spear_width * 1.35)) ** 2)
        pulse = 0.75 + 0.25 * np.sin((v * 4.0 - phase * 2.0) * math.tau)
        spiral = 0.5 + 0.5 * np.sin((v * 7.0 - phase * 2.0) * math.tau + (u - 0.5) * 14.0)

        rgb = lerp_rgb((118, 92, 245), (87, 168, 255), np.clip(1.0 - r * 0.9, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (135, 244, 255), np.clip(halo * pulse, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core * 1.2, 0.0, 1.0))

        alpha = np.clip(length_env * (core * 1.15 + halo * 0.62 * pulse + halo * 0.22 * spiral), 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)

    return png_bytes(sheet)


def build_impact_texture() -> bytes:
    """64x64 x 6 frames: 4-point and 8-point astral star burst with expanding ring."""
    size = 64
    frames = 6
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    dx = (xx + 0.5) / size * 2.0 - 1.0
    dy = (yy + 0.5) / size * 2.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    for f in range(frames):
        t = f / (frames - 1)
        fade = 1.0 - 0.55 * (t ** 1.6)
        # Sharp 4-point primary star + 45-deg secondary rays
        primary_star = (
            np.exp(-np.abs(dx) / (0.095 - 0.03 * t)) * np.exp(-np.abs(dy) / (0.68 + 0.22 * t))
            + np.exp(-np.abs(dy) / (0.095 - 0.03 * t)) * np.exp(-np.abs(dx) / (0.68 + 0.22 * t))
        )
        rot_x = (dx + dy) * 0.7071
        rot_y = (dy - dx) * 0.7071
        secondary_star = (
            np.exp(-np.abs(rot_x) / 0.065) * np.exp(-np.abs(rot_y) / (0.42 + 0.14 * t))
            + np.exp(-np.abs(rot_y) / 0.065) * np.exp(-np.abs(rot_x) / (0.42 + 0.14 * t))
        ) * 0.65
        ring_r = 0.22 + 0.62 * t
        ring = np.exp(-((dist - ring_r) / 0.065) ** 2) * (0.85 - 0.45 * t) * (0.8 + 0.2 * np.cos(ang * 8.0))
        core = np.exp(-(dist / 0.22) ** 2)

        energy = np.clip((primary_star + secondary_star + ring + core) * fade, 0.0, 1.5)
        rgb = lerp_rgb((150, 110, 255), (87, 172, 255), np.clip(1.0 - dist * 0.8, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (140, 245, 255), np.clip(ring + secondary_star, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core + primary_star * 0.75, 0.0, 1.0))
        alpha = np.clip(energy, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)

    return png_bytes(sheet)


def build_vfx_font_texture() -> bytes:
    """128x64 white-based alpha atlas for shader-driven world VFX glyphs (U+E600 ring, U+E601 flare)."""
    w, h = 128, 64
    rgba = np.zeros((h, w, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:64, 0:64]
    dx = (xx + 0.5) / 32.0 - 1.0
    dy = (yy + 0.5) / 32.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    # Glyph 0 (left 64x64): Concentric astral shockwave ring with runes/ticks
    outer_ring = np.exp(-((dist - 0.80) / 0.075) ** 2)
    inner_ring = np.exp(-((dist - 0.56) / 0.045) ** 2) * 0.65
    rays = np.exp(-((dist - 0.68) / 0.16) ** 2) * np.power(0.5 + 0.5 * np.cos(ang * 12.0), 3.0) * 0.55
    alpha0 = np.clip(outer_ring + inner_ring + rays, 0.0, 1.0) * 255.0
    rgba[:, 0:64, 0:3] = 255.0
    rgba[:, 0:64, 3] = alpha0

    # Glyph 1 (right 64x64): Starlight energy flare / crescent wave
    star = (
        np.exp(-np.abs(dx) / 0.085) * np.exp(-np.abs(dy) / 0.78)
        + np.exp(-np.abs(dy) / 0.085) * np.exp(-np.abs(dx) / 0.78)
    )
    glow = np.exp(-(dist / 0.42) ** 2) * 0.75
    halo = np.exp(-((dist - 0.72) / 0.09) ** 2) * 0.50
    alpha1 = np.clip(star + glow + halo, 0.0, 1.0) * 255.0
    rgba[:, 64:128, 0:3] = 255.0
    rgba[:, 64:128, 3] = alpha1

    return png_bytes(rgba)


def build_slash_model(texture_key: str) -> dict:
    """Build a curved 110-degree 3D crescent ribbon around origin [8, 8, 8] extending along +Z."""
    elements = []
    segments = 10
    half_angle = 55.0
    r_inner = 6.2
    r_outer = 16.0
    r_mid = (r_inner + r_outer) / 2.0
    radial_depth = r_outer - r_inner

    for i in range(segments):
        a0 = -half_angle + (2.0 * half_angle) * i / segments
        a1 = -half_angle + (2.0 * half_angle) * (i + 1) / segments
        amid = (a0 + a1) / 2.0
        # Minecraft JSON element rotation only accepts multiples of 22.5 in older formats,
        # OR arbitrary angles in 1.21.11+ (format >= 75). Wait: 1.21.11 still prefers [-45, 45] or arbitrary?
        # Use exact chord segments positioned at (x, z) with rotation clamped to [-45, 45] around each segment center!
        rad = math.radians(amid)
        chord_w = 2.0 * r_outer * math.sin(math.radians((a1 - a0) / 2.0)) * 1.12
        cx = 8.0 + r_mid * math.sin(rad)
        cz = 8.0 + r_mid * math.cos(rad)
        # Keep rotation angle strictly within [-45, 45] for maximum compatibility across 1.21.11-26.3
        rot_angle = max(-45.0, min(45.0, round(amid, 2)))
        u0 = round(16.0 * i / segments, 3)
        u1 = round(16.0 * (i + 1) / segments, 3)

        # Horizontal main crescent ribbon
        elements.append({
            "from": [round(cx - chord_w / 2.0, 3), 7.92, round(cz - radial_depth / 2.0, 3)],
            "to": [round(cx + chord_w / 2.0, 3), 8.08, round(cz + radial_depth / 2.0, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [round(cx, 3), 8.0, round(cz, 3)], "axis": "y", "angle": rot_angle},
            "faces": {
                "up": {"uv": [u0, 0.0, u1, 16.0], "texture": "#blade"},
                "down": {"uv": [u0, 0.0, u1, 16.0], "texture": "#blade"},
            },
        })

        # Vertical outer blade crest for 3D volume from eye-level and side angles
        ex = 8.0 + (r_outer - 0.6) * math.sin(rad)
        ez = 8.0 + (r_outer - 0.6) * math.cos(rad)
        crest_h = 1.65 * math.sin(math.pi * (i + 0.5) / segments) + 0.35
        elements.append({
            "from": [round(ex - chord_w / 2.0, 3), round(8.0 - crest_h / 2.0, 3), round(ez - 0.06, 3)],
            "to": [round(ex + chord_w / 2.0, 3), round(8.0 + crest_h / 2.0, 3), round(ez + 0.06, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [round(ex, 3), 8.0, round(ez, 3)], "axis": "y", "angle": rot_angle},
            "faces": {
                "north": {"uv": [u0, 10.0, u1, 16.0], "texture": "#blade"},
                "south": {"uv": [u0, 10.0, u1, 16.0], "texture": "#blade"},
            },
        })

    return {
        "ambientocclusion": False,
        "textures": {"blade": texture_key, "particle": texture_key},
        "display": {"fixed": {"rotation": [0, 180, 0], "scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_thrust_model() -> dict:
    """Build a 1-block-long piercing starlight lance along +Z from [8, 8, 8] to [8, 8, 24]."""
    tex = "astralrecord:item/skill/astral_edge_thrust"
    elements = []
    # Four intersecting longitudinal planes (0, 45, 90, -45 deg around Z)
    for angle in (0.0, 45.0, -45.0):
        elements.append({
            "from": [2.0, 7.95, 8.0],
            "to": [14.0, 8.05, 24.0],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 16.0], "axis": "z", "angle": angle},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#beam"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#beam"},
            },
        })
    elements.append({
        "from": [7.95, 2.0, 8.0],
        "to": [8.05, 14.0, 24.0],
        "shade": False,
        "light_emission": 15,
        "faces": {
            "west": {"uv": [0, 0, 16, 16], "texture": "#beam", "rotation": 90},
            "east": {"uv": [0, 0, 16, 16], "texture": "#beam", "rotation": 270},
        },
    })
    return {
        "ambientocclusion": False,
        "textures": {"beam": tex, "particle": tex},
        "display": {"fixed": {"rotation": [0, 180, 0], "scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_impact_model() -> dict:
    """Build a 3D multi-plane astral starburst centered at [8, 8, 8]."""
    tex = "astralrecord:item/skill/astral_edge_impact"
    elements = [
        {
            "from": [0.0, 0.0, 7.95],
            "to": [16.0, 16.0, 8.05],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#star"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#star"},
            },
        },
        {
            "from": [7.95, 0.0, 0.0],
            "to": [8.05, 16.0, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "west": {"uv": [0, 0, 16, 16], "texture": "#star"},
                "east": {"uv": [0, 0, 16, 16], "texture": "#star"},
            },
        },
        {
            "from": [0.0, 7.95, 0.0],
            "to": [16.0, 8.05, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#star"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#star"},
            },
        },
        {
            "from": [1.5, 1.5, 7.95],
            "to": [14.5, 14.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": 45.0},
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#star"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#star"},
            },
        },
    ]
    return {
        "ambientocclusion": False,
        "textures": {"star": tex, "particle": tex},
        "display": {"fixed": {"scale": [1, 1, 1]}},
        "elements": elements,
    }


def item_def(model_id: str) -> dict:
    return {"model": {"type": "minecraft:model", "model": model_id}}


def anim_mcmeta(frametime: int = 1) -> dict:
    return {"animation": {"interpolate": True, "frametime": frametime}}


def vfx_font_def() -> dict:
    return {
        "providers": [
            {
                "type": "bitmap",
                "file": "astralrecord:font/skill_vfx.png",
                "ascent": 14,
                "height": 16,
                "chars": ["\uE600\uE601"],
            }
        ]
    }


def generate_all() -> dict[Path, bytes]:
    files: dict[Path, bytes] = {}
    tex_dir = ASSETS / "textures" / "item" / "skill"
    model_dir = ASSETS / "models" / "skill"
    item_dir = ASSETS / "items"
    font_dir = ASSETS / "font"
    font_tex_dir = ASSETS / "textures" / "font"

    files[tex_dir / "astral_edge_slash.png"] = build_slash_texture(trail=False)
    files[tex_dir / "astral_edge_slash.png.mcmeta"] = json_bytes(anim_mcmeta(1))
    files[tex_dir / "astral_edge_slash_trail.png"] = build_slash_texture(trail=True)
    files[tex_dir / "astral_edge_slash_trail.png.mcmeta"] = json_bytes(anim_mcmeta(1))
    files[tex_dir / "astral_edge_thrust.png"] = build_thrust_texture()
    files[tex_dir / "astral_edge_thrust.png.mcmeta"] = json_bytes(anim_mcmeta(1))
    files[tex_dir / "astral_edge_impact.png"] = build_impact_texture()
    files[tex_dir / "astral_edge_impact.png.mcmeta"] = json_bytes(anim_mcmeta(1))

    files[model_dir / "astral_edge_slash.json"] = json_bytes(
        build_slash_model("astralrecord:item/skill/astral_edge_slash"))
    files[model_dir / "astral_edge_slash_trail.json"] = json_bytes(
        build_slash_model("astralrecord:item/skill/astral_edge_slash_trail"))
    files[model_dir / "astral_edge_thrust.json"] = json_bytes(build_thrust_model())
    files[model_dir / "astral_edge_impact.json"] = json_bytes(build_impact_model())

    files[item_dir / "skill_astral_edge_slash.json"] = json_bytes(item_def("astralrecord:skill/astral_edge_slash"))
    files[item_dir / "skill_astral_edge_slash_trail.json"] = json_bytes(
        item_def("astralrecord:skill/astral_edge_slash_trail"))
    files[item_dir / "skill_astral_edge_thrust.json"] = json_bytes(item_def("astralrecord:skill/astral_edge_thrust"))
    files[item_dir / "skill_astral_edge_impact.json"] = json_bytes(item_def("astralrecord:skill/astral_edge_impact"))

    files[font_dir / "skill_vfx.json"] = json_bytes(vfx_font_def())
    files[font_tex_dir / "skill_vfx.png"] = build_vfx_font_texture()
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
