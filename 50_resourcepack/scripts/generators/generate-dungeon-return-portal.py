"""Build, verify, and preview the dungeon clear return portal assets for Java and Bedrock."""

from __future__ import annotations

import argparse
import io
import json
import math
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
JAVA_ITEMS = Path("assets/astralrecord/items")
JAVA_MODELS = Path("assets/astralrecord/models/world")
JAVA_TEXTURES = Path("assets/astralrecord/textures/item/world")
BEDROCK = Path("bedrock")
BEDROCK_TEXTURES = BEDROCK / "textures/entity/world"
VERSIONS = Path("versions")

MODEL_ID = "dungeon_return_portal"
FRAME_COUNT = 32
PORTAL_RECT = (16, 16, 80, 96)  # 64x80 px in 256x256 atlas
JAVA_STRIP_FRAME_HEIGHT = 128

# Named UV patches (x, y, w, h) in the 256x256 texture atlas.
PATCHES: dict[str, tuple[int, int, int, int]] = {
    "stone_base": (16, 112, 16, 16),
    "stone_bright": (80, 112, 16, 16),
    "stone_carved": (144, 156, 16, 16),
    "stone_dark": (16, 200, 16, 16),
    "stone_mid": (80, 200, 16, 16),
    "stone_warm": (144, 200, 16, 16),
    "gold_trim": (16, 156, 16, 16),
    "gold_emissive": (80, 156, 8, 8),
    "astral_emissive": (208, 156, 8, 8),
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
    """Define the sanctuary return portal geometry shared across Java and Bedrock."""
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
        emissive: bool = False,
    ) -> None:
        add(x0, y0, z0, x1, y1, z1, bone, patch, emissive=emissive)
        add(16.0 - x1, y0, z0, 16.0 - x0, y1, z1, bone, patch, emissive=emissive)

    # 1. Stepped Sanctuary Dais & Threshold
    add(-3.6, 8.0, 4.4, 19.6, 8.65, 11.6, "body", "stone_dark")
    add(-2.8, 8.65, 4.85, 18.8, 9.1, 11.15, "body", "stone_base")
    add(0.8, 9.1, 5.2, 15.2, 9.3, 10.8, "body", "stone_bright")
    # Glowing threshold bands (front & back)
    add(1.4, 9.2, 5.05, 14.6, 9.38, 5.38, "emissive", "gold_emissive", emissive=True)
    add(1.4, 9.2, 10.62, 14.6, 9.38, 10.95, "emissive", "gold_emissive", emissive=True)
    # Center floor inlay bar
    add(2.0, 9.28, 7.25, 14.0, 9.4, 8.75, "emissive", "astral_emissive", emissive=True)

    # 2. Twin Fluted Columns & Buttress Plinths
    add_sym(-3.2, 9.1, 4.75, 1.8, 10.25, 11.25, "body", "stone_mid")
    add_sym(-2.7, 10.25, 5.05, 1.6, 11.0, 10.95, "body", "gold_trim")
    add_sym(-2.2, 11.0, 5.35, 1.35, 12.2, 10.65, "body", "stone_bright")

    # Outer winged stone buttress fins at pillar bases
    add_sym(-3.8, 8.65, 6.4, -2.5, 10.4, 9.6, "body", "stone_carved")
    add_sym(-3.2, 10.4, 6.75, -2.0, 12.6, 9.25, "body", "stone_base")
    add_sym(-3.45, 10.75, 7.45, -2.95, 12.15, 8.55, "emissive", "astral_emissive", emissive=True)

    # Column shaft segments (4 carved stone courses)
    shaft_courses = [
        (12.2, 15.3, "stone_base"),
        (15.3, 18.4, "stone_warm"),
        (18.4, 21.5, "stone_bright"),
        (21.5, 24.5, "stone_base"),
    ]
    for y0, y1, patch in shaft_courses:
        add_sym(-1.95, y0, 5.55, 1.25, y1, 10.45, "body", patch)

    # Inner vertical gold jamb moldings + luminous astral channels (front & back)
    for z0, z1 in ((5.35, 5.65), (10.35, 10.65)):
        add_sym(0.45, 11.1, z0, 1.25, 25.4, z1, "body", "gold_trim")
    for z0, z1 in ((5.2, 5.42), (10.58, 10.8)):
        add_sym(0.78, 11.5, z0, 1.12, 25.3, z1, "emissive", "astral_emissive", emissive=True)

    # Outer vertical fluted rib + 3 gilded rune clasps with warm-gold glowing gems
    for z0, z1 in ((5.3, 5.62), (10.38, 10.7)):
        add_sym(-1.25, 13.0, z0, -0.7, 23.9, z1, "body", "stone_carved")
    for ry in (13.4, 18.3, 23.1):
        for z0, z1 in ((5.02, 5.52), (10.48, 10.98)):
            add_sym(-1.82, ry, z0, -0.1, ry + 0.9, z1, "body", "gold_trim")
        for z0, z1 in ((4.84, 5.06), (10.94, 11.16)):
            add_sym(-1.22, ry + 0.16, z0, -0.68, ry + 0.74, z1, "emissive", "gold_emissive", emissive=True)

    # 3. Pillar Capitals & Arch Corbels
    add_sym(-2.35, 24.5, 5.15, 1.55, 25.35, 10.85, "body", "stone_bright")
    add_sym(-2.7, 25.35, 4.9, 1.9, 26.05, 11.1, "body", "gold_trim")
    # Decorative corner corbels framing the upper corners of the portal arch
    add_sym(1.2, 24.65, 6.2, 2.35, 25.95, 9.8, "body", "stone_carved")
    add_sym(1.2, 25.35, 6.0, 3.05, 26.2, 10.0, "body", "gold_trim")
    # Shoulder wing ornaments
    add_sym(-3.45, 25.35, 6.55, -2.35, 26.75, 9.45, "body", "stone_carved")
    add_sym(-3.7, 26.2, 7.2, -3.15, 27.1, 8.8, "emissive", "gold_emissive", emissive=True)

    # 4. Crowned Stepped Archway Lintel
    add(-2.85, 26.05, 4.95, 18.85, 27.05, 11.05, "body", "stone_base")
    add(-1.1, 27.05, 5.2, 17.1, 28.25, 10.8, "body", "stone_bright")
    add(1.4, 28.25, 5.3, 14.6, 29.25, 10.7, "body", "stone_warm")
    add(4.1, 29.25, 5.65, 11.9, 29.95, 10.35, "body", "gold_trim")

    # Arch brow luminous bands (front & back)
    add(0.95, 25.85, 5.18, 15.05, 26.25, 5.45, "emissive", "astral_emissive", emissive=True)
    add(0.95, 25.85, 10.55, 15.05, 26.25, 10.82, "emissive", "astral_emissive", emissive=True)
    add(1.3, 26.35, 5.48, 14.7, 26.95, 6.0, "body", "gold_trim")
    add(1.3, 26.35, 10.0, 14.7, 26.95, 10.52, "body", "gold_trim")

    # Twin gilded arch clasps with celestial gems
    add_sym(0.3, 27.15, 4.9, 1.85, 27.95, 11.1, "body", "gold_trim")
    add_sym(0.82, 27.32, 4.78, 1.48, 27.78, 11.22, "emissive", "gold_emissive", emissive=True)

    # 5. Floating Astral Keystone Crest at Apex (animated bob on Bedrock)
    add(6.65, 29.05, 7.15, 9.35, 31.75, 8.85, "crest", "gold_trim", rotation_z=45.0, pivot=(8.0, 30.4, 8.0))
    add(
        7.15,
        29.55,
        6.95,
        8.85,
        31.25,
        9.05,
        "crest_emissive",
        "astral_emissive",
        side_patch="gold_emissive",
        emissive=True,
        rotation_z=45.0,
        pivot=(8.0, 30.4, 8.0),
    )
    # Front & back celestial star crest medallions centered cleanly on the lintel
    add(6.2, 26.25, 4.92, 9.8, 29.35, 5.02, "emissive", "crest_face", side_patch="crest_side", emissive=True)
    add(6.2, 26.25, 10.98, 9.8, 29.35, 11.08, "emissive", "crest_face", side_patch="crest_side", emissive=True)

    # 6. Animated Swirling Celestial Return Portal Membrane
    add(
        1.24,
        9.35,
        7.8,
        14.76,
        26.15,
        8.2,
        "portal",
        "portal_edge",
        emissive=True,
        animated_portal=True,
    )

    return parts


def _fill_stone_patch(
    atlas: np.ndarray,
    rect: tuple[int, int, int, int],
    base_rgb: tuple[int, int, int],
    light_rgb: tuple[int, int, int],
    dark_rgb: tuple[int, int, int],
    seed: int,
    *,
    bevel: bool = False,
) -> None:
    x, y, w, h = rect
    rng = np.random.default_rng(seed)
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    base = np.array(base_rgb, dtype=float)
    light = np.array(light_rgb, dtype=float)
    dark = np.array(dark_rgb, dtype=float)

    for py in range(h):
        row_shift = math.sin(py * 0.9 + seed) * 0.12
        for px in range(w):
            n = (rng.random() - 0.5) * 0.22 + row_shift
            # Subtle horizontal masonry grain
            if py % 4 == 0 and (px + py) % 3 == 0:
                n -= 0.16
            if n >= 0:
                col = base * (1.0 - n) + light * n
            else:
                col = base * (1.0 + n) + dark * (-n)
            if bevel:
                if px == 0 or py == 0:
                    col = col * 0.45 + light * 0.55
                elif px == w - 1 or py == h - 1:
                    col = col * 0.45 + dark * 0.55
                elif px in (2, w - 3) and 2 <= py <= h - 3 or py in (2, h - 3) and 2 <= px <= w - 3:
                    col = col * 0.65 + dark * 0.35
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_gold_trim(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    gold_hi = np.array([250, 224, 138], dtype=float)
    gold_mid = np.array([214, 168, 72], dtype=float)
    gold_lo = np.array([138, 96, 36], dtype=float)
    for py in range(h):
        for px in range(w):
            diag = 0.5 + 0.5 * math.sin((px * 0.55 + py * 0.35))
            col = gold_mid * (1.0 - 0.35 * diag) + gold_hi * (0.35 * diag)
            if px == 0 or py == 0:
                col = gold_hi
            elif px == w - 1 or py == h - 1:
                col = gold_lo
            elif py in (3, h - 4) and 2 <= px <= w - 3:
                col = gold_lo * 0.65 + gold_mid * 0.35
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_glow_patch(
    atlas: np.ndarray,
    rect: tuple[int, int, int, int],
    core_rgb: tuple[int, int, int],
    edge_rgb: tuple[int, int, int],
) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
    core = np.array(core_rgb, dtype=float)
    edge = np.array(edge_rgb, dtype=float)
    for py in range(h):
        for px in range(w):
            d = min(1.0, math.hypot((px - cx) / max(1.0, cx), (py - cy) / max(1.0, cy)))
            col = core * (1.0 - 0.65 * d) + edge * (0.65 * d)
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_crest_patch(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
    for py in range(h):
        for px in range(w):
            dx = abs(px - cx)
            dy = abs(py - cy)
            man = dx + dy
            if man > 11.4:
                continue
            if man >= 9.6:
                col = (196, 152, 66, 255)  # gilded rim
            elif man >= 8.2:
                col = (248, 224, 144, 255)  # bright gold inner edge
            elif (dx <= 1.2 and dy <= 7.2) or (dy <= 1.2 and dx <= 7.2):
                # Radiant 4-point star cross
                col = (255, 250, 220, 255) if man < 4.5 else (255, 226, 132, 255)
            elif abs(dx - dy) <= 1.0 and man <= 6.8:
                # Diagonal astral crystal rays
                col = (156, 240, 255, 255)
            else:
                # Deep celestial navy-indigo field
                t = min(1.0, man / 8.5)
                col = (
                    int(28 + 32 * (1.0 - t)),
                    int(44 + 54 * (1.0 - t)),
                    int(86 + 68 * (1.0 - t)),
                    255,
                )
            patch[py, px] = col
    atlas[y : y + h, x : x + w] = patch


def build_base_atlas() -> np.ndarray:
    """Create the deterministic 256x256 texture atlas shared by Java and Bedrock."""
    atlas = np.zeros((256, 256, 4), dtype=np.uint8)

    # Sanctuary limestone / marble-ivory stone swatches
    _fill_stone_patch(atlas, PATCHES["stone_base"], (196, 198, 204), (226, 228, 234), (144, 148, 160), 101)
    _fill_stone_patch(atlas, PATCHES["stone_bright"], (218, 220, 226), (242, 244, 248), (168, 172, 184), 102)
    _fill_stone_patch(atlas, PATCHES["stone_carved"], (180, 184, 194), (220, 224, 232), (124, 130, 144), 103, bevel=True)
    _fill_stone_patch(atlas, PATCHES["stone_dark"], (122, 128, 142), (156, 162, 178), (86, 92, 108), 104)
    _fill_stone_patch(atlas, PATCHES["stone_mid"], (158, 164, 176), (192, 196, 208), (114, 120, 134), 105)
    _fill_stone_patch(atlas, PATCHES["stone_warm"], (208, 202, 192), (236, 230, 218), (156, 148, 138), 106)
    _fill_gold_trim(atlas, PATCHES["gold_trim"])
    _fill_glow_patch(atlas, PATCHES["gold_emissive"], (255, 248, 192), (245, 182, 62))
    _fill_glow_patch(atlas, PATCHES["astral_emissive"], (228, 252, 255), (108, 216, 248))
    _fill_glow_patch(atlas, PATCHES["portal_edge"], (248, 228, 152), (124, 196, 232))
    _fill_crest_patch(atlas, PATCHES["crest_face"])
    _fill_glow_patch(atlas, PATCHES["crest_side"], (246, 216, 124), (176, 128, 48))

    # Static base portal artwork inside PORTAL_RECT (64x80)
    x0, y0, x1, y1 = PORTAL_RECT
    v, u = np.mgrid[: (y1 - y0), : (x1 - x0)]
    ny, nx = (v - 39.5) / 40.0, (u - 31.5) / 32.0
    r = np.hypot(nx, ny)
    a = np.arctan2(ny, nx)
    swirl = (0.5 + 0.5 * np.cos(7.5 * r - 2.0 * a)) ** 3
    core = np.exp(-(r * r) / 0.32)
    base_rgb = (
        np.array([26.0, 48.0, 82.0])
        + swirl[:, :, None] * np.array([72.0, 142.0, 168.0])
        + core[:, :, None] * np.array([156.0, 118.0, 56.0])
    )
    atlas[y0:y1, x0:x1, :3] = np.clip(base_rgb, 0, 255).astype(np.uint8)
    atlas[y0:y1, x0:x1, 3] = 255
    return atlas


def portal_frame(base_rgb: np.ndarray, frame_index: int, *, bedrock: bool) -> np.ndarray:
    """Render one animated frame of the celestial golden-astral return vortex."""
    v, u = np.mgrid[:80, :64]
    y, x = (v - 39.5) / 40.0, (u - 31.5) / 32.0
    r = np.hypot(x, y)
    a = np.arctan2(y, x)
    phase = frame_index / FRAME_COUNT * math.tau

    edge = np.exp(-np.minimum.reduce([u, 63 - u, v, 79 - v]) / 1.8)
    # Double outward-flowing golden & astral spiral arms
    gold_swirl = (0.5 + 0.5 * np.cos(8.4 * r - 2.0 * a - phase)) ** 7
    gold_swirl *= np.minimum(1.0, r * 4.5) * np.minimum(1.0, np.maximum(0.0, (1.28 - r) * 3.8))
    aqua_swirl = (0.5 + 0.5 * np.cos(6.8 * r + 2.0 * a - phase)) ** 6
    aqua_swirl *= np.minimum(1.0, r * 3.5) * np.minimum(1.0, np.maximum(0.0, (1.32 - r) * 3.5))

    # Expanding return beacon ripple from center
    ripple_r = 0.08 + 1.18 * (frame_index / FRAME_COUNT)
    ripple = np.exp(-((r - ripple_r) / 0.055) ** 2) * (math.sin(math.pi * frame_index / FRAME_COUNT) ** 1.5)

    # Radiant center bloom + gentle vertical shimmer curtain
    core = np.exp(-(r * r) / 0.24) * (0.78 + 0.22 * math.sin(phase))
    curtain = 0.5 + 0.5 * np.sin(12.0 * y + 1.1 * np.sin(3.5 * x) - phase)

    color = (
        base_rgb.astype(float) * 0.28
        + np.array([22.0, 36.0, 62.0])
        + aqua_swirl[:, :, None] * np.array([56.0, 178.0, 214.0])
        + gold_swirl[:, :, None] * np.array([218.0, 176.0, 74.0])
        + ripple[:, :, None] * np.array([196.0, 216.0, 152.0])
        + core[:, :, None] * np.array([164.0, 134.0, 66.0])
        + edge[:, :, None] * (0.52 + 0.14 * curtain[:, :, None]) * np.array([196.0, 174.0, 96.0])
    )
    alpha = 0.28 + 0.18 * curtain + 0.44 * gold_swirl + 0.24 * aqua_swirl + 0.20 * ripple + 0.34 * core + 0.48 * edge

    # Rising celestial starlight sparks
    rng = np.random.default_rng(1427)
    for sx, sy0, offset, speed in zip(
        rng.integers(3, 61, 28),
        rng.integers(3, 77, 28),
        rng.uniform(0.0, math.tau, 28),
        rng.integers(1, 3, 28),
    ):
        sy = int((sy0 - frame_index * speed) % 76) + 2
        power = (0.5 + 0.5 * math.sin(phase + float(offset))) ** 2.5
        spark = np.array([255.0, 246.0, 198.0]) if (sx + sy0) % 2 == 0 else np.array([172.0, 244.0, 255.0])
        color[sy, sx] = np.maximum(color[sy, sx], spark * power)
        alpha[sy, sx] = max(alpha[sy, sx], power)

    if not bedrock:
        bayer = np.array([[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]])
        alpha = np.where(alpha > (bayer[(v // 2) % 4, (u // 2) % 4] + 0.5) / 16.0, 1.0, 0.0)
        color = color * 0.94
    return np.clip(np.dstack((color, np.clip(alpha, 0.0, 1.0) * 255.0)), 0, 255).astype(np.uint8)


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
        # Java FIXED scale 2 centers (8, 8, 8) at (0, 0, 0). Bedrock X is mirrored relative to Java X.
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

    crest_pivot = [0, 44.8, 0]
    bones = [
        {"name": "yaw", "pivot": [0, 0, 0]},
        {"name": "body", "parent": "yaw", "pivot": [0, 0, 0], "cubes": bones_cubes["body"]},
        {"name": "emissive", "parent": "yaw", "pivot": [0, 0, 0], "cubes": bones_cubes["emissive"]},
        {"name": "crest", "parent": "yaw", "pivot": crest_pivot, "cubes": bones_cubes["crest"]},
        {
            "name": "crest_emissive",
            "parent": "crest",
            "pivot": crest_pivot,
            "cubes": bones_cubes["crest_emissive"],
        },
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
                    "visible_bounds_width": 4.0,
                    "visible_bounds_height": 3.6,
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
                    "default": "entity_alphatest",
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
                            "0.8": [0, 0.35, 0],
                            "1.6": [0, 0.85, 0],
                            "2.4": [0, 0.35, 0],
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
        (VERSIONS / "dungeon-return-portal-version.txt", b"1"),
    ]

    for n in range(FRAME_COUNT):
        java_tile = portal_frame(portal_base_rgb, n, bedrock=False)
        java_strip.paste(Image.fromarray(java_tile, mode="RGBA"), (0, n * JAVA_STRIP_FRAME_HEIGHT))
        be_frame = atlas.copy()
        be_frame[y0:y1, x0:x1] = portal_frame(portal_base_rgb, n, bedrock=True)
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


def _render_model_view(
    model_json: dict,
    atlas_img: Image.Image,
    anim_strip: Image.Image | None,
    frame_index: int,
    yaw_deg: float,
    pitch_deg: float,
    size: tuple[int, int] = (420, 460),
    *,
    is_bedrock: bool = False,
) -> Image.Image:
    """Simple orthographic software painter from actual distributed JSON geometry & PNGs."""
    w, h = size
    canvas = Image.new("RGBA", (w, h), (22, 26, 36, 255))
    draw = ImageDraw.Draw(canvas)
    # Subtle dark dungeon floor grid backdrop
    for gy in range(0, h, 24):
        draw.line([(0, gy), (w, gy)], fill=(30, 35, 48, 255))
    for gx in range(0, w, 24):
        draw.line([(gx, 0), (gx, h)], fill=(30, 35, 48, 255))

    yaw = math.radians(yaw_deg)
    pitch = math.radians(pitch_deg)
    cy, sy = math.cos(yaw), math.sin(yaw)
    cp, sp = math.cos(pitch), math.sin(pitch)

    def rot(pt: np.ndarray) -> np.ndarray:
        x, y, z = pt
        x1 = x * cy + z * sy
        z1 = -x * sy + z * cy
        y2 = y * cp - z1 * sp
        z2 = y * sp + z1 * cp
        return np.array([x1, y2, z2])

    atlas_arr = np.asarray(atlas_img.convert("RGBA"))
    strip_arr = None if anim_strip is None else np.asarray(anim_strip.convert("RGBA"))

    quads: list[tuple[float, list[tuple[float, float]], np.ndarray, bool]] = []

    def add_box(
        bmin: np.ndarray,
        bmax: np.ndarray,
        rot_z_deg: float,
        pivot: np.ndarray | None,
        face_samplers: dict[str, tuple[np.ndarray, bool]],
        emissive: bool,
    ) -> None:
        corners = np.array(
            [
                [bmin[0], bmin[1], bmin[2]],
                [bmax[0], bmin[1], bmin[2]],
                [bmax[0], bmax[1], bmin[2]],
                [bmin[0], bmax[1], bmin[2]],
                [bmin[0], bmin[1], bmax[2]],
                [bmax[0], bmin[1], bmax[2]],
                [bmax[0], bmax[1], bmax[2]],
                [bmin[0], bmax[1], bmax[2]],
            ],
            dtype=float,
        )
        if rot_z_deg != 0.0 and pivot is not None:
            rad = math.radians(rot_z_deg)
            cz, sz = math.cos(rad), math.sin(rad)
            rel = corners - pivot
            rx = rel[:, 0] * cz - rel[:, 1] * sz
            ry = rel[:, 0] * sz + rel[:, 1] * cz
            corners = np.column_stack([rx, ry, rel[:, 2]]) + pivot

        proj = np.array([rot(c) for c in corners])
        face_defs = [
            ("north", (0, 1, 2, 3), 0.90),
            ("south", (4, 5, 6, 7), 1.00),
            ("west", (0, 4, 7, 3), 0.78),
            ("east", (1, 5, 6, 2), 0.84),
            ("up", (3, 2, 6, 7), 1.05),
            ("down", (0, 1, 5, 4), 0.65),
        ]
        scale = 7.4
        cx, cy_off = w * 0.5, h * 0.86
        for name, idxs, shade in face_defs:
            if name not in face_samplers:
                continue
            pts3 = proj[list(idxs)]
            depth = float(pts3[:, 2].mean())
            poly = [(cx + p[0] * scale, cy_off - p[1] * scale) for p in pts3]
            tex_patch, is_portal = face_samplers[name]
            rgb = tex_patch[:, :, :3].astype(float)
            a = tex_patch[:, :, 3].astype(float)
            mask = a > 10
            if not np.any(mask):
                continue
            mean_rgb = rgb[mask].mean(axis=0) * (1.0 if emissive else shade)
            mean_a = float(a.mean()) if is_portal else float(a[mask].mean())
            rgba = np.clip(np.append(mean_rgb, mean_a), 0, 255).astype(np.uint8)
            quads.append((depth, poly, rgba, is_portal))

    if not is_bedrock:
        for elem in model_json["elements"]:
            f = np.array(elem["from"], dtype=float)
            t = np.array(elem["to"], dtype=float)
            # Convert to Bedrock-like world units centered at (8, 8, 8), scaled x2
            bmin = np.array([(f[0] - 8.0) * 2.0, (f[1] - 8.0) * 2.0, (f[2] - 8.0) * 2.0])
            bmax = np.array([(t[0] - 8.0) * 2.0, (t[1] - 8.0) * 2.0, (t[2] - 8.0) * 2.0])
            rz = 0.0
            piv = None
            if "rotation" in elem:
                rz = float(elem["rotation"]["angle"])
                po = elem["rotation"]["origin"]
                piv = np.array([(po[0] - 8.0) * 2.0, (po[1] - 8.0) * 2.0, (po[2] - 8.0) * 2.0])
            emissive = elem.get("light_emission", 0) > 0
            samplers = {}
            for face_name, fdata in elem["faces"].items():
                if fdata["texture"] == "#portal_animation" and strip_arr is not None:
                    y0 = frame_index * JAVA_STRIP_FRAME_HEIGHT
                    samplers[face_name] = (strip_arr[y0 : y0 + 80, :64], True)
                else:
                    u0, v0, u1, v1 = [int(round(c * 16)) for c in fdata["uv"]]
                    samplers[face_name] = (atlas_arr[v0:v1, u0:u1], False)
            add_box(bmin, bmax, rz, piv, samplers, emissive)
    else:
        geo = model_json["minecraft:geometry"][0]
        for bone in geo["bones"]:
            bname = bone["name"]
            emissive = bname in ("emissive", "crest_emissive", "portal")
            is_portal = bname == "portal"
            for cube in bone.get("cubes", []):
                orig = np.array(cube["origin"], dtype=float)
                sz = np.array(cube["size"], dtype=float)
                bmin = orig
                bmax = orig + sz
                rz = float(cube["rotation"][2]) if "rotation" in cube else 0.0
                piv = np.array(cube["pivot"], dtype=float) if "pivot" in cube else None
                samplers = {}
                for face_name, fdata in cube["uv"].items():
                    ux, uy = fdata["uv"]
                    uw, uh = fdata["uv_size"]
                    x0, x1 = sorted((int(round(ux)), int(round(ux + uw))))
                    y0, y1 = sorted((int(round(uy)), int(round(uy + uh))))
                    samplers[face_name] = (atlas_arr[y0:y1, x0:x1], is_portal and face_name in ("north", "south"))
                add_box(bmin, bmax, rz, piv, samplers, emissive)

    quads.sort(key=lambda item: item[0])
    for _, poly, rgba, is_portal in quads:
        if is_portal:
            overlay = Image.new("RGBA", (w, h), (0, 0, 0, 0))
            ImageDraw.Draw(overlay).polygon(poly, fill=tuple(int(c) for c in rgba))
            canvas = Image.alpha_composite(canvas, overlay)
        else:
            ImageDraw.Draw(canvas).polygon(poly, fill=tuple(int(c) for c in rgba), outline=(24, 28, 38, 120))
    return canvas


def render_previews(out_dir: Path) -> None:
    """Render verification PNGs directly from the distributed Java & Bedrock files."""
    out_dir.mkdir(parents=True, exist_ok=True)
    java_model = json.loads((ROOT / JAVA_MODELS / f"{MODEL_ID}.json").read_bytes())
    java_atlas = Image.open(ROOT / JAVA_TEXTURES / f"{MODEL_ID}.png").convert("RGBA")
    java_strip = Image.open(ROOT / JAVA_TEXTURES / f"{MODEL_ID}_animation.png").convert("RGBA")

    be_geo = json.loads((ROOT / BEDROCK / f"models/entity/{MODEL_ID}.geo.json").read_bytes())
    be_frame0 = Image.open(ROOT / BEDROCK_TEXTURES / f"{MODEL_ID}_animation/portal_00.png").convert("RGBA")

    # 1. Comparison sheet: Java (Front & 3/4) vs Bedrock (Front & 3/4)
    sheet = Image.new("RGBA", (420 * 2 + 24, 460 * 2 + 64), (16, 18, 24, 255))
    views = [
        ("Java Front", _render_model_view(java_model, java_atlas, java_strip, 0, 0, 8, is_bedrock=False), 8, 28),
        ("Java 3/4", _render_model_view(java_model, java_atlas, java_strip, 8, 34, 14, is_bedrock=False), 436, 28),
        ("Bedrock Front", _render_model_view(be_geo, be_frame0, None, 0, 0, 8, is_bedrock=True), 8, 512),
        ("Bedrock 3/4", _render_model_view(be_geo, be_frame0, None, 8, 34, 14, is_bedrock=True), 436, 512),
    ]
    draw = ImageDraw.Draw(sheet)
    for label, img, px, py in views:
        draw.text((px + 8, py - 18), label, fill=(235, 224, 188, 255))
        sheet.paste(img, (px, py))
    sheet.save(out_dir / "portal_je_be_comparison.png")

    # 2. Portal animation sample frames (Java cutout vs Bedrock alpha blend)
    strip_preview = Image.new("RGBA", (64 * 4 * 2 + 40, 80 * 2 * 2 + 56), (18, 22, 30, 255))
    sdraw = ImageDraw.Draw(strip_preview)
    for idx, frame in enumerate((0, 8, 16, 24)):
        je_crop = java_strip.crop((0, frame * JAVA_STRIP_FRAME_HEIGHT, 64, frame * JAVA_STRIP_FRAME_HEIGHT + 80))
        be_img = Image.open(ROOT / BEDROCK_TEXTURES / f"{MODEL_ID}_animation/portal_{frame:02}.png").convert("RGBA")
        be_crop = be_img.crop(PORTAL_RECT)
        je_scaled = je_crop.resize((128, 160), Image.Resampling.NEAREST)
        be_scaled = be_crop.resize((128, 160), Image.Resampling.NEAREST)
        x = 8 + idx * 134
        sdraw.text((x, 6), f"JE f{frame:02}", fill=(240, 220, 150, 255))
        strip_preview.alpha_composite(je_scaled, (x, 22))
        sdraw.text((x, 190), f"BE f{frame:02}", fill=(160, 232, 255, 255))
        strip_preview.alpha_composite(be_scaled, (x, 206))
    strip_preview.save(out_dir / "portal_animation_frames.png")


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

    # Cross-check Java model bounds within [-16, 32]
    java_model = json.loads((ROOT / JAVA_MODELS / f"{MODEL_ID}.json").read_bytes())
    for i, elem in enumerate(java_model["elements"]):
        for key in ("from", "to"):
            for coord in elem[key]:
                if coord < -16.0 or coord > 32.0:
                    raise SystemExit(f"Java element {i} {key} coordinate out of [-16, 32]: {coord}")

    if stale:
        raise SystemExit("Stale or missing dungeon return portal assets:\n" + "\n".join(stale))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify existing generated assets")
    parser.add_argument("--preview", type=Path, help="Output directory for software preview PNGs")
    args = parser.parse_args()

    expected = generate_assets()
    if args.check:
        validate_existing(expected)
        print("Dungeon return portal assets validated.")
    else:
        for rel, content in expected:
            path = ROOT / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
        print(f"Generated {len(expected)} dungeon return portal assets.")

    if args.preview:
        render_previews(args.preview)
        print(f"Previews written to {args.preview}")


if __name__ == "__main__":
    main()
