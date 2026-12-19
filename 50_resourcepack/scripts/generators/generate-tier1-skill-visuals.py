"""Generate Java-edition 3D models and animated textures for Tier 1 class skills
(Hunter, Mage, Swordsman).

  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-tier1-skill-visuals.py
  uv run --no-project --python 3.12 --with pillow==13.0.0 --with numpy==2.2.6 \
      python scripts/generators/generate-tier1-skill-visuals.py --check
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


# ============================================================================
# テクスチャ生成器（補間アニメーション付き高精細 RGBA スプライトシート）
# ============================================================================


def build_ribbon_texture(c_deep, c_mid, c_bright, frames: int, seed: int, size: int = 128, double_edge: bool = False) -> bytes:
    """Flowing crescent / flame / siphon ribbon texture with bright core and sparkling streaks."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size
    v = (yy + 0.5) / size
    rng = np.random.default_rng(seed)
    sparks = [(rng.uniform(0.08, 0.94), rng.uniform(0.18, 0.92), rng.uniform(0.015, 0.038)) for _ in range(28)]

    for f in range(frames):
        phase = f / frames
        arc_env = np.power(np.clip(u / 0.78, 0.0, 1.0), 1.05) * np.power(np.clip((1.0 - u) / 0.14, 0.0, 1.0), 0.55)
        edge = np.exp(-((v - 0.88) / 0.075) ** 2)
        if double_edge:
            edge = np.maximum(edge, np.exp(-((v - 0.52) / 0.08) ** 2) * 0.85)
        body = np.exp(-((v - 0.58) / 0.24) ** 2) * 0.78
        mist = np.exp(-((v - 0.26) / 0.22) ** 2) * 0.36
        wave = 0.65 + 0.35 * np.sin((u * 6.0 - phase * 2.0) * math.tau + v * 7.0)
        intensity = arc_env * (edge * 1.45 + body * wave + mist)

        rgb = lerp_rgb(c_deep, c_mid, np.clip((v - 0.12) / 0.45, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip((v - 0.54) / 0.26, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(edge * 1.15 * arc_env, 0.0, 1.0))

        mote = np.zeros_like(u)
        for sx, sy, sr in sparks:
            du = ((u - (sx + phase * 0.45) + 0.5) % 1.0) - 0.5
            dv = v - sy
            mote += np.exp(-((du * du + dv * dv) / (sr * sr))) * arc_env
        mote = np.clip(mote, 0.0, 1.0)
        rgb = lerp_rgb(rgb, (255, 255, 255), mote * 0.85)
        alpha = np.clip((intensity + mote * 0.55) * 0.96, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_arrow_texture(c_deep, c_mid, c_bright, frames: int, zigzag: bool = False, size: int = 128) -> bytes:
    """High-tier arrow / beam / siphon shaft texture with tapered head and spiral energy veins."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    u = (xx + 0.5) / size
    v = (yy + 0.5) / size

    for f in range(frames):
        phase = f / frames
        center_u = 0.5
        if zigzag:
            center_u = (
                0.5
                + 0.15 * np.sin((v * 5.0 + phase * 2.0) * math.tau)
                + 0.08 * np.sin((v * 11.0 - phase * 3.0) * math.tau)
            )
        r = np.abs(u - center_u) * 2.0
        length_env = np.clip(v / 0.08, 0.0, 1.0) * np.clip((1.0 - v) / 0.06, 0.0, 1.0)
        # Arrowhead flare near v=0.86 and tail fletching near v=0.18
        head = 0.34 * np.exp(-((v - 0.86) / 0.10) ** 2) if not zigzag else 0.04
        fletch = 0.22 * np.exp(-((v - 0.16) / 0.11) ** 2) if not zigzag else 0.0
        width = 0.22 + head + fletch
        core = np.exp(-(r / (width * 0.36)) ** 2)
        halo = np.exp(-(r / (width * 1.38)) ** 2)
        spiral = 0.72 + 0.28 * np.sin((v * 5.0 - phase * 2.0) * math.tau + u * 8.0)

        rgb = lerp_rgb(c_deep, c_mid, np.clip(1.0 - r * 0.85, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(halo * spiral, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core * 1.25, 0.0, 1.0))
        alpha = np.clip(length_env * (core * 1.25 + halo * 0.72 * spiral), 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_orb_texture(c_deep, c_mid, c_bright, frames: int, crystalline: bool = False, size: int = 64) -> bytes:
    """Swirling elemental orb / energy core texture (fireball, frost ball, sparking orb)."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    dx = (xx + 0.5) / size * 2.0 - 1.0
    dy = (yy + 0.5) / size * 2.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    for f in range(frames):
        phase = f / frames
        swirl = 0.5 + 0.5 * np.sin(ang * (6.0 if crystalline else 4.0) + dist * 6.5 - phase * math.tau * 2.0)
        core = np.exp(-(dist / 0.34) ** 2)
        corona = np.exp(-((dist - 0.54) / 0.22) ** 2) * (0.65 + 0.35 * swirl)
        facet = np.exp(-((dist - 0.72) / 0.12) ** 2) * (0.4 + 0.6 * np.abs(np.cos(ang * 3.0 + phase * math.tau))) if crystalline else 0.0
        outer = np.clip(1.0 - dist, 0.0, 1.0)

        energy = np.clip((core * 1.35 + corona * 1.05 + facet * 0.8) * np.power(outer, 0.35), 0.0, 1.5)
        rgb = lerp_rgb(c_deep, c_mid, np.clip(1.0 - dist * 0.65, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(corona + facet, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core * 1.15, 0.0, 1.0))
        alpha = np.clip(energy, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_magic_circle_texture(c_deep, c_mid, c_bright, frames: int, spokes: int = 8, size: int = 128) -> bytes:
    """Ornate Tier-1 magic circle / crest / aegis sigil texture with rotating runes."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    dx = (xx + 0.5) / size * 2.0 - 1.0
    dy = (yy + 0.5) / size * 2.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    for f in range(frames):
        phase = f / frames
        rot = phase * math.tau
        outer_ring = np.exp(-((dist - 0.86) / 0.048) ** 2)
        inner_ring = np.exp(-((dist - 0.58) / 0.036) ** 2)
        rune_band = (
            np.exp(-((dist - 0.72) / 0.075) ** 2)
            * (0.5 + 0.5 * np.sin(ang * spokes * 2.0 + rot * 2.0))
            * (0.6 + 0.4 * np.cos(ang * spokes - rot))
        )
        star_spokes = (
            np.exp(-((dist - 0.45) / 0.28) ** 2)
            * np.power(np.maximum(0.0, np.cos(ang * spokes * 0.5 + rot)), 6.0)
        )
        soft_fill = np.exp(-(dist / 0.78) ** 2) * 0.28 * (0.8 + 0.2 * np.sin(rot + dist * 6.0))
        pulse = 0.88 + 0.12 * math.sin(rot)

        intensity = (outer_ring * 1.35 + inner_ring * 1.1 + rune_band * 0.95 + star_spokes * 0.85 + soft_fill) * pulse
        rgb = lerp_rgb(c_deep, c_mid, np.clip(soft_fill * 2.0 + rune_band, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(outer_ring + inner_ring + star_spokes, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(outer_ring * 0.85 + inner_ring * 0.65, 0.0, 1.0))
        alpha = np.clip(intensity, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


def build_burst_texture(c_deep, c_mid, c_bright, frames: int, ring_heavy: bool = False, spikes: int = 10, size: int = 64) -> bytes:
    """High-impact radial burst / shatter / crater shockwave texture."""
    sheet = np.zeros((size * frames, size, 4), dtype=np.float32)
    yy, xx = np.mgrid[0:size, 0:size]
    dx = (xx + 0.5) / size * 2.0 - 1.0
    dy = (yy + 0.5) / size * 2.0 - 1.0
    dist = np.sqrt(dx * dx + dy * dy)
    ang = np.arctan2(dy, dx)

    for f in range(frames):
        t = f / max(1, frames - 1)
        fade = 1.0 - 0.48 * (t ** 1.4)
        star = (
            np.exp(-np.abs(dx) / (0.095 - 0.025 * t)) * np.exp(-np.abs(dy) / (0.72 + 0.22 * t))
            + np.exp(-np.abs(dy) / (0.095 - 0.025 * t)) * np.exp(-np.abs(dx) / (0.72 + 0.22 * t))
        )
        ring_r = 0.22 + 0.64 * t
        ring = np.exp(-((dist - ring_r) / (0.105 if ring_heavy else 0.068)) ** 2) * (1.0 - 0.30 * t)
        rays = np.exp(-((dist - ring_r * 0.82) / 0.19) ** 2) * (0.5 + 0.5 * np.cos(ang * spikes + t * 3.0)) * 0.65
        core = np.exp(-(dist / (0.38 if ring_heavy else 0.24)) ** 2)

        energy = np.clip(((ring * 1.35 + core * 1.15 + rays) if ring_heavy else (star + ring * 1.1 + core + rays * 0.65)) * fade, 0.0, 1.5)
        rgb = lerp_rgb(c_deep, c_mid, np.clip(1.0 - dist * 0.72, 0.0, 1.0))
        rgb = lerp_rgb(rgb, c_bright, np.clip(ring + rays, 0.0, 1.0))
        rgb = lerp_rgb(rgb, (255, 255, 255), np.clip(core + (0.0 if ring_heavy else star * 0.75), 0.0, 1.0))
        alpha = np.clip(energy, 0.0, 1.0) * 255.0
        sheet[f * size:(f + 1) * size] = np.concatenate([rgb, alpha[..., None]], axis=-1)
    return png_bytes(sheet)


# ============================================================================
# 3D カスタムモデル生成器（全要素 shade: false, light_emission: 15）
# ============================================================================


def build_horizontal_slash_model(texture_key: str, half_angle: float = 65.0, segments: int = 10, r_inner: float = 5.5, r_outer: float = 16.0) -> dict:
    """Rich curved horizontal slash arc with outer energy crest along +Z (fixed Y180)."""
    elements = []
    r_mid = (r_inner + r_outer) / 2.0
    depth = r_outer - r_inner
    for i in range(segments):
        a0 = -half_angle + (2.0 * half_angle) * i / segments
        a1 = -half_angle + (2.0 * half_angle) * (i + 1) / segments
        amid = (a0 + a1) / 2.0
        rad = math.radians(amid)
        chord = 2.0 * r_outer * math.sin(math.radians((a1 - a0) / 2.0)) * 1.16
        cx = 8.0 + r_mid * math.sin(rad)
        cz = 8.0 + r_mid * math.cos(rad)
        rot = max(-45.0, min(45.0, round(amid, 2)))
        u0 = round(16.0 * i / segments, 3)
        u1 = round(16.0 * (i + 1) / segments, 3)
        elements.append({
            "from": [round(cx - chord / 2.0, 3), 7.90, round(cz - depth / 2.0, 3)],
            "to": [round(cx + chord / 2.0, 3), 8.10, round(cz + depth / 2.0, 3)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [round(cx, 3), 8.0, round(cz, 3)], "axis": "y", "angle": rot},
            "faces": {
                "up": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex"},
                "down": {"uv": [u0, 0.0, u1, 16.0], "texture": "#tex"},
            },
        })
        # Outer raised blade rim for 3D depth
        ex = 8.0 + (r_outer - 0.6) * math.sin(rad)
        ez = 8.0 + (r_outer - 0.6) * math.cos(rad)
        rim_h = 2.4 * math.sin(math.pi * (i + 0.5) / segments) + 0.5
        elements.append({
            "from": [round(ex - chord / 2.0, 3), round(8.0 - rim_h / 2.0, 3), round(ez - 0.06, 3)],
            "to": [round(ex + chord / 2.0, 3), round(8.0 + rim_h / 2.0, 3), round(ez + 0.06, 3)],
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


def build_vertical_arc_model(texture_key: str) -> dict:
    """Vertical overhead cleave crescent along +Z/Y with double-layered flame ridge."""
    elements = []
    segments = 9
    r_inner, r_outer = 5.8, 16.0
    r_mid = (r_inner + r_outer) / 2.0
    depth = r_outer - r_inner
    for i in range(segments):
        a0 = -45.0 + 90.0 * i / segments
        a1 = -45.0 + 90.0 * (i + 1) / segments
        amid = (a0 + a1) / 2.0
        rad = math.radians(amid)
        chord = 2.0 * r_outer * math.sin(math.radians((a1 - a0) / 2.0)) * 1.18
        cy = 8.0 + r_mid * math.sin(rad)
        cz = 8.0 + r_mid * math.cos(rad)
        rot = max(-45.0, min(45.0, round(-amid, 2)))
        u0 = round(16.0 * i / segments, 3)
        u1 = round(16.0 * (i + 1) / segments, 3)
        elements.append({
            "from": [7.84, round(cy - chord / 2.0, 3), round(cz - depth / 2.0, 3)],
            "to": [8.16, round(cy + chord / 2.0, 3), round(cz + depth / 2.0, 3)],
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


def build_heavy_arrow_model(texture_key: str, centered: bool = True) -> dict:
    """4-plane intersecting arrow / beam + angled fin wings along +Z (fixed Y180)."""
    z0, z1 = (0.0, 16.0) if centered else (8.0, 24.0)
    z_mid = (z0 + z1) / 2.0
    elements = []
    for angle in (0.0, 45.0, -45.0):
        elements.append({
            "from": [1.5, 7.95, z0],
            "to": [14.5, 8.05, z1],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, z_mid], "axis": "z", "angle": angle},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        })
    elements.append({
        "from": [7.95, 1.5, z0],
        "to": [8.05, 14.5, z1],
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


def build_elemental_orb_model(texture_key: str) -> dict:
    """Multi-plane 3D elemental sphere with crossed tilted rings for volumetric look."""
    elements = [
        {
            "from": [0.5, 7.95, 0.5],
            "to": [15.5, 8.05, 15.5],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [0.5, 0.5, 7.95],
            "to": [15.5, 15.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [7.95, 0.5, 0.5],
            "to": [8.05, 15.5, 15.5],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "west": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "east": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [0.0, 7.95, 0.0],
            "to": [16.0, 8.05, 16.0],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "x", "angle": 45.0},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [0.0, 7.95, 0.0],
            "to": [16.0, 8.05, 16.0],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "z", "angle": -45.0},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
    ]
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_magic_circle_model(texture_key: str, with_curtain: bool = True) -> dict:
    """Ornate floor magic circle with optional rising translucent light-wall petals."""
    elements = [
        # Main horizontal sigil disc
        {
            "from": [0.0, 0.4, 0.0],
            "to": [16.0, 0.52, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        # Floating secondary smaller upper ring
        {
            "from": [2.2, 4.2, 2.2],
            "to": [13.8, 4.3, 13.8],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 4.25, 8.0], "axis": "y", "angle": 22.5},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
    ]
    if with_curtain:
        # 4 upright cross-curtains rising from the magic circle
        for angle in (0.0, 45.0, -45.0):
            elements.append({
                "from": [1.0, 0.5, 7.95],
                "to": [15.0, 10.5, 8.05],
                "shade": False,
                "light_emission": 15,
                "rotation": {"origin": [8.0, 5.5, 8.0], "axis": "y", "angle": angle},
                "faces": {
                    "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                    "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                },
            })
        elements.append({
            "from": [7.95, 0.5, 1.0],
            "to": [8.05, 10.5, 15.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "west": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "east": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        })
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_vortex_column_model(texture_key: str) -> dict:
    """Multi-tiered tapered 3D tornado / blizzard vortex column with rising spiral rings."""
    elements = []
    tiers = [
        (0.5, 5.5, 0.0),
        (4.0, 7.0, 22.5),
        (8.0, 8.2, 45.0),
        (12.2, 9.2, -22.5),
    ]
    for y_pos, half_w, angle in tiers:
        x0, x1 = max(0.0, 8.0 - half_w), min(16.0, 8.0 + half_w)
        elements.append({
            "from": [round(x0, 2), round(y_pos, 2), round(x0, 2)],
            "to": [round(x1, 2), round(y_pos + 0.14, 2), round(x1, 2)],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, round(y_pos, 2), 8.0], "axis": "y", "angle": angle},
            "faces": {
                "up": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "down": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        })
    # Central vertical spiral blades
    for angle in (0.0, 45.0, -45.0):
        elements.append({
            "from": [1.2, 0.4, 7.94],
            "to": [14.8, 15.6, 8.06],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": angle},
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        })
    elements.append({
        "from": [7.94, 0.4, 1.2],
        "to": [8.06, 15.6, 14.8],
        "shade": False,
        "light_emission": 15,
        "faces": {
            "west": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            "east": {"uv": [0, 0, 16, 16], "texture": "#tex"},
        },
    })
    return {
        "ambientocclusion": False,
        "textures": {"tex": texture_key, "particle": texture_key},
        "display": {"fixed": {"scale": [1, 1, 1]}},
        "elements": elements,
    }


def build_burst_model(texture_key: str, floor_ring: bool = False) -> dict:
    """3D multi-plane burst / shatter / crater shockwave dome centered at [8, 8, 8]."""
    y0 = 7.5 if floor_ring else 0.0
    y1 = 15.5 if floor_ring else 16.0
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
            "from": [0.0, y0, 7.95],
            "to": [16.0, y1, 8.05],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [7.95, y0, 0.0],
            "to": [8.05, y1, 16.0],
            "shade": False,
            "light_emission": 15,
            "faces": {
                "west": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "east": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [1.0, y0, 7.95],
            "to": [15.0, y1 - 0.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": 45.0},
            "faces": {
                "north": {"uv": [0, 0, 16, 16], "texture": "#tex"},
                "south": {"uv": [0, 0, 16, 16], "texture": "#tex"},
            },
        },
        {
            "from": [1.0, y0, 7.95],
            "to": [15.0, y1 - 0.5, 8.05],
            "shade": False,
            "light_emission": 15,
            "rotation": {"origin": [8.0, 8.0, 8.0], "axis": "y", "angle": -45.0},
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


# ============================================================================
# Tier 1 職業スキル 3D モデル定義（Hunter / Mage / Swordsman 計 24 種）
# ============================================================================

SPECS = (
    # --- Hunter (7) ---
    ("hunter_arrow_rain_shaft", lambda t: build_heavy_arrow_model(t, centered=True),
     lambda: build_arrow_texture((32, 148, 86), (112, 232, 138), (248, 242, 152), 6)),
    ("hunter_build_up_crest", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((185, 132, 24), (248, 206, 68), (255, 248, 186), 8, spokes=6)),
    ("hunter_crash_arrow_bolt", lambda t: build_heavy_arrow_model(t, centered=True),
     lambda: build_arrow_texture((28, 92, 198), (74, 188, 255), (222, 248, 255), 6)),
    ("hunter_crash_arrow_shatter", lambda t: build_burst_model(t, floor_ring=False),
     lambda: build_burst_texture((28, 98, 212), (92, 204, 255), (235, 250, 255), 6, ring_heavy=False, spikes=12)),
    ("hunter_fade_shot_pellet", lambda t: build_heavy_arrow_model(t, centered=True),
     lambda: build_arrow_texture((120, 178, 164), (195, 242, 232), (248, 255, 252), 6)),
    ("hunter_heal_arrow_bolt", lambda t: build_heavy_arrow_model(t, centered=True),
     lambda: build_arrow_texture((34, 168, 108), (118, 245, 172), (235, 255, 218), 6)),
    ("hunter_heal_arrow_zone", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((26, 142, 92), (98, 235, 162), (235, 255, 224), 8, spokes=8)),

    # --- Mage (9) ---
    ("mage_blink_rift", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((108, 42, 215), (186, 118, 255), (236, 228, 255), 6, spokes=6)),
    ("mage_fireball_orb", lambda t: build_elemental_orb_model(t),
     lambda: build_orb_texture((192, 34, 18), (255, 114, 26), (255, 232, 118), 6, crystalline=False)),
    ("mage_fireball_explosion", lambda t: build_burst_model(t, floor_ring=True),
     lambda: build_burst_texture((188, 30, 16), (255, 108, 24), (255, 230, 122), 8, ring_heavy=True, spikes=12)),
    ("mage_frost_ball_orb", lambda t: build_elemental_orb_model(t),
     lambda: build_orb_texture((36, 112, 214), (112, 216, 255), (232, 252, 255), 6, crystalline=True)),
    ("mage_frost_ball_shatter", lambda t: build_burst_model(t, floor_ring=False),
     lambda: build_burst_texture((42, 124, 225), (132, 226, 255), (242, 254, 255), 6, ring_heavy=False, spikes=6)),
    ("mage_frost_blizzard_vortex", lambda t: build_vortex_column_model(t),
     lambda: build_magic_circle_texture((48, 138, 232), (146, 228, 255), (242, 252, 255), 8, spokes=6)),
    ("mage_heal_aura_ring", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((186, 82, 168), (248, 162, 224), (255, 240, 248), 8, spokes=8)),
    ("mage_sparking_orb", lambda t: build_elemental_orb_model(t),
     lambda: build_orb_texture((62, 118, 245), (235, 224, 78), (255, 255, 198), 6, crystalline=True)),
    ("mage_sparking_arc", lambda t: build_heavy_arrow_model(t, centered=False),
     lambda: build_arrow_texture((68, 132, 252), (245, 232, 86), (255, 255, 212), 6, zigzag=True)),

    # --- Swordsman (8) ---
    ("swordsman_bastion_aegis", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((36, 108, 208), (108, 208, 255), (240, 248, 255), 8, spokes=6)),
    ("swordsman_bastion_counter", lambda t: build_horizontal_slash_model(t, half_angle=60.0, segments=10),
     lambda: build_ribbon_texture((34, 112, 218), (118, 212, 255), (255, 242, 178), 6, 0x6B1, double_edge=True)),
    ("swordsman_roar_wave", lambda t: build_magic_circle_model(t, with_curtain=True),
     lambda: build_magic_circle_texture((24, 96, 132), (68, 186, 208), (232, 244, 212), 8, spokes=10)),
    ("swordsman_exept_stamp_crater", lambda t: build_burst_model(t, floor_ring=True),
     lambda: build_burst_texture((175, 58, 18), (245, 146, 36), (255, 232, 132), 8, ring_heavy=True, spikes=12)),
    ("swordsman_flame_rush_sweep", lambda t: build_horizontal_slash_model(t, half_angle=55.0, segments=10),
     lambda: build_ribbon_texture((188, 32, 18), (255, 118, 26), (255, 236, 128), 8, 0x6F1, double_edge=True)),
    ("swordsman_flame_rush_cleave", lambda t: build_vertical_arc_model(t),
     lambda: build_ribbon_texture((195, 28, 16), (255, 126, 28), (255, 242, 146), 8, 0x6F2, double_edge=True)),
    ("swordsman_shield_drain_arc", lambda t: build_horizontal_slash_model(t, half_angle=65.0, segments=10),
     lambda: build_ribbon_texture((22, 108, 184), (66, 208, 236), (218, 252, 255), 8, 0x6D1, double_edge=True)),
    ("swordsman_shield_drain_siphon", lambda t: build_heavy_arrow_model(t, centered=False),
     lambda: build_arrow_texture((24, 118, 198), (74, 224, 242), (226, 255, 255), 6)),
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
