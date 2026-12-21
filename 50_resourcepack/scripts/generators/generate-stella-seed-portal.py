"""Build and verify the translucent mystical Stella Seed celestial ring portal assets for Java and Bedrock."""

from __future__ import annotations

import argparse
import io
import json
import math
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
JAVA_ITEMS = Path("assets/astralrecord/items")
JAVA_MODELS = Path("assets/astralrecord/models/world")
JAVA_TEXTURES = Path("assets/astralrecord/textures/item/world")
BEDROCK = Path("bedrock")
BEDROCK_TEXTURES = BEDROCK / "textures/entity/world"
VERSIONS = Path("versions")

MODEL_ID = "stella_seed_portal"
FRAME_COUNT = 32
PORTAL_RECT = (16, 16, 80, 96)  # 64x80 px in 256x256 atlas
JAVA_STRIP_FRAME_HEIGHT = 128

PATCHES: dict[str, tuple[int, int, int, int]] = {
    "astral_glass_dark": (16, 112, 16, 16),
    "astral_crystal": (80, 112, 16, 16),
    "star_silver": (144, 156, 16, 16),
    "crystal_veil": (16, 200, 16, 16),
    "moon_gold": (16, 156, 16, 16),
    "seed_emissive": (80, 156, 8, 8),
    "cyan_emissive": (208, 156, 8, 8),
    "violet_emissive": (80, 200, 8, 8),
    "portal_edge": (144, 112, 8, 8),
    "crest_face": (208, 112, 24, 24),
    "crest_side": (208, 200, 8, 8),
}


@dataclass(frozen=True)
class Part:
    """One cuboid in Java item-model space (scale 2 in FIXED display; ground at y=8)."""

    origin: tuple[float, float, float]
    end: tuple[float, float, float]
    bone: str  # body | emissive | crest | crest_emissive | portal
    patch: str
    side_patch: str | None = None
    emissive: bool = False
    animated_portal: bool = False
    rotation_z: float = 0.0
    pivot: tuple[float, float, float] | None = None


def build_parts() -> list[Part]:
    """Define a slender, floating, translucent star-crystal astrolabe gate."""
    parts: list[Part] = []

    def add(
        x0: float,
        y0: float,
        z0: float,
        x1: float,
        y1: float,
        z1: float,
        bone: str,
        patch: str,
        *,
        side_patch: str | None = None,
        emissive: bool = False,
        animated_portal: bool = False,
        rotation_z: float = 0.0,
        pivot: tuple[float, float, float] | None = None,
    ) -> None:
        parts.append(
            Part(
                (round(x0, 4), round(y0, 4), round(z0, 4)),
                (round(x1, 4), round(y1, 4), round(z1, 4)),
                bone,
                patch,
                side_patch=side_patch,
                emissive=emissive,
                animated_portal=animated_portal,
                rotation_z=rotation_z,
                pivot=None if pivot is None else (round(pivot[0], 4), round(pivot[1], 4), round(pivot[2], 4)),
            )
        )

    def add_sym(
        x0: float,
        y0: float,
        z0: float,
        x1: float,
        y1: float,
        z1: float,
        bone: str,
        patch: str,
        *,
        side_patch: str | None = None,
        emissive: bool = False,
        rotation_z: float = 0.0,
        pivot: tuple[float, float, float] | None = None,
    ) -> None:
        add(
            x0,
            y0,
            z0,
            x1,
            y1,
            z1,
            bone,
            patch,
            side_patch=side_patch,
            emissive=emissive,
            rotation_z=rotation_z,
            pivot=pivot,
        )
        mirrored_pivot = None if pivot is None else (16.0 - pivot[0], pivot[1], pivot[2])
        add(
            16.0 - x1,
            y0,
            z0,
            16.0 - x0,
            y1,
            z1,
            bone,
            patch,
            side_patch=side_patch,
            emissive=emissive,
            rotation_z=-rotation_z,
            pivot=mirrored_pivot,
        )

    # 1. Slender Floating Astral Rune Dais (lightweight luminous threshold instead of heavy stone)
    add(1.2, 8.05, 6.9, 14.8, 8.32, 9.1, "body", "astral_glass_dark")
    add(2.4, 8.32, 7.2, 13.6, 8.5, 8.8, "body", "moon_gold")
    add(3.0, 8.48, 7.55, 13.0, 8.62, 8.45, "emissive", "cyan_emissive", emissive=True)

    # 2. Slender Translucent Star-Crystal Inner Ring (12-sided ethereal halo centered at x=8.0, y=18.2)
    # Bottom luminous cradle arc
    add(3.6, 9.15, 7.35, 12.4, 9.85, 8.65, "body", "astral_crystal")
    add(4.0, 9.75, 7.5, 12.0, 10.02, 8.5, "emissive", "cyan_emissive", emissive=True)

    # Lower diagonal crystal arcs
    add_sym(
        -0.55,
        10.2,
        7.35,
        0.55,
        15.2,
        8.65,
        "body",
        "astral_crystal",
        rotation_z=-36.0,
        pivot=(0.0, 12.7, 8.0),
    )
    add_sym(
        0.1,
        10.45,
        7.48,
        0.48,
        14.95,
        8.52,
        "emissive",
        "seed_emissive",
        emissive=True,
        rotation_z=-36.0,
        pivot=(0.0, 12.7, 8.0),
    )

    # Side vertical slender crystal ribs + moon-gold filigree trim
    add_sym(-1.85, 14.6, 7.35, -0.8, 21.8, 8.65, "body", "star_silver")
    add_sym(-2.12, 15.2, 7.62, -1.72, 21.2, 8.38, "body", "moon_gold")
    add_sym(-0.92, 14.8, 7.45, -0.56, 21.6, 8.55, "emissive", "cyan_emissive", emissive=True)

    # Upper diagonal crystal arcs
    add_sym(
        -0.55,
        21.2,
        7.35,
        0.55,
        26.2,
        8.65,
        "body",
        "astral_crystal",
        rotation_z=36.0,
        pivot=(0.0, 23.7, 8.0),
    )
    add_sym(
        0.1,
        21.45,
        7.48,
        0.48,
        25.95,
        8.52,
        "emissive",
        "violet_emissive",
        emissive=True,
        rotation_z=36.0,
        pivot=(0.0, 23.7, 8.0),
    )

    # Top ethereal crown bridge
    add(3.6, 26.55, 7.35, 12.4, 27.25, 8.65, "body", "star_silver")
    add(4.2, 27.25, 7.58, 11.8, 27.58, 8.42, "body", "moon_gold")
    add(4.0, 26.35, 7.5, 12.0, 26.62, 8.5, "emissive", "cyan_emissive", emissive=True)

    # 3. Detached Floating Orbital Halo Arcs & Crystal Shards (mystical weightless framing)
    # Outer left/right floating moon-gold crescent wings
    add_sym(-4.55, 17.55, 7.62, -3.25, 18.85, 8.38, "body", "moon_gold", rotation_z=45.0, pivot=(-3.9, 18.2, 8.0))
    add_sym(
        -4.25,
        17.85,
        7.48,
        -3.55,
        18.55,
        8.52,
        "emissive",
        "seed_emissive",
        emissive=True,
        rotation_z=45.0,
        pivot=(-3.9, 18.2, 8.0),
    )
    # Outer upper floating crystal shards (hovering in open air)
    add_sym(
        -2.7,
        23.2,
        7.65,
        -1.95,
        25.7,
        8.35,
        "body",
        "crystal_veil",
        rotation_z=32.0,
        pivot=(-2.32, 24.45, 8.0),
    )
    add_sym(
        -2.48,
        23.6,
        7.55,
        -2.18,
        25.3,
        8.45,
        "emissive",
        "violet_emissive",
        emissive=True,
        rotation_z=32.0,
        pivot=(-2.32, 24.45, 8.0),
    )
    # Outer lower floating crystal shards
    add_sym(
        -2.65,
        10.7,
        7.65,
        -1.95,
        13.1,
        8.35,
        "body",
        "crystal_veil",
        rotation_z=-32.0,
        pivot=(-2.3, 11.9, 8.0),
    )
    add_sym(
        -2.45,
        11.1,
        7.55,
        -2.15,
        12.7,
        8.45,
        "emissive",
        "cyan_emissive",
        emissive=True,
        rotation_z=-32.0,
        pivot=(-2.3, 11.9, 8.0),
    )

    # 4. Floating Luminous Stella Seed Prism at Apex (animated hover on Bedrock)
    add(7.0, 28.65, 7.45, 9.0, 30.65, 8.55, "crest", "moon_gold", rotation_z=45.0, pivot=(8.0, 29.65, 8.0))
    add(
        7.3,
        28.95,
        7.3,
        8.7,
        30.35,
        8.7,
        "crest_emissive",
        "seed_emissive",
        side_patch="cyan_emissive",
        emissive=True,
        rotation_z=45.0,
        pivot=(8.0, 29.65, 8.0),
    )
    # Delicate translucent star emblem floating at crown center
    add(6.65, 26.25, 7.18, 9.35, 28.55, 7.28, "emissive", "crest_face", side_patch="crest_side", emissive=True)
    add(6.65, 26.25, 8.72, 9.35, 28.55, 8.82, "emissive", "crest_face", side_patch="crest_side", emissive=True)

    # 5. Sheer Translucent Aurora & Starlight Portal Veil (smooth alpha on both Java & Bedrock)
    add(
        -0.55,
        9.85,
        7.88,
        16.55,
        26.55,
        8.12,
        "portal",
        "portal_edge",
        emissive=True,
        animated_portal=True,
    )

    return parts


def _fill_crystal_patch(
    atlas: np.ndarray,
    rect: tuple[int, int, int, int],
    base_rgb: tuple[int, int, int],
    light_rgb: tuple[int, int, int],
    dark_rgb: tuple[int, int, int],
    seed: int,
    *,
    alpha: int = 235,
    bevel: bool = False,
) -> None:
    x, y, w, h = rect
    rng = np.random.default_rng(seed)
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    base = np.array(base_rgb, dtype=float)
    light = np.array(light_rgb, dtype=float)
    dark = np.array(dark_rgb, dtype=float)
    for py in range(h):
        for px in range(w):
            shimmer = math.sin((px * 0.65 - py * 0.45) + seed) * 0.16 + (rng.random() - 0.5) * 0.14
            col = base * (1.0 - abs(shimmer)) + (light if shimmer >= 0 else dark) * abs(shimmer)
            if bevel:
                if px == 0 or py == 0:
                    col = col * 0.35 + light * 0.65
                elif px == w - 1 or py == h - 1:
                    col = col * 0.45 + dark * 0.55
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = alpha
    atlas[y : y + h, x : x + w] = patch


def _fill_moon_gold(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    hi = np.array([255, 246, 212], dtype=float)
    mid = np.array([224, 200, 146], dtype=float)
    lo = np.array([148, 130, 96], dtype=float)
    for py in range(h):
        for px in range(w):
            diag = 0.5 + 0.5 * math.sin(px * 0.55 + py * 0.45)
            col = mid * (1.0 - 0.4 * diag) + hi * (0.4 * diag)
            if px == 0 or py == 0:
                col = hi
            elif px == w - 1 or py == h - 1:
                col = lo
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 242
    atlas[y : y + h, x : x + w] = patch


def _fill_glow(
    atlas: np.ndarray,
    rect: tuple[int, int, int, int],
    core_rgb: tuple[int, int, int],
    edge_rgb: tuple[int, int, int],
    *,
    alpha_core: int = 236,
    alpha_edge: int = 165,
) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
    core = np.array(core_rgb, dtype=float)
    edge = np.array(edge_rgb, dtype=float)
    for py in range(h):
        for px in range(w):
            d = min(1.0, math.hypot((px - cx) / max(1.0, cx), (py - cy) / max(1.0, cy)))
            patch[py, px, :3] = np.clip(core * (1.0 - 0.65 * d) + edge * (0.65 * d), 0, 255)
            patch[py, px, 3] = int(round(alpha_core * (1.0 - d) + alpha_edge * d))
    atlas[y : y + h, x : x + w] = patch


def _fill_crest_patch(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
    for py in range(h):
        for px in range(w):
            d = math.hypot(px - cx, py - cy)
            if d > 10.6:
                continue
            if d >= 9.0:
                col = (242, 224, 174, 255)
            elif abs(px - cx) <= 1.15 or abs(py - cy) <= 1.15:
                col = (232, 255, 252, 255) if d < 6.8 else (154, 244, 255, 255)
            elif abs(abs(px - cx) - abs(py - cy)) <= 1.0 and d < 7.2:
                col = (196, 178, 255, 255)
            elif d <= 3.6:
                col = (246, 255, 255, 255)
            else:
                # 透かし星紋として内側を抜き、Java/Bedrock の entity_emissive_alpha 間で見た目を揃える
                col = (0, 0, 0, 0)
            patch[py, px] = col
    atlas[y : y + h, x : x + w] = patch


def build_base_atlas() -> np.ndarray:
    atlas = np.zeros((256, 256, 4), dtype=np.uint8)
    # Frosted astral crystal & star-silver translucent palette
    _fill_crystal_patch(atlas, PATCHES["astral_glass_dark"], (44, 68, 108), (118, 176, 228), (22, 34, 62), 301, alpha=205)
    _fill_crystal_patch(atlas, PATCHES["astral_crystal"], (86, 146, 198), (186, 236, 255), (42, 74, 118), 302, alpha=198, bevel=True)
    _fill_crystal_patch(atlas, PATCHES["star_silver"], (172, 206, 232), (242, 250, 255), (102, 132, 168), 303, alpha=232, bevel=True)
    _fill_crystal_patch(atlas, PATCHES["crystal_veil"], (112, 186, 236), (218, 248, 255), (68, 108, 168), 304, alpha=168, bevel=True)
    _fill_moon_gold(atlas, PATCHES["moon_gold"])
    _fill_glow(atlas, PATCHES["seed_emissive"], (236, 255, 248), (108, 246, 212), alpha_core=245, alpha_edge=180)
    _fill_glow(atlas, PATCHES["cyan_emissive"], (228, 254, 255), (96, 222, 255), alpha_core=242, alpha_edge=170)
    _fill_glow(atlas, PATCHES["violet_emissive"], (238, 226, 255), (156, 132, 255), alpha_core=240, alpha_edge=168)
    _fill_glow(atlas, PATCHES["portal_edge"], (164, 248, 255), (116, 172, 236), alpha_core=150, alpha_edge=64)
    _fill_crest_patch(atlas, PATCHES["crest_face"])
    _fill_glow(atlas, PATCHES["crest_side"], (244, 230, 182), (170, 208, 238), alpha_core=215, alpha_edge=145)

    x0, y0, x1, y1 = PORTAL_RECT
    v, u = np.mgrid[: (y1 - y0), : (x1 - x0)]
    ny, nx = (v - 39.5) / 38.0, (u - 31.5) / 30.0
    r = np.hypot(nx, ny)
    a = np.arctan2(ny, nx)
    swirl = (0.5 + 0.5 * np.cos(6.0 * r - 3.0 * a)) ** 3
    core = np.exp(-(r * r) / 0.28)
    base_rgb = (
        np.array([46.0, 118.0, 168.0])
        + swirl[:, :, None] * np.array([76.0, 128.0, 142.0])
        + core[:, :, None] * np.array([124.0, 164.0, 178.0])
    )
    ring_mask = np.clip((1.02 - r) * 6.0, 0.0, 1.0)
    atlas[y0:y1, x0:x1, :3] = np.clip(base_rgb, 0, 255).astype(np.uint8)
    atlas[y0:y1, x0:x1, 3] = np.clip(ring_mask * (42.0 + 78.0 * swirl + 70.0 * core), 0, 255).astype(np.uint8)
    return atlas


def portal_frame(base_rgb: np.ndarray, frame_index: int) -> np.ndarray:
    """Render one smooth, sheer translucent frame of the ethereal aurora-starlight veil."""
    v, u = np.mgrid[:80, :64]
    y, x = (v - 39.5) / 38.0, (u - 31.5) / 30.0
    r = np.hypot(x, y)
    a = np.arctan2(y, x)
    phase = frame_index / FRAME_COUNT * math.tau

    # Smooth circular boundary fade so the veil dissolves gently into the ring
    ring_mask = np.clip((1.01 - r) * 7.5, 0.0, 1.0)
    rim = np.exp(-((r - 0.91) / 0.065) ** 2) * ring_mask
    inner_halo = np.exp(-((r - 0.62) / 0.045) ** 2) * (0.45 + 0.35 * np.cos(6.0 * a - phase)) * ring_mask

    # Gossamer aurora spiral ribbons (pale ice-cyan, lavender-violet, seafoam)
    cyan_arm = (0.5 + 0.5 * np.cos(6.4 * r - 3.0 * a - phase)) ** 5
    cyan_arm *= np.minimum(1.0, r * 3.5) * ring_mask
    violet_arm = (0.5 + 0.5 * np.cos(5.2 * r + 2.0 * a + phase)) ** 5
    violet_arm *= np.minimum(1.0, r * 2.8) * ring_mask
    mint_veil = (0.5 + 0.5 * np.sin(8.0 * y + 1.4 * np.cos(3.2 * x) - phase)) ** 3 * ring_mask

    # Gentle expanding starlight ripple & luminous ethereal center mist
    pulse_r = 0.08 + 0.90 * (frame_index / FRAME_COUNT)
    pulse = np.exp(-((r - pulse_r) / 0.048) ** 2) * (math.sin(math.pi * frame_index / FRAME_COUNT) ** 1.35) * ring_mask
    core = np.exp(-(r * r) / 0.22) * (0.72 + 0.28 * math.sin(phase))

    color = (
        base_rgb.astype(float) * 0.22
        + np.array([62.0, 138.0, 188.0])
        + cyan_arm[:, :, None] * np.array([124.0, 232.0, 255.0])
        + violet_arm[:, :, None] * np.array([178.0, 152.0, 255.0])
        + mint_veil[:, :, None] * np.array([94.0, 224.0, 206.0])
        + inner_halo[:, :, None] * np.array([196.0, 242.0, 255.0])
        + pulse[:, :, None] * np.array([232.0, 252.0, 255.0])
        + core[:, :, None] * np.array([198.0, 246.0, 255.0])
        + rim[:, :, None] * np.array([164.0, 244.0, 255.0])
    )
    # Keep veil genuinely sheer (0.14..0.78) so the world behind shimmers through
    alpha = (
        0.13
        + 0.12 * mint_veil
        + 0.34 * cyan_arm
        + 0.26 * violet_arm
        + 0.22 * inner_halo
        + 0.30 * pulse
        + 0.34 * core
        + 0.56 * rim
    ) * ring_mask

    # Twinkling drifting starlight motes inside the translucent veil
    rng = np.random.default_rng(7731)
    for idx, (ang, rad0, offset, speed) in enumerate(
        zip(
            rng.uniform(0.0, math.tau, 34),
            rng.uniform(0.10, 0.88, 34),
            rng.uniform(0.0, math.tau, 34),
            rng.uniform(0.5, 1.5, 34),
        )
    ):
        theta = ang + phase * speed
        sx = int(round(31.5 + math.cos(theta) * rad0 * 28.0))
        sy = int(round(39.5 + math.sin(theta) * rad0 * 35.0))
        if 1 <= sx < 63 and 1 <= sy < 79:
            power = (0.5 + 0.5 * math.sin(phase + float(offset))) ** 2.0
            spark = np.array([248.0, 255.0, 255.0]) if idx % 3 != 0 else np.array([224.0, 208.0, 255.0])
            color[sy, sx] = np.maximum(color[sy, sx], spark * (0.45 + 0.55 * power))
            alpha[sy, sx] = max(alpha[sy, sx], 0.35 + 0.58 * power)

    return np.clip(np.dstack((color, np.clip(alpha, 0.0, 0.92) * 255.0)), 0, 255).astype(np.uint8)


def _java_uv(rect: tuple[int, int, int, int]) -> list[float]:
    x, y, w, h = rect
    return [x / 16.0, y / 16.0, (x + w) / 16.0, (y + h) / 16.0]


def build_java_model(parts: list[Part]) -> dict:
    elements = []
    for p in parts:
        faces = {}
        for face in ("north", "south", "west", "east", "up", "down"):
            if p.animated_portal and face in ("north", "south"):
                faces[face] = {
                    "uv": [0, 0, 16, 16 * (PORTAL_RECT[3] - PORTAL_RECT[1]) / JAVA_STRIP_FRAME_HEIGHT],
                    "texture": "#portal_animation",
                }
            else:
                patch_key = p.side_patch if (p.side_patch and face not in ("north", "south")) else p.patch
                faces[face] = {"uv": _java_uv(PATCHES[patch_key]), "texture": "#atlas"}
        elem: dict = {"from": list(p.origin), "to": list(p.end), "faces": faces}
        if p.emissive:
            elem["shade"] = False
            elem["light_emission"] = 15
        if p.rotation_z != 0.0 and p.pivot is not None:
            elem["rotation"] = {"origin": list(p.pivot), "axis": "z", "angle": p.rotation_z}
        elements.append(elem)

    return {
        "ambientocclusion": False,
        "textures": {
            "atlas": f"astralrecord:item/world/{MODEL_ID}",
            "particle": "#atlas",
            "portal_animation": f"astralrecord:item/world/{MODEL_ID}_animation",
        },
        "display": {"fixed": {"scale": [2, 2, 2]}},
        "elements": elements,
    }


def _be_uv_box(front_rect: tuple[int, int, int, int], side_rect: tuple[int, int, int, int]) -> dict:
    fx, fy, fw, fh = front_rect
    sx, sy, sw, sh = side_rect
    return {
        "north": {"uv": [fx, fy], "uv_size": [fw, fh]},
        "south": {"uv": [fx, fy], "uv_size": [fw, fh]},
        "east": {"uv": [sx, sy], "uv_size": [sw, sh]},
        "west": {"uv": [sx, sy], "uv_size": [sw, sh]},
        "up": {"uv": [sx + sw, sy + sh], "uv_size": [-sw, -sh]},
        "down": {"uv": [sx + sw, sy + sh], "uv_size": [-sw, -sh]},
    }


def build_bedrock_geometry(parts: list[Part]) -> dict:
    bones_cubes: dict[str, list[dict]] = {
        "body": [],
        "emissive": [],
        "crest": [],
        "crest_emissive": [],
        "portal": [],
    }
    for p in parts:
        bx = round(-(p.end[0] - 8.0) * 2.0, 4)
        by = round((p.origin[1] - 8.0) * 2.0, 4)
        bz = round((p.origin[2] - 8.0) * 2.0, 4)
        sx = round((p.end[0] - p.origin[0]) * 2.0, 4)
        sy = round((p.end[1] - p.origin[1]) * 2.0, 4)
        sz = round((p.end[2] - p.origin[2]) * 2.0, 4)

        if p.animated_portal:
            px0, py0, px1, py1 = PORTAL_RECT
            uv = _be_uv_box((px0, py0, px1 - px0, py1 - py0), PATCHES["portal_edge"])
        else:
            front = PATCHES[p.patch]
            side = PATCHES[p.side_patch or p.patch]
            uv = _be_uv_box(front, side)

        cube: dict = {"origin": [bx, by, bz], "size": [sx, sy, sz], "uv": uv}
        if p.rotation_z != 0.0 and p.pivot is not None:
            cube["pivot"] = [
                round(-(p.pivot[0] - 8.0) * 2.0, 4),
                round((p.pivot[1] - 8.0) * 2.0, 4),
                round((p.pivot[2] - 8.0) * 2.0, 4),
            ]
            cube["rotation"] = [0, 0, -p.rotation_z]
        bones_cubes[p.bone].append(cube)

    crest_pivot = [0, 43.3, 0]
    bones = [
        {"name": "yaw", "pivot": [0, 0, 0]},
        {"name": "body", "parent": "yaw", "pivot": [0, 0, 0], "cubes": bones_cubes["body"]},
        {"name": "emissive", "parent": "yaw", "pivot": [0, 0, 0], "cubes": bones_cubes["emissive"]},
        {"name": "crest", "parent": "yaw", "pivot": crest_pivot, "cubes": bones_cubes["crest"]},
        {"name": "crest_emissive", "parent": "crest", "pivot": crest_pivot, "cubes": bones_cubes["crest_emissive"]},
        {"name": "portal", "parent": "yaw", "pivot": [0, 0, 0], "cubes": bones_cubes["portal"]},
    ]
    return {
        "format_version": "1.12.0",
        "minecraft:geometry": [
            {
                "description": {
                    "identifier": f"geometry.astralrecord.{MODEL_ID}",
                    "texture_width": 256,
                    "texture_height": 256,
                    "visible_bounds_width": 4.4,
                    "visible_bounds_height": 3.8,
                    "visible_bounds_offset": [0, 1.5, 0],
                },
                "bones": bones,
            }
        ],
    }


def build_bedrock_entity() -> dict:
    textures = {"base": f"textures/entity/world/{MODEL_ID}"}
    for n in range(FRAME_COUNT):
        textures[f"frame_{n:02}"] = f"textures/entity/world/{MODEL_ID}_animation/portal_{n:02}"
    return {
        "format_version": "1.10.0",
        "minecraft:client_entity": {
            "description": {
                "identifier": f"astralrecord:{MODEL_ID}",
                "materials": {
                    "default": "entity_alphablend",
                    "emissive": "entity_emissive_alpha",
                    "portal": "entity_alphablend",
                },
                "textures": textures,
                "geometry": {"default": f"geometry.astralrecord.{MODEL_ID}"},
                "animations": {
                    "orient": f"animation.astralrecord.{MODEL_ID}.orient",
                    "crest_idle": f"animation.astralrecord.{MODEL_ID}.crest_idle",
                },
                "scripts": {"animate": ["orient", "crest_idle"]},
                "render_controllers": [f"controller.render.astralrecord.{MODEL_ID}"],
            }
        },
    }


def build_bedrock_animation() -> dict:
    return {
        "format_version": "1.8.0",
        "animations": {
            f"animation.astralrecord.{MODEL_ID}.orient": {
                "loop": True,
                "bones": {
                    "yaw": {
                        "rotation": [
                            0,
                            "query.property('astralrecord:portal_yaw_tenths') / 10.0 - query.body_y_rotation",
                            0,
                        ]
                    }
                },
            },
            f"animation.astralrecord.{MODEL_ID}.crest_idle": {
                "loop": True,
                "animation_length": 3.2,
                "bones": {
                    "crest": {
                        "position": {
                            "0.0": [0, 0, 0],
                            "0.8": [0, 0.55, 0],
                            "1.6": [0, 1.1, 0],
                            "2.4": [0, 0.55, 0],
                            "3.2": [0, 0, 0],
                        }
                    }
                },
            },
        },
    }


def build_bedrock_render_controller() -> dict:
    return {
        "format_version": "1.8.0",
        "render_controllers": {
            f"controller.render.astralrecord.{MODEL_ID}": {
                "arrays": {
                    "textures": {
                        "Array.frames": [f"Texture.frame_{n:02}" for n in range(FRAME_COUNT)],
                    }
                },
                "geometry": "Geometry.default",
                "materials": [
                    {"*": "Material.default"},
                    {"emissive": "Material.emissive"},
                    {"crest_emissive": "Material.emissive"},
                    {"portal": "Material.portal"},
                ],
                "textures": ["Array.frames[math.mod(math.floor(query.life_time * 10.0), 32.0)]"],
            }
        },
    }


def _png_bytes(image: Image.Image) -> bytes:
    output = io.BytesIO()
    image.save(output, format="PNG", optimize=True)
    return output.getvalue()


def _json_bytes(data: dict) -> bytes:
    return (json.dumps(data, indent=2) + "\n").encode("utf-8")


def generate_assets() -> list[tuple[Path, bytes]]:
    parts = build_parts()
    atlas = build_base_atlas()
    atlas_png = _png_bytes(Image.fromarray(atlas, mode="RGBA"))

    x0, y0, x1, y1 = PORTAL_RECT
    portal_base_rgb = atlas[y0:y1, x0:x1, :3]
    java_strip = Image.new("RGBA", (x1 - x0, JAVA_STRIP_FRAME_HEIGHT * FRAME_COUNT), (0, 0, 0, 0))

    outputs: list[tuple[Path, bytes]] = [
        (
            JAVA_ITEMS / f"{MODEL_ID}.json",
            _json_bytes({"model": {"type": "minecraft:model", "model": f"astralrecord:world/{MODEL_ID}"}}),
        ),
        (JAVA_MODELS / f"{MODEL_ID}.json", _json_bytes(build_java_model(parts))),
        (JAVA_TEXTURES / f"{MODEL_ID}.png", atlas_png),
        (BEDROCK / f"entity/{MODEL_ID}.entity.json", _json_bytes(build_bedrock_entity())),
        (BEDROCK / f"models/entity/{MODEL_ID}.geo.json", _json_bytes(build_bedrock_geometry(parts))),
        (BEDROCK / f"animations/{MODEL_ID}.animation.json", _json_bytes(build_bedrock_animation())),
        (
            BEDROCK / f"render_controllers/{MODEL_ID}.render_controllers.json",
            _json_bytes(build_bedrock_render_controller()),
        ),
        (BEDROCK_TEXTURES / f"{MODEL_ID}.png", atlas_png),
        (VERSIONS / "stella-seed-portal-version.txt", b"1"),
    ]

    for n in range(FRAME_COUNT):
        frame_rgba = portal_frame(portal_base_rgb, n)
        java_strip.paste(Image.fromarray(frame_rgba, mode="RGBA"), (0, n * JAVA_STRIP_FRAME_HEIGHT))
        be_frame = atlas.copy()
        be_frame[y0:y1, x0:x1] = frame_rgba
        outputs.append(
            (
                BEDROCK_TEXTURES / f"{MODEL_ID}_animation/portal_{n:02}.png",
                _png_bytes(Image.fromarray(be_frame, mode="RGBA")),
            )
        )

    anim_path = JAVA_TEXTURES / f"{MODEL_ID}_animation.png"
    outputs.append((anim_path, _png_bytes(java_strip)))
    outputs.append(
        (
            Path(str(anim_path) + ".mcmeta"),
            _json_bytes(
                {
                    "animation": {
                        "frametime": 2,
                        "width": x1 - x0,
                        "height": JAVA_STRIP_FRAME_HEIGHT,
                        "frames": list(range(FRAME_COUNT)),
                    }
                }
            ),
        )
    )
    return outputs


def validate_existing(expected: list[tuple[Path, bytes]]) -> None:
    stale: list[str] = []
    for rel, content in expected:
        path = ROOT / rel
        if not path.is_file():
            stale.append(str(rel))
        elif path.suffix == ".png":
            with Image.open(path) as current, Image.open(io.BytesIO(content)) as target:
                if current.mode != target.mode or current.size != target.size or current.tobytes() != target.tobytes():
                    stale.append(str(rel))
        elif path.read_bytes() != content:
            stale.append(str(rel))

    java_model = json.loads((ROOT / JAVA_MODELS / f"{MODEL_ID}.json").read_bytes())
    for i, elem in enumerate(java_model["elements"]):
        for key in ("from", "to"):
            for coord in elem[key]:
                if coord < -16.0 or coord > 32.0:
                    raise SystemExit(f"Java element {i} {key} coordinate out of [-16, 32]: {coord}")

    if stale:
        raise SystemExit("Stale or missing Stella Seed portal assets:\n" + "\n".join(stale))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify existing generated assets")
    args = parser.parse_args()

    expected = generate_assets()
    if args.check:
        validate_existing(expected)
        print("Stella Seed portal assets validated.")
    else:
        for rel, content in expected:
            path = ROOT / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
        print(f"Generated {len(expected)} Stella Seed portal assets.")


if __name__ == "__main__":
    main()
