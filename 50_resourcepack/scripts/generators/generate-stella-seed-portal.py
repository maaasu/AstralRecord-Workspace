"""Build and verify the Stella Seed celestial ring portal assets for Java and Bedrock."""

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
    "obsidian_dark": (16, 112, 16, 16),
    "obsidian_mid": (80, 112, 16, 16),
    "obsidian_carved": (144, 156, 16, 16),
    "star_slate": (16, 200, 16, 16),
    "bronze_gold": (16, 156, 16, 16),
    "seed_emissive": (80, 156, 8, 8),
    "cyan_emissive": (208, 156, 8, 8),
    "gold_emissive": (80, 200, 8, 8),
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
    """Define the celestial astrolabe ring gate geometry distinct from the white-stone dungeon arch."""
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
        rotation_z: float = 0.0,
        pivot: tuple[float, float, float] | None = None,
    ) -> None:
        add(x0, y0, z0, x1, y1, z1, bone, patch, emissive=emissive, rotation_z=rotation_z, pivot=pivot)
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
            emissive=emissive,
            rotation_z=-rotation_z,
            pivot=mirrored_pivot,
        )

    # 1. Dark Star-Slate Pedestal Base (octagonal stepped footprint)
    add(-1.8, 8.0, 5.2, 17.8, 8.55, 10.8, "body", "obsidian_dark")
    add(0.4, 8.55, 5.6, 15.6, 9.05, 10.4, "body", "obsidian_mid")
    add(2.0, 9.05, 6.2, 14.0, 9.3, 9.8, "body", "bronze_gold")
    add(2.6, 9.25, 7.2, 13.4, 9.42, 8.8, "emissive", "seed_emissive", emissive=True)

    # 2. Octagonal Astrolabe Ring Frame (center at x=8.0, y=18.2, radius ~8.6)
    # Bottom arc cradle
    add(2.4, 9.1, 6.3, 13.6, 10.4, 9.7, "body", "obsidian_carved")
    add(3.2, 10.2, 6.6, 12.8, 10.65, 9.4, "emissive", "cyan_emissive", emissive=True)

    # Lower diagonal ring segments (45 deg)
    add_sym(
        -1.2,
        10.2,
        6.5,
        0.9,
        15.6,
        9.5,
        "body",
        "obsidian_mid",
        rotation_z=-38.0,
        pivot=(0.2, 12.8, 8.0),
    )
    add_sym(
        -0.4,
        10.5,
        6.35,
        0.55,
        15.3,
        9.65,
        "emissive",
        "seed_emissive",
        emissive=True,
        rotation_z=-38.0,
        pivot=(0.2, 12.8, 8.0),
    )

    # Vertical side ring segments (left & right astrolabe arcs)
    add_sym(-2.35, 14.4, 6.3, -0.35, 22.0, 9.7, "body", "obsidian_carved")
    add_sym(-2.65, 15.3, 6.65, -1.9, 21.1, 9.35, "body", "bronze_gold")
    add_sym(-0.7, 14.8, 6.1, -0.1, 21.6, 9.9, "emissive", "cyan_emissive", emissive=True)

    # Outer floating astrolabe wing fins & emerald star nodes
    add_sym(-4.4, 17.3, 7.1, -2.55, 19.1, 8.9, "body", "bronze_gold", rotation_z=45.0, pivot=(-3.45, 18.2, 8.0))
    add_sym(
        -4.05,
        17.65,
        6.95,
        -2.9,
        18.75,
        9.05,
        "emissive",
        "seed_emissive",
        emissive=True,
        rotation_z=45.0,
        pivot=(-3.45, 18.2, 8.0),
    )

    # Upper diagonal ring segments (45 deg)
    add_sym(
        -1.1,
        20.8,
        6.5,
        1.0,
        26.3,
        9.5,
        "body",
        "obsidian_mid",
        rotation_z=38.0,
        pivot=(0.2, 23.6, 8.0),
    )
    add_sym(
        -0.35,
        21.1,
        6.35,
        0.6,
        26.0,
        9.65,
        "emissive",
        "seed_emissive",
        emissive=True,
        rotation_z=38.0,
        pivot=(0.2, 23.6, 8.0),
    )

    # Top astrolabe crown bridge
    add(2.6, 25.85, 6.25, 13.4, 27.35, 9.75, "body", "obsidian_carved")
    add(3.6, 27.35, 6.55, 12.4, 28.05, 9.45, "body", "bronze_gold")
    add(3.4, 25.65, 6.55, 12.6, 26.05, 9.45, "emissive", "cyan_emissive", emissive=True)

    # 3. Floating Stella Seed Core Crystal at Apex (animated hover on Bedrock)
    add(6.6, 28.5, 7.1, 9.4, 31.3, 8.9, "crest", "bronze_gold", rotation_z=45.0, pivot=(8.0, 29.9, 8.0))
    add(
        7.05,
        28.95,
        6.85,
        8.95,
        30.85,
        9.15,
        "crest_emissive",
        "seed_emissive",
        side_patch="gold_emissive",
        emissive=True,
        rotation_z=45.0,
        pivot=(8.0, 29.9, 8.0),
    )
    # Front & back star-seed emblem medallions
    add(6.35, 25.95, 6.08, 9.65, 28.65, 6.22, "emissive", "crest_face", side_patch="crest_side", emissive=True)
    add(6.35, 25.95, 9.78, 9.65, 28.65, 9.92, "emissive", "crest_face", side_patch="crest_side", emissive=True)

    # 4. Animated Emerald-Cyan Nebula Portal Membrane (circular masked inside ring)
    add(
        0.2,
        10.35,
        7.78,
        15.8,
        26.05,
        8.22,
        "portal",
        "portal_edge",
        emissive=True,
        animated_portal=True,
    )

    return parts


def _fill_obsidian_patch(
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
        for px in range(w):
            n = (rng.random() - 0.5) * 0.24 + math.sin((px + py) * 0.55 + seed) * 0.1
            col = base * (1.0 - n) + (light if n >= 0 else dark) * abs(n)
            if bevel:
                if px == 0 or py == 0:
                    col = col * 0.45 + light * 0.55
                elif px == w - 1 or py == h - 1:
                    col = col * 0.45 + dark * 0.55
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_bronze_gold(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    hi = np.array([252, 232, 166], dtype=float)
    mid = np.array([198, 158, 78], dtype=float)
    lo = np.array([112, 82, 38], dtype=float)
    for py in range(h):
        for px in range(w):
            diag = 0.5 + 0.5 * math.sin(px * 0.6 + py * 0.4)
            col = mid * (1.0 - 0.35 * diag) + hi * (0.35 * diag)
            if px == 0 or py == 0:
                col = hi
            elif px == w - 1 or py == h - 1:
                col = lo
            patch[py, px, :3] = np.clip(col, 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_glow(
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
            patch[py, px, :3] = np.clip(core * (1.0 - 0.65 * d) + edge * (0.65 * d), 0, 255)
            patch[py, px, 3] = 255
    atlas[y : y + h, x : x + w] = patch


def _fill_crest_patch(atlas: np.ndarray, rect: tuple[int, int, int, int]) -> None:
    x, y, w, h = rect
    patch = np.zeros((h, w, 4), dtype=np.uint8)
    cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
    for py in range(h):
        for px in range(w):
            d = math.hypot(px - cx, py - cy)
            if d > 10.8:
                continue
            if d >= 9.0:
                col = (218, 178, 86, 255)
            elif abs(px - cx) <= 1.2 or abs(py - cy) <= 1.2:
                col = (182, 255, 224, 255) if d < 6.5 else (112, 232, 210, 255)
            elif d <= 4.2:
                col = (232, 255, 240, 255)
            else:
                col = (20, 44, 62, 255)
            patch[py, px] = col
    atlas[y : y + h, x : x + w] = patch


def build_base_atlas() -> np.ndarray:
    atlas = np.zeros((256, 256, 4), dtype=np.uint8)
    _fill_obsidian_patch(atlas, PATCHES["obsidian_dark"], (24, 30, 50), (48, 58, 88), (12, 16, 28), 201)
    _fill_obsidian_patch(atlas, PATCHES["obsidian_mid"], (38, 48, 76), (68, 82, 120), (22, 28, 46), 202)
    _fill_obsidian_patch(atlas, PATCHES["obsidian_carved"], (48, 60, 92), (86, 104, 146), (26, 32, 54), 203, bevel=True)
    _fill_obsidian_patch(atlas, PATCHES["star_slate"], (30, 52, 68), (58, 92, 114), (16, 30, 42), 204)
    _fill_bronze_gold(atlas, PATCHES["bronze_gold"])
    _fill_glow(atlas, PATCHES["seed_emissive"], (218, 255, 236), (56, 228, 168))
    _fill_glow(atlas, PATCHES["cyan_emissive"], (210, 252, 255), (68, 198, 242))
    _fill_glow(atlas, PATCHES["gold_emissive"], (255, 246, 192), (235, 178, 66))
    _fill_glow(atlas, PATCHES["portal_edge"], (120, 248, 208), (44, 148, 182))
    _fill_crest_patch(atlas, PATCHES["crest_face"])
    _fill_glow(atlas, PATCHES["crest_side"], (236, 204, 118), (144, 112, 46))

    x0, y0, x1, y1 = PORTAL_RECT
    v, u = np.mgrid[: (y1 - y0), : (x1 - x0)]
    ny, nx = (v - 39.5) / 38.0, (u - 31.5) / 30.0
    r = np.hypot(nx, ny)
    a = np.arctan2(ny, nx)
    swirl = (0.5 + 0.5 * np.cos(7.0 * r - 3.0 * a)) ** 3
    core = np.exp(-(r * r) / 0.25)
    base_rgb = (
        np.array([14.0, 42.0, 56.0])
        + swirl[:, :, None] * np.array([38.0, 178.0, 146.0])
        + core[:, :, None] * np.array([110.0, 210.0, 180.0])
    )
    atlas[y0:y1, x0:x1, :3] = np.clip(base_rgb, 0, 255).astype(np.uint8)
    atlas[y0:y1, x0:x1, 3] = np.where(r <= 1.02, 255, 0).astype(np.uint8)
    return atlas


def portal_frame(base_rgb: np.ndarray, frame_index: int, *, bedrock: bool) -> np.ndarray:
    """Render one animated frame of the emerald-cyan Stella Seed ring nebula."""
    v, u = np.mgrid[:80, :64]
    y, x = (v - 39.5) / 38.0, (u - 31.5) / 30.0
    r = np.hypot(x, y)
    a = np.arctan2(y, x)
    phase = frame_index / FRAME_COUNT * math.tau

    # Circular ring mask so the gate reads unmistakably as a round stellar ring
    ring_mask = np.clip((1.03 - r) * 8.0, 0.0, 1.0)
    rim = np.exp(-((r - 0.90) / 0.075) ** 2)

    emerald_arm = (0.5 + 0.5 * np.cos(7.5 * r - 3.0 * a - phase)) ** 6
    emerald_arm *= np.minimum(1.0, r * 4.0) * ring_mask
    indigo_arm = (0.5 + 0.5 * np.cos(5.5 * r + 2.0 * a + phase)) ** 5
    indigo_arm *= np.minimum(1.0, r * 3.0) * ring_mask

    pulse_r = 0.06 + 0.92 * (frame_index / FRAME_COUNT)
    pulse = np.exp(-((r - pulse_r) / 0.05) ** 2) * (math.sin(math.pi * frame_index / FRAME_COUNT) ** 1.4)
    core = np.exp(-(r * r) / 0.16) * (0.76 + 0.24 * math.sin(phase))

    color = (
        base_rgb.astype(float) * 0.25
        + np.array([12.0, 32.0, 48.0])
        + emerald_arm[:, :, None] * np.array([72.0, 236.0, 178.0])
        + indigo_arm[:, :, None] * np.array([74.0, 168.0, 246.0])
        + pulse[:, :, None] * np.array([202.0, 255.0, 224.0])
        + core[:, :, None] * np.array([164.0, 248.0, 206.0])
        + rim[:, :, None] * np.array([124.0, 244.0, 212.0])
    )
    alpha = (0.34 + 0.44 * emerald_arm + 0.26 * indigo_arm + 0.28 * pulse + 0.38 * core + 0.55 * rim) * ring_mask

    rng = np.random.default_rng(7731)
    for ang, rad0, offset, speed in zip(
        rng.uniform(0.0, math.tau, 24),
        rng.uniform(0.18, 0.86, 24),
        rng.uniform(0.0, math.tau, 24),
        rng.uniform(0.5, 1.5, 24),
    ):
        theta = ang + phase * speed
        sx = int(round(31.5 + math.cos(theta) * rad0 * 28.0))
        sy = int(round(39.5 + math.sin(theta) * rad0 * 35.0))
        if 1 <= sx < 63 and 1 <= sy < 79:
            power = (0.5 + 0.5 * math.sin(phase + float(offset))) ** 2.2
            spark = np.array([224.0, 255.0, 238.0])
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

    crest_pivot = [0, 43.8, 0]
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
                    "visible_bounds_width": 4.2,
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
                "animation_length": 2.8,
                "bones": {
                    "crest": {
                        "position": {
                            "0.0": [0, 0, 0],
                            "0.7": [0, 0.45, 0],
                            "1.4": [0, 0.95, 0],
                            "2.1": [0, 0.45, 0],
                            "2.8": [0, 0, 0],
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
