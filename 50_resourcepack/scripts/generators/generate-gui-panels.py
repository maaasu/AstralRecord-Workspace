#!/usr/bin/env python3
"""Generate Celestial GUI panels, the Java font, and Bedrock inventory artwork."""

from __future__ import annotations

import argparse
import importlib.util
import json
import math
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parents[2]
INK = "#101725"
NAVY = "#17243a"
BLUE = "#253852"
RIDGE = "#3d526b"
GOLD_DARK = "#6f4b37"
GOLD = "#bb8a50"
BRIGHT = "#e4bb78"
CREAM = "#f7dba5"
LAPIS = "#346389"
GLINT = "#8ccbd1"
CELL = "#3a4a54"
CELL_DARK = "#212d3d"
CELL_LIP = "#697a7d"
SLATE = "#404040"


class Raster:
    """Tiny axis-aligned pixel canvas; generation needs only Python stdlib."""

    def __init__(self, width: int, height: int, color=(0, 0, 0, 0)) -> None:
        self.width, self.height = width, height
        self.pixels = [[color] * width for _ in range(height)]

    def point(self, pos: tuple[int, int], fill: str) -> None:
        x, y = pos
        if 0 <= x < self.width and 0 <= y < self.height:
            self.pixels[y][x] = tuple(bytes.fromhex(fill.lstrip("#"))) + (255,)

    def rectangle(self, box: tuple[int, int, int, int], fill: str) -> None:
        x0, y0, x1, y1 = box
        color = tuple(bytes.fromhex(fill.lstrip("#"))) + (255,)
        for y in range(max(0, y0), min(self.height, y1 + 1)):
            self.pixels[y][max(0, x0):min(self.width, x1 + 1)] = [color] * max(0, min(self.width, x1 + 1) - max(0, x0))

    def line(self, box: tuple[int, int, int, int], fill: str) -> None:
        self.rectangle(box, fill)

    def paste(self, pixels: list[list], left: int, top: int) -> None:
        for y, row in enumerate(pixels):
            for x, color in enumerate(row):
                if color[3] and 0 <= left + x < self.width and 0 <= top + y < self.height:
                    self.pixels[top + y][left + x] = color


def png(pixels: list[list]) -> bytes:
    """Encode fixed-filter RGBA pixels reproducibly."""
    height, width = len(pixels), len(pixels[0])
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    data = b"".join(b"\0" + bytes(channel for pixel in row for channel in pixel) for row in pixels)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(data, 9)) + chunk(b"IEND", b"")


LETTERS = {
    "A": (14, 17, 17, 31, 17, 17, 17),
    "R": (30, 17, 17, 30, 20, 18, 17),
    "a": (0, 0, 6, 1, 7, 9, 7),
    "c": (0, 0, 7, 8, 8, 8, 7),
    "d": (1, 1, 7, 9, 9, 9, 7),
    "e": (0, 0, 6, 9, 15, 8, 7),
    "l": (1, 1, 1, 1, 1, 1, 1),
    "o": (0, 0, 6, 9, 9, 9, 6),
    "r": (0, 0, 11, 12, 8, 8, 8),
    "s": (0, 0, 7, 8, 6, 1, 14),
    "t": (0, 4, 14, 4, 4, 4, 3),
}
WORD = "AstralRecord"


def cut_rect(draw, box, color, cut=2):
    left, top, right, bottom = box
    for y in range(top, bottom + 1):
        inset = max(cut - (y - top), cut - (bottom - y), 0)
        draw.line((left + inset, y, right - inset, y), color)


def diamond(draw, x, y, radius, color):
    for offset in range(-radius, radius + 1):
        width = radius - abs(offset)
        draw.line((x - width, y + offset, x + width, y + offset), color)


def star(draw, x, y, size=2):
    draw.line((x - size, y, x + size, y), GOLD)
    draw.line((x, y - size, x, y + size), GOLD)
    draw.point((x, y), CREAM)


def gem(draw, x, y, size=3):
    diamond(draw, x, y, size, GOLD_DARK)
    diamond(draw, x, y - 1, size - 1, BRIGHT)
    diamond(draw, x, y, size - 1, GOLD)
    diamond(draw, x, y, size - 2, LAPIS)
    draw.point((x, y - 1), GLINT)


def logo() -> Raster:
    """Dark burgundy, antique gold and teal-gem AstralRecord plaque (70x15)."""
    draw = Raster(70, 15)
    cut_rect(draw, (1, 1, 68, 14), OUTLINE, 5)
    cut_rect(draw, (1, 0, 68, 13), BRONZE, 5)
    cut_rect(draw, (2, 0, 67, 12), BRONZE_LIGHT, 5)
    cut_rect(draw, (3, 1, 66, 12), RIBBON_DARK, 4)
    cut_rect(draw, (4, 2, 65, 11), RIBBON, 4)
    draw.line((8, 2, 61, 2), RIBBON_LIGHT)
    draw.line((8, 11, 61, 11), RIBBON_DARK)
    draw.line((9, 0, 60, 0), "#f2d68a")
    for x in range(10, 60, 4):
        draw.point((x, 1), STITCH)
        draw.point((x, 12), BRONZE)
    fantasy_gem(draw, 2, 7, 2)
    fantasy_gem(draw, 67, 7, 2)
    widths = [max(LETTERS[c]).bit_length() for c in WORD]
    x = (70 - sum(widths) - len(WORD) + 1) // 2
    for letter, width in zip(WORD, widths):
        for y, row in enumerate(LETTERS[letter]):
            for offset in range(width):
                if row & (1 << (width - offset - 1)):
                    draw.point((x + offset, y + 5), "#26060b")
        x += width + 1
    x = (70 - sum(widths) - len(WORD) + 1) // 2
    for letter, width in zip(WORD, widths):
        for y, row in enumerate(LETTERS[letter]):
            for offset in range(width):
                if row & (1 << (width - offset - 1)):
                    draw.point((x + offset, y + 4), "#e4bb78" if y >= 5 else "#ffe9a0")
        x += width + 1
    return draw


CORNER = (
    "..HHHGGGHH.",
    ".HGDDGGD.G.",
    "HGDNNGD.G..",
    "HDNLNGDG...",
    "HDNNNGG....",
    "GGDGGD.....",
    "GGDGD......",
    "GDDG.......",
    "HG.........",
    ".G.........",
    ".G.........",
)
CORNER_COLORS = {"H": BRIGHT, "G": GOLD, "D": GOLD_DARK, "N": NAVY, "L": GLINT}


def corners(draw, width, height, size=11):
    for u, v in ((0, 0), (width - 1, 0), (0, height - 1), (width - 1, height - 1)):
        x_sign = 1 if u == 0 else -1
        y_sign = 1 if v == 0 else -1
        for y, row in enumerate(CORNER[:size]):
            for x, pixel in enumerate(row[:size]):
                if pixel in CORNER_COLORS:
                    draw.point((u + x_sign * x, v + y_sign * y), CORNER_COLORS[pixel])


def frame(draw, width, height):
    cut_rect(draw, (0, 0, width - 1, height - 1), INK, 3)
    cut_rect(draw, (1, 1, width - 2, height - 2), BLUE, 2)
    cut_rect(draw, (2, 2, width - 3, height - 3), RIDGE, 2)
    cut_rect(draw, (3, 3, width - 4, height - 4), INK, 2)
    cut_rect(draw, (4, 4, width - 5, height - 5), NAVY, 1)


def orbit(draw, x, y, width, height, tilt, color):
    for angle in range(360):
        t = math.radians(angle)
        a, b = width * math.cos(t), height * math.sin(t)
        u = x + a * math.cos(tilt) - b * math.sin(tilt)
        v = y + a * math.sin(tilt) + b * math.cos(tilt)
        draw.point((round(u), round(v)), color)


def bedrock_panel():
    """24x24 Dark Fantasy 9-slice panel (nineslice_size=8) for Bedrock inventory and chests."""
    draw = Raster(24, 24)
    draw.rectangle((0, 0, 23, 23), OUTLINE)
    draw.rectangle((1, 1, 22, 22), WOOD_TONES[0])
    # Clean directional bevels so Bedrock's 8px middle strip stretches without artifacts.
    draw.line((1, 1, 22, 1), WOOD_LIGHT)
    draw.line((1, 1, 1, 22), WOOD_LIGHT)
    draw.line((2, 3, 21, 3), WOOD_TONES[1])
    draw.line((3, 2, 3, 21), WOOD_TONES[1])
    draw.line((2, 20, 21, 20), WOOD_TONES[1])
    draw.line((20, 2, 20, 21), WOOD_TONES[1])
    draw.line((1, 22, 22, 22), WOOD_DARK)
    draw.line((22, 1, 22, 22), WOOD_DARK)
    draw.rectangle((4, 4, 19, 19), OUTLINE)
    draw.rectangle((5, 5, 18, 18), INV_FACE)
    draw.line((5, 5, 17, 5), INV_LIGHT)
    draw.line((5, 5, 5, 17), INV_LIGHT)
    draw.line((6, 18, 18, 18), INV_SHADE)
    draw.line((18, 6, 18, 18), INV_SHADE)
    fantasy_corners(draw, 24, 24)
    return draw


def recipe_icon():
    """19x13 Dark Fantasy grimoire tome icon for Bedrock inventory recipe button."""
    draw = Raster(19, 13)
    # Book silhouette & dark walnut-burgundy cover.
    cut_rect(draw, (1, 0, 17, 12), OUTLINE, 1)
    draw.rectangle((2, 1, 16, 10), RIBBON)
    draw.line((2, 1, 15, 1), RIBBON_LIGHT)
    draw.line((2, 1, 2, 10), RIBBON_DARK)
    draw.line((3, 1, 3, 10), RIBBON_DARK)
    draw.line((4, 1, 4, 10), BRONZE)
    # Aged parchment pages along the bottom and right fore-edge.
    draw.line((3, 11, 16, 11), "#d7c496")
    draw.line((16, 2, 16, 10), "#cbb684")
    draw.line((4, 10, 15, 10), RIBBON_DARK)
    # Antique gold corner clasps.
    for x, y in ((2, 1), (15, 1), (2, 9), (15, 9)):
        draw.point((x, y), BRONZE_LIGHT)
    draw.point((15, 1), "#f2d68a")
    draw.point((15, 2), BRONZE)
    draw.point((14, 1), BRONZE)
    draw.point((15, 8), BRONZE)
    draw.point((14, 9), BRONZE)
    # Centered teal gem emblem on the cover.
    fantasy_gem(draw, 10, 5, 2)
    return draw


# ダークファンタジー調の木枠・アンティーク金/青緑金具・暗いワインレッドの帯・風化した暗色石盤面。
WOOD_TONES = ("#3a2415", "#2d1b0f", "#482e1b")
WOOD_LIGHT, WOOD_DARK = "#5b3c24", "#1b1008"
PANEL_FACE, PANEL_LIGHT, PANEL_SHADE = "#847e77", "#a39c93", "#423e3a"
PANEL_TONES = ("#847e77", "#7d7770", "#8b857e")
SLOT_FACE, SLOT_SHADE, SLOT_LIGHT = "#56514b", "#262320", "#9b948b"
INV_FACE, INV_LIGHT, INV_SHADE = "#332e2a", "#4d4640", "#1e1b18"
INV_SLOT_FACE, INV_SLOT_SHADE, INV_SLOT_LIGHT = "#24201d", "#13100e", "#544d46"
RIBBON, RIBBON_LIGHT, RIBBON_DARK, RIBBON_FOLD = "#58141c", "#78222d", "#360a10", "#420d14"
STITCH = "#c99b44"
BRONZE_DARK, BRONZE, BRONZE_LIGHT = "#4a3012", "#78531a", "#c99a36"
TEAL_DARK, TEAL, TEAL_GLINT = "#1a6a78", "#2899a8", "#8eeaf2"
OUTLINE = "#0d0804"
FANTASY_CORNER = (
    "OOOOOOO",
    "OggGGGD",
    "OgWGDD.",
    "OGGG...",
    "OGD....",
    "OGD....",
    "OD.....",
)
FANTASY_CORNER_COLORS = {"O": OUTLINE, "g": TEAL, "W": TEAL_GLINT, "G": BRONZE_LIGHT, "D": BRONZE}


def wood_band(draw, box, seed):
    """枠の木目。乱数は位置から決め、生成のたびに同じ画素にする。"""
    left, top, right, bottom = box
    for y in range(top, bottom + 1):
        for x in range(left, right + 1):
            value = ((x * 73856093) ^ (y * 19349663) ^ seed) % 100
            draw.point((x, y), WOOD_TONES[1] if value < 24 else WOOD_TONES[2] if value >= 90 else WOOD_TONES[0])


def stone_surface(draw, box, tones, seed):
    """風化した石盤面のわずかな陰影。位置から決定論的に色を選ぶ。"""
    left, top, right, bottom = box
    for y in range(top, bottom + 1):
        for x in range(left, right + 1):
            value = ((x * 49979687) ^ (y * 83492791) ^ seed) % 100
            draw.point((x, y), tones[1] if value < 18 else tones[2] if value >= 88 else tones[0])


def fantasy_gem(draw, x, y, size=2):
    """Antique bronze/gold bezel with a deep teal crystal and crisp glint."""
    diamond(draw, x, y, size + 1, OUTLINE)
    diamond(draw, x, y, size, BRONZE)
    if size >= 2:
        diamond(draw, x, y - 1, size - 1, BRONZE_LIGHT)
        diamond(draw, x, y, size - 1, TEAL)
        draw.point((x, y - 1), TEAL_GLINT)
    else:
        draw.point((x, y), TEAL)
        draw.point((x, y - 1), TEAL_GLINT)


def fantasy_slot(draw, x, y, tones=(SLOT_FACE, SLOT_SHADE, SLOT_LIGHT)):
    face, shade, light = tones
    draw.rectangle((x - 1, y - 1, x + 16, y + 16), face)
    draw.line((x - 1, y - 1, x + 15, y - 1), shade)
    draw.line((x - 1, y - 1, x - 1, y + 15), shade)
    draw.line((x, y + 16, x + 16, y + 16), light)
    draw.line((x + 16, y, x + 16, y + 16), light)


def dark_fantasy_slot(draw, x, y):
    """Deep charcoal-stone recessed slot for dark inventory screens."""
    draw.rectangle((x - 1, y - 1, x + 16, y + 16), INV_SLOT_FACE)
    draw.line((x - 1, y - 1, x + 15, y - 1), INV_SLOT_SHADE)
    draw.line((x - 1, y - 1, x - 1, y + 15), INV_SLOT_SHADE)
    draw.line((x, y + 16, x + 16, y + 16), INV_SLOT_LIGHT)
    draw.line((x + 16, y, x + 16, y + 16), INV_SLOT_LIGHT)
    draw.point((x - 1, y - 1), BRONZE_DARK)
    draw.point((x + 16, y + 16), BRONZE)


def ribbon(draw, width, top, bottom, surface=PANEL_FACE):
    """題名の行（文字は y 6〜13）を覆う暗いワインレッドの帯。両端は燕尾に切り込む。"""
    left, right = 4, width - 5
    draw.rectangle((left, top, right, bottom), OUTLINE)
    draw.rectangle((left + 1, top + 1, right - 1, bottom - 1), RIBBON)
    draw.line((left + 1, top + 1, right - 1, top + 1), RIBBON_LIGHT)
    draw.line((left + 1, bottom - 1, right - 1, bottom - 1), RIBBON_DARK)
    for x in range(left + 3, right - 3, 4):
        draw.line((x, top + 1, x + 1, top + 1), STITCH)
        draw.line((x, bottom - 1, x + 1, bottom - 1), STITCH)
    middle = (top + bottom) // 2
    for y in range(top + 1, bottom):
        depth = max(0, 2 - abs(y - middle))
        for edge, step in ((left, 1), (right, -1)):
            draw.point((edge + step, y), RIBBON_FOLD)
            for d in range(depth + 1):
                draw.point((edge + step * d, y), OUTLINE if d == depth else surface)


def fantasy_corners(draw, width, height):
    for u, v in ((0, 0), (width - 1, 0), (0, height - 1), (width - 1, height - 1)):
        x_sign = 1 if u == 0 else -1
        y_sign = 1 if v == 0 else -1
        for y, row in enumerate(FANTASY_CORNER):
            for x, pixel in enumerate(row):
                if pixel in FANTASY_CORNER_COLORS:
                    draw.point((u + x_sign * x, v + y_sign * y), FANTASY_CORNER_COLORS[pixel])


def fantasy_wood_frame(draw, width, height, seed, fill=None, light=None, shade=None):
    """Dark walnut wood border with outer/inner outline and optional interior fill."""
    draw.rectangle((0, 0, width - 1, height - 1), OUTLINE)
    wood_band(draw, (1, 1, width - 2, height - 2), seed)
    draw.line((1, 1, width - 2, 1), WOOD_LIGHT)
    draw.line((1, 1, 1, height - 2), WOOD_LIGHT)
    draw.line((1, height - 2, width - 2, height - 2), WOOD_DARK)
    draw.line((width - 2, 1, width - 2, height - 2), WOOD_DARK)
    draw.rectangle((4, 4, width - 5, height - 5), OUTLINE)
    if fill is not None:
        draw.rectangle((5, 5, width - 6, height - 6), fill)
        if light is not None:
            draw.line((5, 5, width - 7, 5), light)
            draw.line((5, 5, 5, height - 7), light)
        if shade is not None:
            draw.line((6, height - 6, width - 6, height - 6), shade)
            draw.line((width - 6, 6, width - 6, height - 6), shade)


def panel(rows: int) -> Raster:
    width, height = 176, 114 + 18 * rows
    draw = Raster(width, height)
    # 外線・暗色ウォールナット木枠・内側の線・風化した暗色石盤面。
    fantasy_wood_frame(draw, width, height, rows * 101)
    stone_surface(draw, (5, 5, width - 6, height - 6), PANEL_TONES, rows * 211 + 17)
    draw.line((5, 5, width - 7, 5), PANEL_LIGHT)
    draw.line((5, 5, 5, height - 7), PANEL_LIGHT)
    draw.line((6, height - 6, width - 6, height - 6), PANEL_SHADE)
    draw.line((width - 6, 6, width - 6, height - 6), PANEL_SHADE)
    ribbon(draw, width, 3, 15)

    content_y = (18 + 18 * row for row in range(rows))
    bag_top = 31 + 18 * rows
    inventory_y = [bag_top, bag_top + 18, bag_top + 36, bag_top + 58]
    for y in [*content_y, *inventory_y]:
        for column in range(9):
            fantasy_slot(draw, 8 + 18 * column, y)

    fantasy_corners(draw, width, height)
    return draw


# オーブ遠隔連携パネル（6行チェスト専用）。深い紫×アンティーク金×アメジスト結晶。
ORB_OUTLINE = "#0b0712"
ORB_FRAME_TONES = ("#211730", "#181024", "#2c1f40")
ORB_FRAME_LIGHT, ORB_FRAME_DARK = "#4a3869", "#100a1a"
ORB_SURFACE_TONES = ("#8e869c", "#867e94", "#968ea5")
ORB_SURFACE_LIGHT, ORB_SURFACE_SHADE = "#b0a7bf", "#4b4459"
ORB_WELL_TONES = ("#231b36", "#1c152d", "#2c2244")
ORB_BAND_TONES = ("#2d2442", "#251d38", "#352b4d")
ORB_RIBBON, ORB_RIBBON_LIGHT, ORB_RIBBON_DARK, ORB_RIBBON_FOLD = "#441d69", "#643094", "#260e3d", "#331452"
ORB_SLOT_FACE, ORB_SLOT_SHADE, ORB_SLOT_LIGHT = "#3a314f", "#181324", "#6e618c"
ORB_INV_SLOT_FACE, ORB_INV_SLOT_SHADE, ORB_INV_SLOT_LIGHT = "#575066", "#272330", "#9e96ad"
ORB_GEM_DARK, ORB_GEM, ORB_GEM_LIGHT, ORB_GEM_GLINT = "#5a2485", "#9d4edd", "#d19cff", "#f5e3ff"
ORB_CORNER_COLORS = {"O": ORB_OUTLINE, "g": ORB_GEM, "W": ORB_GEM_GLINT, "G": BRONZE_LIGHT, "D": BRONZE}


def orb_gem(draw, x, y, size=2):
    diamond(draw, x, y, size + 1, ORB_OUTLINE)
    diamond(draw, x, y, size, BRONZE)
    if size >= 2:
        diamond(draw, x, y - 1, size - 1, BRONZE_LIGHT)
        diamond(draw, x, y, size - 1, ORB_GEM)
        draw.point((x, y - 1), ORB_GEM_GLINT)
    else:
        draw.point((x, y), ORB_GEM)
        draw.point((x, y - 1), ORB_GEM_GLINT)


def orb_slot(draw, x, y, bright_border=True):
    face = ORB_SLOT_FACE if bright_border else ORB_INV_SLOT_FACE
    shade = ORB_SLOT_SHADE if bright_border else ORB_INV_SLOT_SHADE
    light = ORB_SLOT_LIGHT if bright_border else ORB_INV_SLOT_LIGHT
    draw.rectangle((x - 1, y - 1, x + 16, y + 16), face)
    draw.line((x - 1, y - 1, x + 15, y - 1), shade)
    draw.line((x - 1, y - 1, x - 1, y + 15), shade)
    draw.line((x, y + 16, x + 16, y + 16), light)
    draw.line((x + 16, y, x + 16, y + 16), light)
    if bright_border:
        draw.point((x - 1, y - 1), BRONZE_DARK)
        draw.point((x + 16, y + 16), BRONZE)


def _draw_segment(draw: Raster, x0: int, y0: int, x1: int, y1: int, color: str, thickness: int = 1) -> None:
    steps = max(abs(x1 - x0), abs(y1 - y0), 1)
    for i in range(steps + 1):
        x = round(x0 + (x1 - x0) * i / steps)
        y = round(y0 + (y1 - y0) * i / steps)
        for dy in range(-(thickness // 2), thickness // 2 + 1):
            for dx in range(-(thickness // 2), thickness // 2 + 1):
                draw.point((x + dx, y + dy), color)


def stella_ritual_panel() -> Raster:
    """6-row chest panel for Stella Seed triangular ritual (center disc + 3 vertex seeds)."""
    rows = 6
    width, height = 176, 114 + 18 * rows
    draw = Raster(width, height)
    # 外枠・全体ベース（紺＋金）
    draw.rectangle((0, 0, width - 1, height - 1), INK)
    draw.rectangle((1, 1, width - 2, height - 2), NAVY)
    draw.line((1, 1, width - 2, 1), RIDGE)
    draw.line((1, 1, 1, height - 2), RIDGE)
    draw.line((1, height - 2, width - 2, height - 2), INK)
    draw.line((width - 2, 1, width - 2, height - 2), INK)
    draw.rectangle((4, 4, width - 5, height - 5), INK)

    # 下部プレイヤーインベントリ盤面
    draw.rectangle((5, 126, width - 6, height - 6), BLUE)
    draw.line((5, 126, width - 6, 126), GOLD)
    draw.line((5, 127, width - 6, 127), RIDGE)
    for r in range(3):
        for c in range(9):
            orb_slot(draw, 8 + 18 * c, 140 + 18 * r, bright_border=False)
    for c in range(9):
        orb_slot(draw, 8 + 18 * c, 198, bright_border=False)

    # 上部6行領域（深い星図ネイビー盤面）
    draw.rectangle((5, 5, width - 6, 125), NAVY)
    draw.rectangle((6, 17, width - 7, 124), GOLD_DARK)
    draw.rectangle((7, 18, width - 8, 123), "#121e33")

    # 三角形の頂点中心座標（slot 4=(0,4), 22=(2,4), 38=(4,2), 42=(4,6)）
    top_pt = (8 + 18 * 4 + 8, 18 + 18 * 0 + 8)
    ctr_pt = (8 + 18 * 4 + 8, 18 + 18 * 2 + 8)
    left_pt = (8 + 18 * 2 + 8, 18 + 18 * 4 + 8)
    right_pt = (8 + 18 * 6 + 8, 18 + 18 * 4 + 8)

    # 外周の金色三角形ライン
    _draw_segment(draw, *top_pt, *left_pt, GOLD_DARK, 3)
    _draw_segment(draw, *top_pt, *right_pt, GOLD_DARK, 3)
    _draw_segment(draw, *left_pt, *right_pt, GOLD_DARK, 3)
    _draw_segment(draw, *top_pt, *left_pt, GOLD, 1)
    _draw_segment(draw, *top_pt, *right_pt, GOLD, 1)
    _draw_segment(draw, *left_pt, *right_pt, GOLD, 1)

    # 中央観測盤から3頂点への共鳴ライン（シアン）
    for vtx in (top_pt, left_pt, right_pt):
        _draw_segment(draw, *ctr_pt, *vtx, LAPIS, 3)
        _draw_segment(draw, *ctr_pt, *vtx, GLINT, 1)

    # 装飾の星点
    for sx, sy in ((26, 44), (150, 44), (26, 86), (150, 86)):
        star(draw, sx, sy, 2)

    # 専用スロット枠：エリア情報(0), 種3頂点(4,38,42), 中央観測盤(22), 下段ボタン(45,48,50)
    for col, row, accent in (
        (0, 0, False),
        (4, 0, True),
        (2, 4, True),
        (6, 4, True),
        (4, 2, True),
        (0, 5, False),
        (3, 5, False),
        (5, 5, True),
    ):
        sx, sy = 8 + 18 * col, 18 + 18 * row
        orb_slot(draw, sx, sy, bright_border=accent)
        if col == 4 and row == 2:
            # 中央観測盤スロットを金色二重枠で強調
            draw.rectangle((sx - 2, sy - 2, sx + 17, sy + 17), BRIGHT)
            orb_slot(draw, sx, sy, bright_border=True)
            gem(draw, sx + 8, sy - 4, 2)

    # タイトル帯
    left, right, top, bottom = 4, width - 5, 3, 15
    draw.rectangle((left, top, right, bottom), INK)
    draw.rectangle((left + 1, top + 1, right - 1, bottom - 1), LAPIS)
    draw.line((left + 1, top + 1, right - 1, top + 1), GLINT)
    draw.line((left + 1, bottom - 1, right - 1, bottom - 1), NAVY)
    return draw


def orb_remote_panel() -> Raster:
    """6-row chest panel themed for unified remote orb access (amethyst + antique gold)."""
    rows = 6
    width, height = 176, 114 + 18 * rows
    draw = Raster(width, height)
    draw.rectangle((0, 0, width - 1, height - 1), ORB_OUTLINE)
    stone_surface(draw, (1, 1, width - 2, height - 2), ORB_FRAME_TONES, 907)
    draw.line((1, 1, width - 2, 1), ORB_FRAME_LIGHT)
    draw.line((1, 1, 1, height - 2), ORB_FRAME_LIGHT)
    draw.line((1, height - 2, width - 2, height - 2), ORB_FRAME_DARK)
    draw.line((width - 2, 1, width - 2, height - 2), ORB_FRAME_DARK)
    draw.rectangle((4, 4, width - 5, height - 5), ORB_OUTLINE)

    # 下部の標準インベントリ領域（ラベル文字が読みやすい明るめの紫灰石盤面）
    stone_surface(draw, (5, 126, width - 6, height - 6), ORB_SURFACE_TONES, 919)
    draw.line((5, 126, width - 6, 126), BRONZE)
    draw.line((5, 127, width - 6, 127), ORB_SURFACE_LIGHT)
    draw.line((5, 127, 5, height - 7), ORB_SURFACE_LIGHT)
    draw.line((6, height - 6, width - 6, height - 6), ORB_SURFACE_SHADE)
    draw.line((width - 6, 127, width - 6, height - 6), ORB_SURFACE_SHADE)

    # 上部6行領域：深い紫の額縁帯と、中央7x4のオーブ収蔵ウェル
    stone_surface(draw, (5, 5, width - 6, 125), ORB_BAND_TONES, 929)
    draw.line((5, 125, width - 6, 125), ORB_OUTLINE)
    # 装飾ライン（左右の柱・上下の縁取り）
    draw.rectangle((6, 17, width - 7, 123), BRONZE_DARK)
    stone_surface(draw, (7, 18, width - 8, 122), ORB_BAND_TONES, 937)
    # 上辺ヘッダー装飾（1行目の空き領域）
    draw.line((12, 25, width - 13, 25), BRONZE)
    draw.line((12, 26, width - 13, 26), ORB_GEM_DARK)
    for x in (14, 32, 50, 125, 143, 161):
        draw.point((x, 25), BRONZE_LIGHT)
        draw.point((x, 26), ORB_GEM)
    orb_gem(draw, 87, 25, 2)
    # 下辺ナビゲーション装飾（6行目のボタン間）
    draw.line((29, 115, 76, 115), BRONZE)
    draw.line((29, 116, 76, 116), ORB_GEM_DARK)
    draw.line((99, 115, 146, 115), BRONZE)
    draw.line((99, 116, 146, 116), ORB_GEM_DARK)
    for x in (44, 60, 114, 130):
        diamond(draw, x, 115, 1, ORB_GEM_LIGHT)
    # 左右の柱のルーン線と鋲
    for x in (15, 160):
        draw.line((x, 38, x, 102), BRONZE_DARK)
        for y in (44, 62, 80, 98):
            orb_gem(draw, x, y, 1)

    # 中央 7x4 オーブ一覧ウェル（スロット行 1..4, 列 1..7）
    draw.rectangle((23, 33, 152, 107), ORB_OUTLINE)
    draw.rectangle((24, 34, 151, 106), BRONZE)
    draw.line((24, 34, 150, 34), BRONZE_LIGHT)
    draw.line((24, 34, 24, 105), BRONZE_LIGHT)
    stone_surface(draw, (25, 35, 150, 105), ORB_WELL_TONES, 947)
    for row in range(1, 5):
        for column in range(1, 8):
            orb_slot(draw, 8 + 18 * column, 18 + 18 * row, bright_border=True)
    # 下部ナビゲーションスロット（45=前へ, 49=情報/遠隔印, 53=次へ）
    for column in (0, 4, 8):
        orb_slot(draw, 8 + 18 * column, 18 + 18 * 5, bright_border=True)
    # 49番の枠だけ金色のハイライト縁で「遠隔連携インフォ」を強調
    draw.point((79, 107), BRONZE_LIGHT)
    draw.point((96, 107), BRONZE_LIGHT)
    draw.point((79, 124), BRONZE_LIGHT)
    draw.point((96, 124), BRONZE_LIGHT)

    # タイトル帯（ロイヤルバイオレット＋金ステッチ＋燕尾。文字領域 x=8.. を邪魔しない）
    left, right, top, bottom = 4, width - 5, 3, 15
    draw.rectangle((left, top, right, bottom), ORB_OUTLINE)
    draw.rectangle((left + 1, top + 1, right - 1, bottom - 1), ORB_RIBBON)
    draw.line((left + 1, top + 1, right - 1, top + 1), ORB_RIBBON_LIGHT)
    draw.line((left + 1, bottom - 1, right - 1, bottom - 1), ORB_RIBBON_DARK)
    for x in range(left + 3, right - 3, 4):
        draw.line((x, top + 1, x + 1, top + 1), STITCH)
        draw.line((x, bottom - 1, x + 1, bottom - 1), STITCH)
    middle = (top + bottom) // 2
    for y in range(top + 1, bottom):
        depth = max(0, 2 - abs(y - middle))
        for edge, step in ((left, 1), (right, -1)):
            draw.point((edge + step, y), ORB_RIBBON_FOLD)
            for d in range(depth + 1):
                draw.point((edge + step * d, y), ORB_OUTLINE if d == depth else ORB_FRAME_TONES[0])

    # プレイヤー所持品スロット（標準位置・見やすい暗石枠）
    bag_top = 31 + 18 * rows
    for y in (bag_top, bag_top + 18, bag_top + 36, bag_top + 58):
        for column in range(9):
            orb_slot(draw, 8 + 18 * column, y, bright_border=False)

    # 四隅の金×アメジスト金具
    for u, v in ((0, 0), (width - 1, 0), (0, height - 1), (width - 1, height - 1)):
        x_sign = 1 if u == 0 else -1
        y_sign = 1 if v == 0 else -1
        for y, row in enumerate(FANTASY_CORNER):
            for x, pixel in enumerate(row):
                if pixel in ORB_CORNER_COLORS:
                    draw.point((u + x_sign * x, v + y_sign * y), ORB_CORNER_COLORS[pixel])
    return draw


# プレイヤー情報・冒険記録モブ詳細向けの 5 行タブ切替シートパネル（案B）。
STATUS_UPPER_TONES = ("#4c453f", "#453e39", "#544c46")
STATUS_WELL_DARK = "#261e17"
STATUS_WELL_STONE = "#3b3530"
STATUS_SLOT_FACE, STATUS_SLOT_SHADE, STATUS_SLOT_LIGHT = "#3d3630", "#1a1613", "#6f655c"


def status_slot(draw, col, row, gold_ring=False, tones=(STATUS_SLOT_FACE, STATUS_SLOT_SHADE, STATUS_SLOT_LIGHT)):
    x, y = 8 + 18 * col, 18 + 18 * row
    fantasy_slot(draw, x, y, tones)
    if gold_ring:
        draw.line((x - 2, y - 2, x + 17, y - 2), BRONZE_LIGHT)
        draw.line((x - 2, y + 17, x + 17, y + 17), BRONZE)
        draw.line((x - 2, y - 2, x - 2, y + 17), BRONZE_LIGHT)
        draw.line((x + 17, y - 2, x + 17, y + 17), BRONZE)


def status_well(draw, x0, y0, x1, y1, fill):
    cut_rect(draw, (x0, y0, x1, y1), OUTLINE, 2)
    cut_rect(draw, (x0 + 1, y0 + 1, x1 - 1, y1 - 1), BRONZE, 2)
    draw.line((x0 + 3, y0 + 1, x1 - 3, y0 + 1), BRONZE_LIGHT)
    cut_rect(draw, (x0 + 2, y0 + 2, x1 - 2, y1 - 2), fill, 1)


def sheet_frame(rows, seed, *, inventory=True):
    width, height = 176, 114 + 18 * rows
    draw = Raster(width, height)
    fantasy_wood_frame(draw, width, height, seed)

    upper_bottom = 18 + 18 * rows + 3
    stone_surface(draw, (5, 5, width - 6, upper_bottom), STATUS_UPPER_TONES, seed + 31)
    draw.line((5, 5, width - 7, 5), "#696058")
    draw.line((5, 5, 5, upper_bottom - 1), "#696058")
    draw.line((5, upper_bottom, width - 6, upper_bottom), OUTLINE)

    stone_surface(draw, (5, upper_bottom + 1, width - 6, height - 6), PANEL_TONES, seed + 71)
    draw.line((5, upper_bottom + 1, width - 6, upper_bottom + 1), BRONZE)
    draw.line((5, upper_bottom + 2, width - 7, upper_bottom + 2), PANEL_LIGHT)
    draw.line((5, upper_bottom + 2, 5, height - 7), PANEL_LIGHT)
    draw.line((6, height - 6, width - 6, height - 6), PANEL_SHADE)
    draw.line((width - 6, upper_bottom + 2, width - 6, height - 6), PANEL_SHADE)

    ribbon(draw, width, 3, 15, STATUS_UPPER_TONES[0])
    if inventory:
        bag_top = 31 + 18 * rows
        for y in (bag_top, bag_top + 18, bag_top + 36, bag_top + 58):
            for col in range(9):
                fantasy_slot(draw, 8 + 18 * col, y)
    fantasy_corners(draw, width, height)
    return draw


def status_sheet_panel(kind: str, active_tab: int) -> Raster:
    """5-row tabbed status sheet for player profile and adventure mob details."""
    draw = sheet_frame(5, 521 if kind == "player" else 613)

    # 1行目: 左端にプロフィール頭（col 0）、右 7 枠（cols 2..8）にカテゴリタブ
    status_slot(draw, 0, 0, gold_ring=True)
    for col in range(2, 9):
        status_slot(draw, col, 0)

    # 2〜3行目: 中央 7x2（14枠）のステータス展開ウェル＋左右ページ送り
    status_well(draw, 22, 35, 153, 73, STATUS_WELL_DARK)
    for r in (1, 2):
        for c in range(1, 8):
            status_slot(draw, c, r)
    # 選択中タブの金枠は隣接スロットやウェル枠に上書きされないよう最後に描く
    sel_col = 2 + active_tab
    status_slot(draw, sel_col, 0, gold_ring=True)
    tx = 8 + 18 * sel_col
    draw.line((tx - 1, 16, tx + 16, 16), "#ffe9a0")
    draw.point((tx - 2, 16), OUTLINE)
    draw.point((tx + 17, 16), OUTLINE)
    status_slot(draw, 0, 2)
    status_slot(draw, 8, 2)
    fantasy_gem(draw, 15, 44, 1)
    fantasy_gem(draw, 160, 44, 1)

    # 4行目: 装飾真鍮区切り帯（視線の余白）
    draw.line((12, 80, 163, 80), BRONZE_DARK)
    draw.line((12, 81, 163, 81), BRONZE)
    fantasy_gem(draw, 87, 80, 2)
    for x in (32, 58, 117, 143):
        diamond(draw, x, 80, 1, BRONZE_LIGHT)

    # 5行目: 左右対称のクイック機能＋中央の戻るボタン
    footer_cols = (0, 1, 4, 7, 8) if kind == "player" else (1, 2, 4, 6, 7)
    for col in footer_cols:
        status_slot(draw, col, 4, gold_ring=(col == 4))

    return draw


# プレイヤー情報と共通の9px記号に合わせた、固定見出し用のドット文字。
PANEL_LETTERS = {
    "武": (".....#.#.", ".###.#...", "#########", "...#.#...", ".#.###...", ".#.#..#..", ".#.#..#.#", ".####..##", "#.......#"),
    "具": (".#######.", ".#.....#.", ".#######.", ".#.....#.", ".#######.", ".#.....#.", "#########", "..#...#..", ".#.....#."),
    "ア": (".........", "#########", "........#", "....#..#.", "....#.#..", "....#....", "...#.....", "..#......", ".#......."),
    "ク": ("...#.....", "...#.....", "..######.", "..#....#.", ".#.....#.", "......#..", ".....#...", "...##....", "..#......"),
    "セ": ("..#......", "..#......", "..#...###", "######..#", "..#....#.", "..#...#..", "..#......", "..#......", "...#####."),
    "サ": ("..#...#..", "..#...#..", "#########", "..#...#..", "..#...#..", "......#..", ".....#...", "....#....", "..##....."),
    "リ": ("......#..", "..#...#..", "..#...#..", "..#...#..", "..#...#..", "......#..", ".....#...", "....#....", "..##....."),
    "ー": (".........", ".........", ".........", ".........", "#########", ".........", ".........", ".........", "........."),
    "左": ("...#.....", "...#.....", "#########", "..#......", "..#######", ".#...#...", "#....#...", ".....#...", "..#######"),
    "ッ": (".........", ".........", ".........", "...#...#.", ".#..#..#.", "..#....#.", "......#..", ".....#...", "...##...."),
    # 画数の多い「通常攻撃」は11pxで収める。
    "通": ("#...#######", ".#....#..#.", ".......##..", "....#######", "....#..#..#", "##..#######",
           ".#..#..#..#", ".#..#######", ".#..#..#.##", "#.#........", "...########"),
    "常": ("..#..#..#..", "...#.#.#...", "###########", "#.........#", "..#######..", "..#.....#..",
           "..#######..", ".....#.....", ".#########.", ".#...#...#.", ".#...#..##."),
    "攻": ("......#....", "#####.#....", "..#...#####", "..#..#...#.", "..#.#.#..#.", "..#...#..#.",
           "..#....##..", "...##..##..", "###...#..#.", ".....#....#", "....#......"),
    "撃": ("#####..##..", "..#...#..#.", "#####.#..##", "#.#.#..##..", "#####.#..#.", "..#..#....#",
           "..#######..", ".....#.....", ".#########.", ".....#.....", "...###....."),
}


def panel_label(draw, x, y, text, color):
    for letter in text:
        for dy, row in enumerate(PANEL_LETTERS[letter]):
            for dx, pixel in enumerate(row):
                if pixel == "#":
                    draw.point((x + dx, y + dy + 1), OUTLINE)
                    draw.point((x + dx, y + dy), color)
        x += len(PANEL_LETTERS[letter][0]) + 1


GOLD_SLOT = ("#4c3922", "#25170b", BRIGHT)


def equipment_panel() -> Raster:
    draw = sheet_frame(6, 733)
    status_symbol(draw, 2, 31, 21)
    status_symbol(draw, 3, 42, 21)
    panel_label(draw, 55, 21, "武具", "#c3e1ff")
    status_symbol(draw, 4, 86, 21)
    panel_label(draw, 99, 21, "アクセサリー", "#94efe1")

    # 両端のロック枠を含む9列。内側は x=7..168、y=35..106 で18px角の枠に一致。
    status_well(draw, 5, 33, 170, 108, STATUS_WELL_DARK)
    status_slot(draw, 0, 0, gold_ring=True)
    for index in (10, 11, 19, 20, 21, 29, 38):
        status_slot(draw, index % 9, index // 9, tones=("#303d4c", "#0d141c", "#91b3d0"))
    for index in (23, 31, 32, 33, 39, 40, 41, 42, 43):
        status_slot(draw, index % 9, index // 9, tones=("#233f3b", "#091c19", "#69baae"))
    for index in (27, 36, 26, 35, 44):
        status_slot(draw, index % 9, index // 9, tones=("#231f1c", "#100e0c", "#514942"))
    status_slot(draw, 7, 1, tones=GOLD_SLOT)  # ペット
    status_slot(draw, 4, 5, tones=GOLD_SLOT)
    return draw


def skill_manager_panel() -> Raster:
    draw = sheet_frame(6, 811, inventory=False)
    # 上段のスキル一覧とページ操作。47番は割り当て先の選択中だけ現れる。
    status_well(draw, 5, 15, 170, 108, STATUS_WELL_DARK)
    for row in range(5):
        for col in range(9):
            status_slot(draw, col, row, tones=("#433d36", "#191510", "#978a7c"))
    for col in (0, 8):
        status_slot(draw, col, 5)
    status_slot(draw, 4, 5, tones=GOLD_SLOT)

    # 下段は所持品の表示を置換する。左クリックと通常攻撃、パッシブ、アクション、プリセットの順。
    top = 31 + 18 * 6
    status_well(draw, 5, top - 3, 170, top + 54, STATUS_WELL_DARK)
    for col in (0, 8):
        fantasy_slot(draw, 8 + 18 * col, top)
    panel_label(draw, 30, top + 3, "左クリック", CREAM)
    status_symbol(draw, 2, 87, top + 3)
    panel_label(draw, 100, top + 2, "通常攻撃", CREAM)
    for col in range(9):
        x = 8 + 18 * col
        fantasy_slot(draw, x, top + 18, ("#2e4733", "#122118", "#87bd73"))
        fantasy_slot(draw, x, top + 36, ("#283d54", "#101927", "#80b7ed"))
        fantasy_slot(draw, x, top + 58, ("#52422c", "#25190c", "#dcb260"))
    return draw


def bestiary_panel() -> Raster:
    """冒険記録。概要、出現元4種、検索2種の下に9×4の収集枠を並べる。"""
    draw = sheet_frame(6, 907)
    status_well(draw, 5, 15, 170, 126, STATUS_WELL_DARK)
    status_slot(draw, 0, 0, tones=GOLD_SLOT)
    for col in range(2, 6):
        status_slot(draw, col, 0, tones=("#41342e", "#21130c", "#cf9562"))
    for col in (7, 8):
        status_slot(draw, col, 0, tones=("#294440", "#0d201f", "#79cbbd"))
    # 上端の左右に革の綴じ紐。アイコンのない列にだけ配置する。
    for x in (34, 124):
        draw.rectangle((x - 3, 17, x + 2, 34), WOOD_DARK)
        draw.rectangle((x - 2, 17, x + 1, 34), GOLD_DARK)
        for y in (20, 26, 32):
            draw.line((x - 4, y, x + 3, y), OUTLINE)
            draw.line((x - 4, y - 1, x + 3, y - 1), BRIGHT)

    for row in range(1, 5):
        for col in range(9):
            status_slot(draw, col, row, tones=("#564735", "#271c13", "#ad9270"))

    # 開いた本のページの縁と中央の赤いしおり。戻るボタンをしおりに揃える。
    for left, right in ((25, 78), (97, 150)):
        cut_rect(draw, (left, 107, right, 124), GOLD_DARK)
        cut_rect(draw, (left + 1, 107, right - 1, 122), BRIGHT)
        for y in (110, 114, 118):
            draw.line((left + 1, y, right - 1, y), GOLD)
            draw.line((left + 2, y + 1, right - 2, y + 1), CREAM)
    draw.rectangle((76, 107, 99, 124), RIBBON)
    for col in (0, 8):
        status_slot(draw, col, 5)
    status_slot(draw, 4, 5, tones=GOLD_SLOT)
    return draw


STATUS_MINI_PALETTE = {
    ".": None,
    "K": "#180f0a",
    "R": "#9e2a35",
    "r": "#d45c62",
    "G": "#c99a36",
    "H": "#f0cf7b",
    "S": "#9e968b",
    "s": "#dad3c6",
    "B": "#487094",
    "b": "#8ab2d0",
    "T": "#2899a8",
    "t": "#8eeaf2",
    "V": "#684480",
    "v": "#ac86c4",
    "P": "#efe0ba",
    "L": "#72482a",
    "l": "#a47046",
    "O": "#d06e30",
    "o": "#f6ae60",
}
STATUS_MINI_GLYPHS = (
    # \ue620 RESOURCE (heart crest)
    (".KK...KK.", "KrRK.KRRK", "KrrRKRrRK", "KrRRRRRRK", ".KRRRRRK.", "..KRRRK..", "...KRK...", "....K....", "........."),
    # \ue621 PRIMARY (scroll)
    (".KKKKKKK.", "KGGGGGGGK", "KPPPPPPPK", "KPPLLLPPK", "KPPPPPPPK", "KPPLLLPPK", "KGGGGGGGK", ".KKKKKKK.", "........."),
    # \ue622 OFFENSE (broadsword)
    ("......KKK", ".....KssK", "....KssSK", "...KssSK.", ".KKssSK..", "KHHSSK...", ".KHGK....", "KLKHK....", "KK..K...."),
    # \ue623 DEFENSE (heater shield)
    (".KKKKKKK.", "KHHHHHHHK", "KHBBsBBHK", "KHbBsBBHK", "KHsssssHK", ".KBBsBBK.", "..KBsBK..", "...KHK...", "....K...."),
    # \ue624 ELEMENT (tri-crystal)
    ("...KKK...", "..KHHGK..", "..KHGK...", ".KK.K.KK.", "KoOK.KTtK", "KOOK.KTTK", ".KK...KK.", ".........", "........."),
    # \ue625 CONDITION (affliction vial)
    ("...KKK...", "...KLK...", "..KSSSK..", ".KSVVVSK.", "KSVvvVVSK", "KSVVVVVSK", ".KSVVVSK.", "..KKKKK..", "........."),
    # \ue626 UTILITY (winged boot)
    ("..KKKK...", "KPPHHHK..", "KPPKllK..", ".KKKllKK.", "..KllllLK", "..KLLLLLK", "..KKKKKKK", ".........", "........."),
)


def status_symbol(draw, index, left, top):
    for y, row in enumerate(STATUS_MINI_GLYPHS[index]):
        for x, ch in enumerate(row):
            color = STATUS_MINI_PALETTE[ch]
            if color is not None:
                draw.point((left + x, top + y), color)


def status_tooltip_icons() -> Raster:
    """63x9 horizontal bitmap strip of seven 9x9 status category tooltip icons."""
    draw = Raster(9 * len(STATUS_MINI_GLYPHS), 9)
    for index in range(len(STATUS_MINI_GLYPHS)):
        status_symbol(draw, index, index * 9, 0)
    return draw


def tooltip_background() -> Raster:
    """アイテム説明の地（濃い紫）。位置と角の落とし方は以前の説明枠と同じ。"""
    draw = Raster(100, 100)
    cut_rect(draw, (8, 8, 91, 91), "#0e0812", 2)
    cut_rect(draw, (10, 10, 89, 89), "#18101c", 0)
    return draw


def tooltip_frame() -> Raster:
    """説明の縁：上の明るい金から下の暗い金へ。四隅の近くは光らせる。"""
    draw = Raster(100, 100)
    top, bottom = (0xe7, 0xc4, 0x5e), (0x7a, 0x5a, 0x22)

    def shade(y):
        t = (y - 9) / 81
        return "#" + "".join(f"{round(a + (b - a) * t):02x}" for a, b in zip(top, bottom))

    draw.line((10, 9, 89, 9), shade(9))
    draw.line((10, 90, 89, 90), shade(90))
    for y in range(10, 90):
        draw.point((9, y), shade(y))
        draw.point((90, y), shade(y))
    for x, y in ((10, 9), (11, 9), (9, 10), (9, 11), (89, 9), (88, 9), (90, 10), (90, 11)):
        draw.point((x, y), "#fff3b0")
    return draw


CHAPTER_GLYPHS = ROOT / "sources/gui-source/chapter-glyphs.json"
CHAPTER_NAME = "グラスボアを1体倒そう"
CHAPTER_LABELS = ("チャプター一覧", "手順を見る", "第1章", CHAPTER_NAME, "次のステップ", "攻略結果",
                  "現在", "完了", "一覧", "戻る")


def chapter_font_source(client_jar, assets_dir):
    """Extract binary 16x16 masks in Java 1.21.11 Japanese provider order."""
    from minecraft_pixel_font import CLIENT_SHA1, bitmap_advance, load_glyphs

    letters = sorted(set("".join(CHAPTER_LABELS)))
    masks = load_glyphs(client_jar, assets_dir, {ord(c) for c in letters})
    glyphs = {}
    for letter in letters:
        mask = masks[ord(letter)]
        if mask.size != (16, 16) or not set(mask.tobytes()).issubset({0, 255}) or not mask.getbbox():
            raise ValueError(f"Expected a non-empty 1-bit 16x16 source for {letter}")
        # These fixed labels use full-width Japanese glyphs (8+1 logical pixels).
        # Their only ASCII character is the vanilla bitmap digit one (5+1 pixels).
        advance = bitmap_advance(mask) if letter.isascii() else 9
        rows = mask.convert("1").tobytes().hex()
        glyphs[letter] = [advance, rows]
    return {"source": "Minecraft Java Edition 1.21.11 (asset index 29), ja_jp, uniform=false",
            "client_sha1": CLIENT_SHA1, "height": 16, "pixels_per_gui_unit": 2,
            "providers": ["minecraft:font/ascii.png", "minecraft:font/unifont_jp.zip", "minecraft:font/unifont.zip"],
            "license": "licenses/LICENSE-Unifont-17.0.01.txt (Unihex); Mojang Studios (ASCII)",
            "glyphs": glyphs}


def chapter_label(draw, glyphs, text, center_x, y, color=CREAM):
    """Render native 1-bit glyphs at 2x, without filtering, added bold or outlines."""
    width = 2 * (sum(glyphs[c][0] for c in text) - 1)
    left, top = round(center_x * 2 - width / 2), y * 2
    if left < 0 or left + width > draw.width or top < 0 or top + 16 > draw.height:
        raise ValueError(f"Chapter text exceeds the menu: {text}")
    rgba = tuple(bytes.fromhex(color[1:])) + (255,)
    for c in text:
        advance, bitmap = glyphs[c]
        for row in range(16):
            bits = int(bitmap[row * 4:row * 4 + 4], 16)
            for column in range(16):
                if bits & (0x8000 >> column):
                    draw.pixels[top + row][left + column] = rgba
        left += 2 * advance


def chapter_panel(variant, glyphs):
    """Overlay only the upper 125 GUI pixels. Inventory and hotbar remain native."""
    base = panel(6)
    # Clear the standard grid while retaining the wooden frame, the bevel and the title ribbon.
    stone_surface(base, (6, 16, 169, 124), PANEL_TONES, 709)
    def field(left, top, right, bottom, face):
        cut_rect(base, (left, top, right, bottom), BRONZE, 2)
        cut_rect(base, (left+1, top+1, right-1, bottom-1), face, 2)
    def button_slot(index):
        fantasy_slot(base, 8 + 18 * (index % 9), 18 + 18 * (index // 9))
    overview = variant == "list"
    if overview:
        field(25, 17, 150, 88, "#281c13")
        field(66, 49, 109, 73, "#1a110b")
        button_slot(22)
    else:
        field(8, 17, 167, 36, "#281c13")
        # The book is physically in slot 4. Put the chapter name on its own line.
        button_slot(4)
        field(8, 38, 167, 50, "#191009")
        field(25, 53, 150, 70, "#1f2a1d")
        button_slot(22)
        for index in range(28, 34):
            button_slot(index)
    divider_y = 102 if overview else 98
    base.line((8, divider_y, 167, divider_y), BRONZE)
    for index in ([49] if overview else [45, 49]):
        button_slot(index)
    # Slot 51 is drawn by the plugin only while a reward is actually claimable.
    art = Raster(352, 250)
    art.pixels = [[pixel for pixel in row for _ in range(2)] for row in base.pixels[:125] for _ in range(2)]
    if overview:
        chapter_label(art, glyphs, "チャプター一覧", 88, 28)
        chapter_label(art, glyphs, "手順を見る", 88, 79, "#a8d2d8")
    else:
        chapter_label(art, glyphs, "第1章", 43, 22, "#a8d2d8")
        chapter_label(art, glyphs, "完了" if variant == "complete" else "現在", 130, 22, BRIGHT)
        chapter_label(art, glyphs, CHAPTER_NAME, 88, 40)
        chapter_label(art, glyphs, "攻略結果" if variant == "complete" else "次のステップ", 52, 57)
        chapter_label(art, glyphs, "一覧", 34, 112, "#262320")
    chapter_label(art, glyphs, "戻る", 106, 112, "#262320")
    return art


def assets() -> dict[Path, bytes]:
    result: dict[Path, bytes] = {}
    providers: list[dict] = [
        {"type": "space", "advances": {"\uea00": -8, "\uea01": -169}}
    ]
    for rows in range(1, 7):
        image = panel(rows)
        result[ROOT / f"assets/astralrecord/textures/gui/panel_{rows}.png"] = png(image.pixels)
        providers.append({
            "type": "bitmap",
            "file": f"astralrecord:gui/panel_{rows}.png",
            "height": image.height,
            "ascent": 13,
            "chars": [chr(0xEA0F + rows)],
        })
    providers[0]["advances"].update({"\uea02": -177, "\uea03": -1})
    data = json.loads(CHAPTER_GLYPHS.read_text(encoding="utf-8"))
    if set(data["glyphs"]) != set("".join(CHAPTER_LABELS)):
        raise ValueError("Chapter label alphabet changed; refresh the chapter font source")
    for i, variant in enumerate(("list", "active", "complete")):
        texture = f"gui/panel_chapter_{variant}.png"
        result[ROOT / f"assets/astralrecord/textures/{texture}"] = png(chapter_panel(variant, data["glyphs"]).pixels)
        pair = chr(0xEA20 + i*2) + chr(0xEA21 + i*2)
        providers.append({"type": "bitmap", "file": f"astralrecord:{texture}",
                          "height": 125, "ascent": 13, "chars": [pair]})
    orb_remote = orb_remote_panel()
    result[ROOT / "assets/astralrecord/textures/gui/panel_orb_remote.png"] = png(orb_remote.pixels)
    providers.append({
        "type": "bitmap",
        "file": "astralrecord:gui/panel_orb_remote.png",
        "height": orb_remote.height,
        "ascent": 13,
        "chars": ["\uea26"],
    })
    stella_ritual = stella_ritual_panel()
    result[ROOT / "assets/astralrecord/textures/gui/panel_stella_ritual.png"] = png(stella_ritual.pixels)
    providers.append({
        "type": "bitmap",
        "file": "astralrecord:gui/panel_stella_ritual.png",
        "height": stella_ritual.height,
        "ascent": 13,
        "chars": ["\uea27"],
    })
    for name, image, glyph in (("equipment", equipment_panel(), "\uea28"),
                               ("skill_manager", skill_manager_panel(), "\uea29"),
                               ("bestiary", bestiary_panel(), "\uea2a")):
        texture = f"gui/panel_{name}.png"
        result[ROOT / f"assets/astralrecord/textures/{texture}"] = png(image.pixels)
        providers.append({
            "type": "bitmap",
            "file": f"astralrecord:{texture}",
            "height": image.height,
            "ascent": 13,
            "chars": [glyph],
        })
    for kind, base_code in (("player", 0xEA30), ("adventure", 0xEA38)):
        for tab in range(7):
            sheet = status_sheet_panel(kind, tab)
            texture = f"gui/panel_status_{kind}_{tab}.png"
            result[ROOT / f"assets/astralrecord/textures/{texture}"] = png(sheet.pixels)
            providers.append({
                "type": "bitmap",
                "file": f"astralrecord:{texture}",
                "height": sheet.height,
                "ascent": 13,
                "chars": [chr(base_code + tab)],
            })
    result[ROOT / "assets/astralrecord/font/gui.json"] = (
        json.dumps({"providers": providers}, ensure_ascii=True, indent=2) + "\n"
    ).encode("utf-8")
    result[ROOT / "assets/astralrecord/textures/font/status_icons.png"] = png(status_tooltip_icons().pixels)
    result[ROOT / "assets/astralrecord/font/status_icons.json"] = (
        json.dumps({
            "providers": [
                {
                    "type": "bitmap",
                    "file": "astralrecord:font/status_icons.png",
                    "height": 9,
                    "ascent": 8,
                    "chars": ["".join(chr(0xE620 + i) for i in range(len(STATUS_MINI_GLYPHS)))],
                }
            ]
        }, ensure_ascii=True, indent=2) + "\n"
    ).encode("utf-8")
    tooltip = ROOT / "assets/astralrecord/textures/gui/sprites/tooltip"
    result[tooltip / "shared_item_background.png"] = png(tooltip_background().pixels)
    result[tooltip / "shared_item_frame.png"] = png(tooltip_frame().pixels)
    bedrock = ROOT / "bedrock/textures/ui/astralrecord"
    result[bedrock / "inventory_panel.png"] = png(bedrock_panel().pixels)
    result[bedrock / "inventory_panel.json"] = (
        json.dumps({"nineslice_size": 8, "base_size": [24, 24]}, indent=2) + "\n"
    ).encode("utf-8")
    result[bedrock / "inventory_wordmark.png"] = png(logo().pixels)
    result[bedrock / "inventory_recipe_icon.png"] = png(recipe_icon().pixels)
    return result


def preview(path: Path) -> None:
    """Render a native-grid layout mock; it is not a Minecraft screenshot."""
    canvas = Raster(600, 266, (23, 31, 38, 255))
    patterns = {
        "A":"010/101/111/101/101", "C":"011/100/100/100/011", "D":"110/101/101/101/110",
        "E":"111/100/110/100/111", "F":"111/100/110/100/100", "G":"011/100/101/101/011",
        "H":"101/101/111/101/101",
        "I":"111/010/010/010/111", "K":"101/101/110/101/101", "L":"100/100/100/100/111",
        "M":"101/111/111/101/101", "N":"101/111/111/111/101", "O":"010/101/101/101/010",
        "P":"110/101/110/100/100", "R":"110/101/110/101/101", "S":"011/100/010/001/110",
        "T":"111/010/010/010/010", "U":"101/101/101/101/111", "V":"101/101/101/101/010",
        "W":"101/101/111/111/101", "X":"101/101/010/101/101", "Y":"101/101/010/010/010",
        "1":"010/110/010/010/111", "3":"110/001/010/001/110", "6":"011/100/110/101/010",
        "8":"010/101/010/101/010", "-":"000/000/111/000/000", "/":"001/001/010/100/100",
        " ":"000/000/000/000/000",
    }
    def label(text: str, left: int, top: int, color: str) -> None:
        for i, char in enumerate(text.upper()):
            for y, row in enumerate(patterns.get(char, patterns[" "]).split("/")):
                for x, pixel in enumerate(row):
                    if pixel == "1":
                        canvas.point((left + i * 4 + x, top + y), color)
    label("GUI PANEL LAYOUT MOCK - NATIVE 18PX GRID - NOT A GAME SCREENSHOT", 12, 12, "#f7dea0")
    spec = importlib.util.spec_from_file_location("gui_art", Path(__file__).with_name("generate-gui-assets.py"))
    art = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(art)
    source = json.loads(art.SOURCE.read_text(encoding="utf-8-sig"))
    for rows, left, top in ((6, 12, 32), (3, 210, 32), (1, 408, 32)):
        image = panel(rows)
        canvas.paste(image.pixels, left, top)
        label(f"ASTRALRECORD / {rows} ROWS", left + 8, top + 6, "#f7dea0")
        label("INVENTORY", left + 8, top + 18 * rows + 22, "#404040")
        for index, role in enumerate(("menu", "equipment", "quest", "currency", "settings")):
            canvas.paste(art.design(role, source), left + 8 + 18 * index, top + 18)
    path.parent.mkdir(parents=True, exist_ok=True)
    pixels = [[color for color in row for _ in range(2)] for row in canvas.pixels for _ in range(2)]
    path.write_bytes(png(pixels))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check generated bytes without writing them")
    parser.add_argument("--preview", type=Path, help="Optional layout mock output, never a client screenshot")
    parser.add_argument("--refresh-chapter-font", action="store_true", help="Extract vanilla chapter glyphs from the supplied client assets (Pillow)")
    parser.add_argument("--client-jar", type=Path, help="Official 1.21.11 client JAR for font extraction")
    parser.add_argument("--assets-dir", type=Path, help="Minecraft assets directory with indexes/29.json and objects/")
    parser.add_argument("--chapter-only", action="store_true", help="Write or check only Java chapter panels and gui.json")
    args = parser.parse_args()
    if args.refresh_chapter_font:
        if args.client_jar is None or args.assets_dir is None:
            parser.error("--refresh-chapter-font requires --client-jar and --assets-dir")
        source = json.dumps(chapter_font_source(args.client_jar, args.assets_dir), ensure_ascii=False, indent=2) + "\n"
        if args.check:
            if CHAPTER_GLYPHS.read_text(encoding="utf-8") != source:
                raise SystemExit("Chapter glyphs differ from the specified client")
        else:
            CHAPTER_GLYPHS.write_text(source, encoding="utf-8")
    mismatches = []
    for path, expected in assets().items():
        if args.chapter_only and not (path.name.startswith("panel_chapter_") or path.name == "gui.json"):
            continue
        if args.check:
            actual = path.read_bytes() if path.exists() else None
            if actual is not None and path.suffix == ".json":
                actual = actual.replace(b"\r\n", b"\n")
            if actual != expected:
                mismatches.append(str(path.relative_to(ROOT)))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(expected)
    if mismatches:
        raise SystemExit("Out-of-date GUI assets: " + ", ".join(mismatches))
    if args.preview:
        preview(args.preview)
    print("GUI panels: six Java layouts, tooltip, font and Bedrock inventory artwork")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
