#!/usr/bin/env python3
"""Java版の挑戦開始パネル（ダンジョンの生成図・ボスの伝承）の字形・文字フォント・サーバー用の配置情報を生成します。

パネルは 104×62 論理px（タイトル倍率4で 1 論理px = GUI 4px）。絵柄は 1 論理px = 8 画素のビットマップ字形で、
1 字形は 256×256 画素に収まるよう分割します。文字は Noto Sans JP の太さ別の部分フォントを ttf 定義で読み込み、
行ごとの縦位置は shift で決めます。横位置はサーバーが小数の字送り（space 定義）で合わせます。

再生成（固定版のフォントが必要）:
    uv run --no-project --with pillow==13.0.0 --with fonttools==4.60.1 \
        python 50_resourcepack/scripts/generate-challenge-panel.py NotoSansJP[wght].ttf
配布物の整合確認だけ:
    python 50_resourcepack/scripts/generate-challenge-panel.py --check
"""

import argparse
from hashlib import sha256
import json
import math
from pathlib import Path
import random

from PIL import Image, ImageDraw, ImageFilter, ImageFont

PACK = Path(__file__).resolve().parents[2]
NAMESPACE = "astralrecord"
FONT_DIR = PACK / "assets/astralrecord/font"
TEXTURE_DIR = PACK / "assets/astralrecord/textures/font/challenge_panel"
TTF_DIR = FONT_DIR / "challenge_panel"
METADATA = PACK / "hud-metadata/challenge-panel.json"
ADVANCES = PACK / "hud-metadata/challenge-panel-advances.txt"
VERSION = PACK / "versions/challenge-panel-version.txt"
HEAD_DIR = PACK / "assets/astralrecord/textures/item/gui"
ART_FONT = "challenge_panel"
TEXT_FONT_PREFIX = "challenge_panel_"
FONT_SOURCE = (
    "https://raw.githubusercontent.com/google/fonts/295d98a7a0c17c68f1341eaeea354e7960ea70d3/"
    "ofl/notosansjp/NotoSansJP%5Bwght%5D.ttf"
)
FONT_SHA256 = "c2f3b4d463500a2ddcd3849cded1fceeb9fd6d1c32e6cbecd568453ba50fc68f"

PW, PH = 104, 62
S = 8                       # 絵柄の画素密度（画素 / 論理px）
BASELINE = 28               # タイトルの基準線（画面中央の 3 論理px 上）をパネル上端から測った位置
MAX_GLYPH = 256             # Java のフォントページに収まる字形の最大画素
OVERSAMPLE = 16             # GUI 倍率4・タイトル倍率4で 1 論理px = 16 画面px
WEIGHTS = (500, 700, 800)
ART_BASE = 0xE000
SPACE_BASE = 0xF000
SPACE_STEPS = (0.125, 0.25, 0.5, 1, 2, 4, 8, 16, 32, 64, 128)

TEAL, TEAL_HI, GOLD, EMBER = (113, 225, 218), (226, 255, 251), (243, 201, 112), (255, 122, 74)

# ------------------------------------------------------------------ 配置（論理px、パネル左上基準）
MAP_BOX = (3, 15, 73, 57)
CELL = 4.5
COLUMNS, ROWS = 15, 8
MAP_ORIGIN = (3 + (70 - COLUMNS * CELL) / 2, 19.5)
TILE_W, TILE_H = 7, 9
TILE_CX, TILE_CY = 3.5, 5.5
COL = (76, 101)
LORE_BOX = (28, 17, 74, 56)
PORTRAIT = (3, 17, 25, 47)
SEGMENT_Y = 58.7
CHIP_Y = LORE_BOX[3] - 4.6

# 文字の行: (大きさ, 太さ, 文字の上端の y)。ttf の shift は基準線からのずれ。
TEXT_STYLES = {
    "d_name": (4.6, 700, 3.2),
    "d_info": (2.3, 500, 9.9),
    "d_status": (2.6, 700, 40.9),
    "d_row1": (2.4, 500, 46.4),
    "d_row2": (2.4, 500, 51.9),
    "d_banner": (6.2, 800, 31.6),
    "b_name": (5.0, 800, 3.4),
    "b_title": (2.5, 500, 10.0),
    "b_level": (3.6, 800, 49.6),
    "b_lore_label": (2.5, 700, 18.4),
    "b_lore0": (2.25, 500, 24.0),
    "b_lore1": (2.25, 500, 27.7),
    "b_lore2": (2.25, 500, 31.4),
    "b_lore3": (2.25, 500, 35.1),
    "b_lore4": (2.25, 500, 38.8),
    "b_tag": (2.2, 700, 51.8),
    "b_status": (2.5, 700, 43.3),
    "b_row1": (2.4, 500, 48.8),
    "b_row2": (2.4, 500, 54.3),
    "b_banner": (7.0, 800, 25.7),
}
ASCENT_EM = 0.86            # 文字の上端から基準線までの比率（Noto Sans JP の字面に合わせた値）


def P(v):
    return int(round(v * S))


def rng(seed):
    return random.Random(seed)


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(len(a)))


# ------------------------------------------------------------------ 絵柄の部品
def chamfer(w, h, c):
    return [(c, 0), (w - 1 - c, 0), (w - 1, c), (w - 1, h - 1 - c), (w - 1 - c, h - 1), (c, h - 1), (0, h - 1 - c), (0, c)]


def inset(poly, d, w, h):
    cx, cy = (w - 1) / 2, (h - 1) / 2
    return [(x + (d if x < cx else -d if x > cx else 0), y + (d if y < cy else -d if y > cy else 0)) for x, y in poly]


def noise_fill(im, box, base, amp, seed, mask=None):
    r = rng(seed)
    x0, y0, x1, y1 = box
    px = im.load()
    for y in range(y0, y1):
        for x in range(x0, x1):
            if mask and not mask(x, y):
                continue
            n = r.randint(-amp, amp)
            if r.random() < .015:
                n -= amp * 2
            px[x, y] = (max(0, base[0] + n), max(0, base[1] + n), max(0, base[2] + n), base[3])


def bronze_frame(im, accent, seed):
    """面取りの外枠：暗線・青銅の帯・鋲、四隅と上辺中央の飾り。"""
    w, h = im.size
    d = ImageDraw.Draw(im)
    c = P(3)
    outer = chamfer(w, h, c)
    d.polygon(outer, fill=(35, 29, 36, 246))
    mask_im = Image.new("L", (w, h))
    ImageDraw.Draw(mask_im).polygon(inset(outer, P(2), w, h), fill=255)
    mp = mask_im.load()
    noise_fill(im, (0, 0, w, h), (34, 28, 35, 246), 3, seed, lambda x, y: mp[x, y])
    bands = [((22, 14, 16), 2), ((74, 50, 38), 3), ((122, 86, 60), 4), ((150, 106, 72), 3), ((92, 64, 48), 2), ((18, 13, 17), 2)]
    t = 0
    for color, width in bands:
        for _ in range(width):
            poly = inset(outer, t, w, h)
            d.line(poly + [poly[0]], fill=color + (255,))
            t += 1
    d.line((c + 4, 4, w - c - 5, 4), fill=(226, 174, 118))
    d.line((c + 4, 5, w - c - 5, 5), fill=(186, 138, 98))
    d.line((c + 4, h - 6, w - c - 5, h - 6), fill=(60, 40, 32))
    for x in range(P(8), w - P(6), P(12)):
        for y in (P(1.1), h - P(1.1) - 1):
            d.ellipse((x - 3, y - 3, x + 3, y + 3), fill=(150, 100, 70), outline=(40, 26, 22))
            d.point((x - 1, y - 1), fill=(255, 224, 170))
    for x, y in ((P(2.2), P(2.2)), (w - P(2.2), P(2.2)), (P(2.2), h - P(2.2)), (w - P(2.2), h - P(2.2))):
        d.polygon([(x, y - 9), (x + 9, y), (x, y + 9), (x - 9, y)], fill=(60, 40, 32), outline=(226, 174, 118))
        d.polygon([(x, y - 4), (x + 4, y), (x, y + 4), (x - 4, y)], fill=accent)
    cx = w // 2
    d.polygon([(cx - 26, 0), (cx + 26, 0), (cx + 16, 12), (cx - 16, 12)], fill=(74, 50, 38), outline=(226, 174, 118))
    d.polygon([(cx, 1), (cx + 8, 6), (cx, 11), (cx - 8, 6)], fill=accent, outline=(255, 240, 210))
    d.point((cx - 2, 4), fill=(255, 255, 255))


def well(im, box, fill, seed, light=(70, 56, 62), dark=(10, 8, 12)):
    d = ImageDraw.Draw(im)
    x0, y0, x1, y1 = box
    noise_fill(im, (x0, y0, x1, y1), fill, 2, seed)
    for i in range(3):
        d.line((x0 + i, y0 + i, x1 - 1 - i, y0 + i), fill=dark)
        d.line((x0 + i, y0 + i, x0 + i, y1 - 1 - i), fill=dark)
    d.line((x0, y1 - 1, x1 - 1, y1 - 1), fill=light)
    d.line((x1 - 1, y0, x1 - 1, y1 - 1), fill=light)


def masonry(im, box, seed, moss=True, tones=((74, 64, 70), (86, 74, 72), (78, 68, 72), (66, 58, 66))):
    d = ImageDraw.Draw(im)
    r = rng(seed)
    x0, y0, x1, y1 = box
    d.rectangle((x0, y0, x1 - 1, y1 - 1), fill=(28, 24, 30))
    bh, bw = P(3), P(6)
    for row, y in enumerate(range(y0, y1, bh)):
        for col, x in enumerate(range(x0 - (bw // 2 if row % 2 else 0), x1, bw)):
            left, right = max(x + 1, x0), min(x + bw - 2, x1 - 1)
            bottom = min(y + bh - 2, y1 - 1)
            if right <= left:
                continue
            base = tones[(row * 3 + col) % len(tones)]
            for yy in range(y + 1, bottom + 1):
                shade = 1 - (yy - y) / bh * .25
                d.line((left, yy, right, yy), fill=tuple(int(c * shade) for c in base))
            d.line((left, y + 1, right, y + 1), fill=tuple(min(255, c + 30) for c in base))
            if r.random() < .3:
                cx = r.randint(left + 4, max(left + 5, right - 4))
                d.line((cx, y + 3, cx + 3, y + 7, cx + 1, y + 11), fill=(36, 30, 36))
            if moss and r.random() < .18:
                for _ in range(10):
                    mx, my = r.randint(left, right), r.randint(y + 1, min(bottom, y + 6))
                    d.point((mx, my), fill=(96, 128, 74) if r.random() < .6 else (130, 160, 92))


def plate(im, box, accent):
    d = ImageDraw.Draw(im)
    x0, y0, x1, y1 = box
    d.rectangle(box, fill=(22, 18, 25))
    d.line((x0, y0, x1, y0), fill=(70, 54, 50))
    d.line((x0, y1, x1, y1), fill=(10, 8, 12))
    d.rectangle((x0, y0, x0 + 3, y1), fill=accent)
    d.line((x0 + 4, y0, x0 + 4, y1), fill=(10, 8, 12))


def dungeon_panel():
    im = Image.new("RGBA", (P(PW), P(PH)))
    bronze_frame(im, (90, 220, 210), 11)
    d = ImageDraw.Draw(im)
    well(im, (P(3), P(3), P(101), P(13.4)), (24, 19, 26, 255), 12)
    d.line((P(3), P(9.2), P(101), P(9.2)), fill=(60, 46, 44))
    x0, y0, x1, y1 = (P(v) for v in MAP_BOX)
    well(im, (x0, y0, x1, y1), (17, 20, 26, 255), 13)
    ox, oy = P(MAP_ORIGIN[0]), P(MAP_ORIGIN[1])
    for i in range(COLUMNS + 1):
        x = ox + P(CELL) * i
        d.line((x, y0 + 4, x, y1 - 4), fill=(24, 30, 38))
    for j in range(ROWS + 1):
        y = oy + P(CELL) * j
        d.line((x0 + 4, y, x1 - 4, y), fill=(24, 30, 38))
    for i in range(COLUMNS):
        for j in range(ROWS):
            d.point((ox + P(CELL) * i + P(CELL) // 2, oy + P(CELL) * j + P(CELL) // 2), fill=(44, 60, 66))
    for cx, cy, sx, sy in ((x0 + 6, y0 + 6, 1, 1), (x1 - 7, y0 + 6, -1, 1), (x0 + 6, y1 - 7, 1, -1), (x1 - 7, y1 - 7, -1, -1)):
        d.line((cx, cy, cx + 22 * sx, cy), fill=(64, 150, 144), width=2)
        d.line((cx, cy, cx, cy + 22 * sy), fill=(64, 150, 144), width=2)
        d.rectangle((cx - 2, cy - 2, cx + 2, cy + 2), fill=(150, 240, 230))
    cx, cy = x1 - 30, y0 + 30
    d.ellipse((cx - 16, cy - 16, cx + 16, cy + 16), outline=(46, 70, 74), width=2)
    d.polygon([(cx, cy - 20), (cx + 5, cy), (cx, cy + 6), (cx - 5, cy)], fill=(113, 225, 218))
    d.polygon([(cx, cy + 20), (cx + 5, cy), (cx, cy - 6), (cx - 5, cy)], fill=(56, 74, 80))
    masonry(im, (P(COL[0]), P(15), P(COL[1]), P(39)), 14)
    for top in (40, 45.5, 51):
        plate(im, (P(COL[0]), P(top), P(COL[1]) - 1, P(top + 4.6)), (140, 100, 74))
    well(im, (P(3), P(58.2), P(101), P(60.6)), (12, 10, 14, 255), 15)
    return im


def boss_panel():
    im = Image.new("RGBA", (P(PW), P(PH)))
    bronze_frame(im, (255, 110, 80), 21)
    d = ImageDraw.Draw(im)
    well(im, (P(3), P(3), P(101), P(15)), (30, 18, 22, 255), 22)
    x0, y0, x1, y1 = (P(v) for v in PORTRAIT)
    well(im, (x0, y0, x1, y1), (38, 18, 20, 255), 23)
    cx, cy = (x0 + x1) // 2, y0 + P(12)
    rays = Image.new("RGBA", im.size)
    rd = ImageDraw.Draw(rays)
    for i in range(24):
        a = math.radians(i * 15)
        rd.polygon([(cx, cy), (cx + math.cos(a - .06) * 220, cy + math.sin(a - .06) * 220),
                    (cx + math.cos(a + .06) * 220, cy + math.sin(a + .06) * 220)],
                   fill=(255, 150, 70, 46 if i % 2 else 24))
    rays = rays.crop((x0 + 3, y0 + 3, x1 - 3, y1 - 3))
    im.alpha_composite(rays, (x0 + 3, y0 + 3))
    d.ellipse((cx - 84, cy - 84, cx + 84, cy + 84), outline=(150, 70, 46), width=3)
    d.ellipse((cx - 92, cy - 92, cx + 92, cy + 92), outline=(90, 40, 34), width=2)
    for i in range(3):
        d.rectangle((x0 + i, y0 + i, x1 - 1 - i, y1 - 1 - i), outline=lerp((255, 196, 120), (90, 40, 30), i / 3))
    plate(im, (x0, P(48.5), x1 - 1, P(55.5)), (200, 90, 60))
    lx0, ly0, lx1, ly1 = (P(v) for v in LORE_BOX)
    well(im, (lx0, ly0, lx1, ly1), (26, 21, 26, 255), 24)
    d.line((lx0 + P(1.5), ly0 + P(5.2), lx1 - P(1.5), ly0 + P(5.2)), fill=(110, 76, 58))
    d.polygon([(lx0 + P(1.5), ly0 + P(5.2) - 4), (lx0 + P(1.5) + 4, ly0 + P(5.2)), (lx0 + P(1.5), ly0 + P(5.2) + 4)],
              fill=(226, 174, 118))
    masonry(im, (P(COL[0]), P(17), P(COL[1]), P(41)), 25, moss=False,
            tones=((92, 58, 56), (104, 66, 60), (96, 62, 60), (84, 54, 54)))
    for top in (42.5, 48, 53.5):
        plate(im, (P(COL[0]), P(top), P(COL[1]) - 1, P(top + 4.4)), (200, 90, 60))
    well(im, (P(3), P(58.2), P(101), P(60.6)), (12, 10, 14, 255), 26)
    return im


def route_tile(mask, lit):
    im = Image.new("RGBA", (P(TILE_W), P(TILE_H)))
    d = ImageDraw.Draw(im)
    cx, cy, half, arm = P(TILE_CX), P(TILE_CY), P(.95), P(CELL / 2) + 1
    rects = [(cx - half, cy - half, cx + half, cy + half)]
    if mask & 1:
        rects.append((cx - half, cy - arm, cx + half, cy))
    if mask & 4:
        rects.append((cx - half, cy, cx + half, cy + arm))
    if mask & 2:
        rects.append((cx, cy - half, cx + arm, cy + half))
    if mask & 8:
        rects.append((cx - arm, cy - half, cx, cy + half))
    if lit:
        glow = Image.new("RGBA", im.size)
        gd = ImageDraw.Draw(glow)
        for r in rects:
            gd.rectangle((r[0] - 4, r[1] - 4, r[2] + 4, r[3] + 4), fill=(113, 225, 218, 120))
        im.alpha_composite(glow.filter(ImageFilter.GaussianBlur(2.5)))
    for r in rects:
        d.rectangle((r[0] - 1, r[1] - 1, r[2] + 1, r[3] + 1), fill=(24, 20, 26))
    stone = (196, 186, 168) if lit else (150, 142, 132)
    for r in rects:
        d.rectangle(r, fill=stone)
    rr = rng(mask * 7 + lit)
    for r in rects:
        for y in range(r[1] + 3, r[3], 5):
            d.line((r[0] + 1, y, r[2] - 1, y), fill=(112, 104, 98) if not lit else (150, 200, 196))
        for x in range(r[0] + 3, r[2], 6):
            if rr.random() < .5:
                d.point((x, r[1] + rr.randint(1, max(1, r[3] - r[1] - 1))), fill=(120, 112, 104))
    d.line((cx - half, cy - half, cx + half, cy - half), fill=(222, 214, 196) if not lit else TEAL_HI)
    return im


def block(top, side, h_u, shape="rect"):
    """床面 5.5 論理px 四方の 2.5D ブロック。"""
    im = Image.new("RGBA", (P(TILE_W), P(TILE_H)))
    d = ImageDraw.Draw(im)
    fw = P(5.5)
    x0 = P(TILE_CX) - fw // 2
    ground = P(TILE_CY) + fw // 2
    hh = P(h_u)
    top_y0 = ground - P(3.4) - hh
    depth = P(3.4)
    if shape == "rect":
        d.rectangle((x0 - 1, top_y0 - 1, x0 + fw, ground + 1), fill=(16, 12, 18))
        d.rectangle((x0, top_y0, x0 + fw - 1, top_y0 + depth), fill=top)
        d.rectangle((x0, top_y0 + depth + 1, x0 + fw - 1, ground), fill=side)
        for y in range(top_y0 + depth + 4, ground, 4):
            d.line((x0 + 1, y, x0 + fw - 2, y), fill=lerp(side, (0, 0, 0), .3))
            off = 0 if (y // 4) % 2 else 5
            for x in range(x0 + off, x0 + fw, 10):
                d.line((x, y - 3, x, y - 1), fill=lerp(side, (0, 0, 0), .3))
        d.line((x0, top_y0, x0 + fw - 1, top_y0), fill=lerp(top, (255, 255, 255), .45))
        d.line((x0, top_y0 + depth, x0 + fw - 1, top_y0 + depth), fill=lerp(top, (0, 0, 0), .25))
        for y in range(top_y0 + 6, top_y0 + depth, 7):
            d.line((x0 + 3, y, x0 + fw - 4, y), fill=lerp(top, (0, 0, 0), .15))
    else:
        d.ellipse((x0 - 1, ground - depth - 1, x0 + fw, ground + 1), fill=(16, 12, 18))
        d.rectangle((x0 - 1, top_y0 + depth // 2, x0 + fw, ground - depth // 2), fill=(16, 12, 18))
        d.rectangle((x0, top_y0 + depth // 2, x0 + fw - 1, ground - depth // 2), fill=side)
        d.ellipse((x0, ground - depth, x0 + fw - 1, ground), fill=side)
        d.ellipse((x0, top_y0, x0 + fw - 1, top_y0 + depth), fill=top)
        d.arc((x0, top_y0, x0 + fw - 1, top_y0 + depth), 180, 360, fill=lerp(top, (255, 255, 255), .45))
        d.ellipse((x0 + 12, top_y0 + 7, x0 + fw - 13, top_y0 + depth - 7), outline=lerp(top, (0, 0, 0), .2))
    return im, (x0, top_y0, fw, depth)


def room_tile(kind):
    if kind == "footing":
        im = Image.new("RGBA", (P(TILE_W), P(TILE_H)))
        d = ImageDraw.Draw(im)
        fw = P(5.5)
        x0, y0 = P(TILE_CX) - fw // 2, P(TILE_CY) - P(1.6)
        for i in range(0, fw, 6):
            d.line((x0 + i, y0, x0 + i + 2, y0), fill=(160, 220, 214))
            d.line((x0 + i, y0 + P(3.4), x0 + i + 2, y0 + P(3.4)), fill=(160, 220, 214))
        for i in range(0, P(3.4), 6):
            d.line((x0, y0 + i, x0, y0 + i + 2), fill=(160, 220, 214))
            d.line((x0 + fw, y0 + i, x0 + fw, y0 + i + 2), fill=(160, 220, 214))
        return im
    rising = kind.endswith("_rising")
    base = kind.replace("_rising", "")
    h_u = .9 if rising else 1.9
    if base == "room":
        im, _ = block((176, 166, 150), (112, 100, 96), h_u, "rect")
    elif base == "round":
        im, _ = block((170, 162, 150), (104, 96, 94), h_u, "round")
    elif base == "entrance":
        im, (x0, ty, fw, dep) = block((122, 170, 160), (66, 98, 96), h_u, "rect")
        d = ImageDraw.Draw(im)
        if not rising:
            gx = x0 + fw // 2
            d.rectangle((gx - 7, ty + dep + 4, gx + 7, ty + dep + 15), fill=(20, 30, 32))
            d.pieslice((gx - 7, ty + dep - 3, gx + 7, ty + dep + 11), 180, 360, fill=(20, 30, 32))
            d.polygon([(gx, ty + 6), (gx + 6, ty + 13), (gx, ty + 20), (gx - 6, ty + 13)], fill=(150, 255, 238),
                      outline=(40, 120, 112))
            d.point((gx - 2, ty + 10), fill=(255, 255, 255))
    else:
        im, (x0, ty, fw, dep) = block((176, 72, 58), (102, 36, 40), h_u, "rect")
        d = ImageDraw.Draw(im)
        if not rising:
            gx, gy = x0 + fw // 2, ty + dep // 2
            crown = [(gx - 12, gy + 6), (gx - 12, gy - 6), (gx - 6, gy), (gx, gy - 9), (gx + 6, gy), (gx + 12, gy - 6), (gx + 12, gy + 6)]
            d.polygon(crown, fill=(255, 206, 110), outline=(90, 40, 20))
            d.line((gx - 11, gy + 3, gx + 11, gy + 3), fill=(200, 120, 60))
            d.point((gx, gy - 4), fill=(255, 255, 230))
            d.rectangle((x0 + 4, ty + dep + 4, x0 + fw - 5, ty + dep + 6), fill=(255, 150, 80))
    if rising:
        im.putalpha(im.getchannel("A").point(lambda v: v * 3 // 4))
    return im


ROOM_TILES = {30: "footing", 31: "entrance_rising", 32: "entrance", 33: "room_rising",
              34: "room", 35: "round", 36: "boss_rising", 37: "boss"}


def tile_image(code):
    """旧版 DungeonGenerationCutin と同じ番号（0..37）。0..29 は通路（+15 で発光）、30.. は部屋。"""
    if code < 30:
        return route_tile((code % 15) + 1, code >= 15)
    return room_tile(ROOM_TILES[code])


def medallion(seconds, boss, font_path):
    n = P(22)
    im = Image.new("RGBA", (n, n))
    d = ImageDraw.Draw(im)
    c = n / 2
    metal = ([(60, 36, 30), (120, 80, 56), (170, 122, 82), (226, 174, 118)] if not boss
             else [(70, 24, 24), (140, 60, 44), (196, 110, 64), (255, 196, 120)])
    for i in range(28):
        a = math.radians(i * 360 / 28)
        x, y = c + math.cos(a) * (c - 5), c + math.sin(a) * (c - 5)
        d.rectangle((x - 4, y - 4, x + 4, y + 4), fill=metal[1])
    for k, col in enumerate(metal):
        r = c - 7 - k * 2
        d.ellipse((c - r, c - r, c + r, c + r), outline=col, width=2)
    d.ellipse((16, 16, n - 16, n - 16), fill=(26, 20, 28))
    late = 0 < seconds <= 3
    lit_col = ((255, 150, 90) if late else (255, 196, 110)) if boss else ((190, 250, 170) if late else TEAL)
    for i in range(10):
        start = -90 + i * 36 + 3
        on = i < seconds
        box = (18, 18, n - 19, n - 19)
        if on:
            glow = Image.new("RGBA", im.size)
            ImageDraw.Draw(glow).arc(box, start, start + 30, fill=lit_col + (170,), width=10)
            im.alpha_composite(glow.filter(ImageFilter.GaussianBlur(3)))
        d.arc(box, start, start + 30, fill=lit_col if on else (58, 48, 54), width=6)
    inner = c - 30
    d.ellipse((c - inner, c - inner, c + inner, c + inner), fill=(18, 14, 20), outline=metal[2], width=2)
    for i in range(60):
        a = math.radians(i * 6)
        r1 = inner - (5 if i % 5 == 0 else 2)
        d.line((c + math.cos(a) * r1, c + math.sin(a) * r1, c + math.cos(a) * (inner - 1), c + math.sin(a) * (inner - 1)),
               fill=(80, 66, 70))
    d.arc((c - inner + 6, c - inner + 6, c + inner - 6, c + inner - 6), 200, 250, fill=(90, 80, 96), width=3)
    if boss:
        for dx in (-14, 0, 14):
            h = 16 if dx == 0 else 11
            d.polygon([(c + dx - 6, 10), (c + dx, 10 - h), (c + dx + 6, 10)], fill=metal[3], outline=metal[0])
    if seconds == 0:
        if boss:
            for sgn in (-1, 1):
                d.line((c - 22 * sgn, c - 22, c + 18 * sgn, c + 18), fill=(230, 230, 240), width=6)
                d.line((c - 22 * sgn, c - 22, c + 18 * sgn, c + 18), fill=(150, 150, 170), width=2)
                d.line((c + 10 * sgn, c + 18, c + 22 * sgn, c + 6), fill=metal[3], width=5)
        else:
            d.line((c - 20, c + 1, c - 6, c + 15, c + 22, c - 16), fill=(150, 240, 200), width=8)
        return im
    f = ImageFont.truetype(str(font_path), 66 if seconds < 10 else 52)
    f.set_variation_by_axes([900])
    front = ((255, 214, 150) if late else (255, 236, 200)) if boss else ((214, 252, 200) if late else (255, 244, 222))
    d.text((c + 3, c + 4), str(seconds), font=f, fill=(0, 0, 0, 200), anchor="mm")
    d.text((c, c), str(seconds), font=f, fill=front, anchor="mm", stroke_width=3, stroke_fill=(40, 26, 26))
    return im


def segment(color_top, color_bottom):
    im = Image.new("RGBA", (P(9.4), P(1.4)))
    d = ImageDraw.Draw(im)
    for y in range(im.height):
        d.line((1, y, im.width - 2, y), fill=lerp(color_top, color_bottom, y / max(1, im.height - 1)))
    d.point((0, 1), fill=color_bottom)
    return im


def sweep(height_u):
    im = Image.new("RGBA", (P(2.5), P(height_u)))
    for y in range(im.height):
        fade = min(1, y / 40, (im.height - 1 - y) / 40)
        for x in range(im.width):
            a = max(0, 1 - abs(x - im.width / 2) / (im.width / 2)) ** 2
            im.putpixel((x, y), TEAL_HI + (int(230 * a * fade),))
    return im


def glow(size_u, color, strength):
    n = P(size_u)
    im = Image.new("RGBA", (n, n))
    c = n / 2
    for y in range(n):
        for x in range(n):
            r = math.hypot(x + .5 - c, y + .5 - c) / c
            if r < 1:
                im.putpixel((x, y), color + (int(strength * (1 - r) ** 1.6),))
    return im


def banner(w_u, h_u, boss):
    im = Image.new("RGBA", (P(w_u), P(h_u)))
    d = ImageDraw.Draw(im)
    w, h = im.size
    shape = [(P(4), 0), (w - 1 - P(4), 0), (w - 1, h // 2), (w - 1 - P(4), h - 1), (P(4), h - 1), (0, h // 2)]
    d.polygon(shape, fill=(28, 20, 26, 240))
    edge = (255, 196, 120) if boss else (226, 174, 118)
    for i in range(3):
        poly = [(x + (i if x < w / 2 else -i), y + (i if y < h / 2 else -i if y > h / 2 else 0)) for x, y in shape]
        d.line(poly + [poly[0]], fill=lerp(edge, (60, 40, 32), i / 3))
    d.line((P(6), P(1.6), w - P(6), P(1.6)), fill=(90, 64, 50))
    d.line((P(6), h - P(1.6), w - P(6), h - P(1.6)), fill=(90, 64, 50))
    for x in (P(2.4), w - P(2.4)):
        d.polygon([(x, h // 2 - 9), (x + 9, h // 2), (x, h // 2 + 9), (x - 9, h // 2)], fill=edge, outline=(60, 40, 32))
    return im


def ornament(left, color):
    im = Image.new("RGBA", (P(8), P(2)))
    d = ImageDraw.Draw(im)
    y = im.height // 2
    if left:
        d.line((0, y, P(6), y), fill=(140, 100, 74), width=2)
        d.polygon([(P(7), y - 7), (P(8) - 1, y), (P(7), y + 7), (P(6), y)], fill=color)
    else:
        d.line((P(2), y, P(8), y), fill=(140, 100, 74), width=2)
        d.polygon([(P(1), y - 7), (P(2), y), (P(1), y + 7), (0, y)], fill=color)
    return im


def chip_pieces():
    """タグ札：左端・中央（1 論理px を繰り返す）・右端。高さ 3.4 論理px。"""
    h = P(3.4)
    full = Image.new("RGBA", (P(3), h))
    ImageDraw.Draw(full).rounded_rectangle((0, 0, full.width - 1, h - 1), radius=6, fill=(70, 30, 30),
                                           outline=(220, 130, 90), width=2)
    left = full.crop((0, 0, P(1), h))
    middle = full.crop((P(1), 0, P(2), h))
    right = full.crop((P(2), 0, P(3), h))
    return left, middle, right


# ------------------------------------------------------------------ 字形の登録
def ink_width(cell):
    alpha = cell.getchannel("A")
    for x in range(cell.width - 1, -1, -1):
        if alpha.crop((x, 0, x + 1, cell.height)).getbbox():
            return x + 1
    return 0


def java_advance(width_px, height_u, cell_px):
    """Minecraft の bitmap 定義と同じ字送り：(int)(0.5 + 幅 × (height / 画素高)) + 1（float で計算）。"""
    import struct

    def f32(v):
        return struct.unpack("f", struct.pack("f", v))[0]

    scale = f32(f32(float(height_u)) / f32(float(cell_px)))
    return int(0.5 + f32(f32(float(width_px)) * scale)) + 1


class Registry:
    def __init__(self):
        self.next = ART_BASE
        self.providers = []
        self.glyphs = {}
        self.textures = {}

    def _alloc(self):
        cp = self.next
        self.next += 1
        return cp

    def _cell(self, img, y_u):
        top = math.floor(y_u + 1e-9)
        off = int(round((y_u - top) * S))
        height = math.ceil((off + img.height) / S)
        ascent = BASELINE - top
        height = max(height, ascent)
        cell = Image.new("RGBA", (img.width, height * S))
        cell.alpha_composite(img, (0, off))
        if cell.width > MAX_GLYPH or cell.height > MAX_GLYPH:
            raise ValueError(f"glyph cell too large: {cell.size} at y={y_u}")
        return cell, height, ascent

    def grid(self, texture, entries, y_u):
        """同じ大きさ・同じ縦位置の字形を 1 枚の画像に横並びで登録する。entries は (名前, 画像)。"""
        cells = []
        for name, img in entries:
            cell, height, ascent = self._cell(img, y_u)
            cells.append((name, cell))
        w, h = cells[0][1].size
        sheet = Image.new("RGBA", (w * len(cells), h))
        chars = ""
        for i, (name, cell) in enumerate(cells):
            if cell.size != (w, h):
                raise ValueError(f"{texture}: mixed cell sizes")
            sheet.alpha_composite(cell, (i * w, 0))
            cp = self._alloc()
            chars += chr(cp)
            self.glyphs[name] = {"char": cp, "advance": java_advance(ink_width(cell), height, h)}
        self.textures[texture] = sheet
        self.providers.append({"type": "bitmap", "file": f"{NAMESPACE}:font/challenge_panel/{texture}.png",
                               "height": height, "ascent": ascent, "chars": [chars]})

    def single(self, name, img, y_u):
        self.grid(name.replace(".", "_"), [(name, img)], y_u)

    def external(self, name, file, img, height, y_u):
        """パック内の既存画像をそのまま参照する字形（ボスの頭アイコン）。"""
        top = math.floor(y_u)
        if top != y_u:
            raise ValueError("external glyphs need an integer top")
        ascent = BASELINE - top
        if ascent > height:
            raise ValueError(f"{name}: ascent {ascent} exceeds height {height}")
        cp = self._alloc()
        self.glyphs[name] = {"char": cp, "advance": java_advance(ink_width(img), height, img.height)}
        self.providers.append({"type": "bitmap", "file": file, "height": height, "ascent": ascent, "chars": [chr(cp)]})


def build_art(font_path):
    reg = Registry()
    # パネル本体：26×31 論理px の 8 片（上段は基準線の上、下段は下）。
    for kind, panel in (("dungeon", dungeon_panel()), ("boss", boss_panel())):
        for row in range(2):
            pieces = [(f"panel.{kind}.{row * 4 + col}", panel.crop((P(col * 26), P(row * 31), P(col * 26 + 26), P(row * 31 + 31))))
                      for col in range(4)]
            reg.grid(f"panel_{kind}_{row}", pieces, row * 31)
    # 残り秒のメダリオン。
    reg.grid("medal_dungeon", [(f"medal.dungeon.{s}", medallion(s, False, font_path)) for s in range(11)], 16)
    reg.grid("medal_boss", [(f"medal.boss.{s}", medallion(s, True, font_path)) for s in range(11)], 18)
    # 生成図のタイル：行ごとに縦位置が違うので行ごとに 38 種。
    tiles = [tile_image(code) for code in range(38)]
    for z in range(ROWS):
        y = MAP_ORIGIN[1] + z * CELL + CELL / 2 - TILE_CY
        reg.grid(f"tiles_{z}", [(f"tile.{z}.{code}", tiles[code]) for code in range(38)], y)
    # ボス部屋の下に置く光（行ごと・強弱）。
    strong, soft = glow(11, EMBER, 210), glow(11, EMBER, 110)
    for z in range(ROWS):
        y = MAP_ORIGIN[1] + z * CELL + CELL / 2 - 6.5
        reg.grid(f"boss_glow_{z}", [(f"bossglow.{z}.strong", strong), (f"bossglow.{z}.soft", soft)], y)
    # 走査線（41 論理px を上下 2 片に分ける）。
    line = sweep(41)
    half = P(20.5)
    reg.single("sweep.top", line.crop((0, 0, line.width, half)), MAP_BOX[1] + .5)
    reg.single("sweep.bottom", line.crop((0, half, line.width, line.height)), MAP_BOX[1] + .5 + 20.5)
    # 進捗の帯。
    reg.grid("segments", [
        ("seg.built", segment((150, 240, 232), (60, 160, 154))),
        ("seg.now", segment((255, 255, 255), (180, 240, 236))),
        ("seg.done", segment((255, 226, 150), (200, 150, 70))),
        ("seg.go", segment((190, 255, 220), (90, 190, 140))),
        ("seg.live", segment((255, 210, 140), (200, 120, 60))),
        ("seg.late", segment((255, 150, 110), (190, 60, 40))),
        ("seg.bossgo", segment((255, 236, 190), (230, 170, 90))),
    ], SEGMENT_Y)
    # 開始の帯（256 画素を超えないよう左右 2 片）。
    for kind, (w, h, y) in (("dungeon", (56, 12, 30)), ("boss", (64, 13, 24))):
        img = banner(w, h, kind == "boss")
        mid = img.width // 2
        reg.grid(f"banner_{kind}", [(f"banner.{kind}.0", img.crop((0, 0, mid, img.height))),
                                    (f"banner.{kind}.1", img.crop((mid, 0, img.width, img.height)))], y)
    # 名前の両脇の飾り。
    reg.grid("ornament_dungeon", [("orn.dungeon.l", ornament(True, (226, 174, 118))),
                                  ("orn.dungeon.r", ornament(False, (226, 174, 118)))], 4.6)
    reg.grid("ornament_boss", [("orn.boss.l", ornament(True, (255, 196, 120))),
                               ("orn.boss.r", ornament(False, (255, 196, 120)))], 5.0)
    # 肖像の光とタグ札。
    reg.grid("portrait_glow", [("portraitglow.strong", glow(30, (255, 140, 70), 150)),
                               ("portraitglow.soft", glow(30, (255, 140, 70), 70))], PORTRAIT[1] - 3)
    left, middle, right = chip_pieces()
    reg.grid("chip", [("chip.l", left), ("chip.m", middle), ("chip.r", right)], CHIP_Y)
    # ボスの頭アイコン：配布中のアイテム用画像を 20 論理px で参照する。
    heads = {}
    for path in sorted(HEAD_DIR.glob("gui_mob_head_*.png")):
        role = path.stem.removeprefix("gui_mob_head_")
        img = Image.open(path).convert("RGBA")
        reg.external(f"head.{role}", f"{NAMESPACE}:item/gui/{path.name}", img, 20, PORTRAIT[1] + 2)
        heads[role] = f"head.{role}"
    # 小数の字送り（space 定義）。
    spaces = {}
    space_chars = {}
    for i, step in enumerate(SPACE_STEPS):
        spaces[chr(SPACE_BASE + i)] = step
        spaces[chr(SPACE_BASE + 0x10 + i)] = -step
        space_chars[str(step)] = [SPACE_BASE + i, SPACE_BASE + 0x10 + i]
    reg.providers.append({"type": "space", "advances": spaces})
    return reg, heads


# ------------------------------------------------------------------ 文字フォント
def charset():
    chars = set(range(0x20, 0x7F))
    for hi in range(0xA1, 0xFF):
        for lo in range(0xA1, 0xFF):
            try:
                ch = bytes((hi, lo)).decode("euc_jp")
            except UnicodeDecodeError:
                continue
            chars.add(ord(ch))
    chars.update(map(ord, "～―‐…‥・％＋－×÷　〜"))
    return sorted(chars)


def build_fonts(font_path):
    from fontTools import subset
    from fontTools.ttLib import TTFont
    from fontTools.varLib import instancer

    wanted = charset()
    TTF_DIR.mkdir(parents=True, exist_ok=True)
    advances = {}
    files = {}
    for weight in WEIGHTS:
        font = TTFont(str(font_path))
        static = instancer.instantiateVariableFont(font, {"wght": weight})
        options = subset.Options()
        options.layout_features = []
        options.hinting = False
        options.name_IDs = ["*"]
        options.name_languages = ["*"]
        options.notdef_outline = True
        options.glyph_names = False
        subsetter = subset.Subsetter(options)
        subsetter.populate(unicodes=wanted)
        subsetter.subset(static)
        out = TTF_DIR / f"noto_sans_jp_{weight}.ttf"
        static.save(str(out))
        upem = static["head"].unitsPerEm
        if upem != 1000:
            raise ValueError(f"unexpected unitsPerEm {upem}")
        cmap = static.getBestCmap()
        hmtx = static["hmtx"].metrics
        for cp in wanted:
            if cp in cmap:
                advances.setdefault(cp, {})[weight] = hmtx[cmap[cp]][0]
        files[weight] = out
    covered = sorted(cp for cp, row in advances.items() if len(row) == len(WEIGHTS))
    return files, {cp: advances[cp] for cp in covered}


def server_advance(units, size):
    ppem = round(size * OVERSAMPLE)
    return round(units * ppem / 1000)


def hinted_overrides(files, advances):
    """FreeType（Pillow）の自動ヒンティング後の字送りが式と違う文字だけを、行ごとに画素で記録する。"""
    overrides = {}
    for name, (size, weight, _) in TEXT_STYLES.items():
        font = ImageFont.truetype(str(files[weight]), round(size * OVERSAMPLE), layout_engine=ImageFont.Layout.BASIC)
        rows = {}
        for cp, row in advances.items():
            actual = font.getlength(chr(cp))
            if actual != int(actual):
                raise ValueError(f"fractional hinted advance {name} {cp:x} {actual}")
            if int(actual) != server_advance(row[weight], size):
                rows[f"{cp:x}"] = int(actual)
        overrides[name] = rows
    return overrides


def text_font(style):
    size, weight, y = TEXT_STYLES[style]
    shift = round(y + ASCENT_EM * size - BASELINE, 3)
    return {"providers": [{"type": "ttf", "file": f"{NAMESPACE}:challenge_panel/noto_sans_jp_{weight}.ttf",
                           "size": size, "oversample": OVERSAMPLE, "shift": [0, shift], "skip": ""}]}


# ------------------------------------------------------------------ 書き出しと照合
def dump(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=True, indent=2) + "\n", encoding="utf-8", newline="\n")


def metadata(reg, heads, overrides):
    return {
        "version": 1,
        "panel": {"width": PW, "height": PH},
        "artFont": f"{NAMESPACE}:{ART_FONT}",
        "spaces": [{"step": step, "positive": SPACE_BASE + i, "negative": SPACE_BASE + 0x10 + i}
                   for i, step in enumerate(SPACE_STEPS)],
        "glyphs": reg.glyphs,
        "heads": heads,
        "oversample": OVERSAMPLE,
        "styles": {name: {"font": f"{NAMESPACE}:{TEXT_FONT_PREFIX}{name}", "size": size, "weight": weight,
                          "advanceOverrides": overrides[name]}
                   for name, (size, weight, _) in TEXT_STYLES.items()},
    }


def generate(font_path):
    digest = sha256(font_path.read_bytes()).hexdigest()
    if digest != FONT_SHA256:
        raise ValueError(f"Expected pinned Noto Sans JP from {FONT_SOURCE}")
    reg, heads = build_art(font_path)
    TEXTURE_DIR.mkdir(parents=True, exist_ok=True)
    for old in TEXTURE_DIR.glob("*.png"):
        old.unlink()
    for name, img in reg.textures.items():
        img.save(TEXTURE_DIR / f"{name}.png", optimize=True)
    dump(FONT_DIR / f"{ART_FONT}.json", {"providers": reg.providers})
    for style in TEXT_STYLES:
        dump(FONT_DIR / f"{TEXT_FONT_PREFIX}{style}.json", text_font(style))
    files, advances = build_fonts(font_path)
    overrides = hinted_overrides(files, advances)
    ADVANCES.write_text("".join(f"{cp:x} {' '.join(str(row[w]) for w in WEIGHTS)}\n" for cp, row in advances.items()),
                        encoding="ascii", newline="\n")
    dump(METADATA, metadata(reg, heads, overrides))
    VERSION.write_text("1", encoding="utf-8")
    print(f"glyphs={len(reg.glyphs)} textures={len(reg.textures)} chars={len(advances)} overrides={sum(map(len, overrides.values()))}")


def check():
    """配布物の形だけを照合する（フォント不要）。"""
    meta = json.loads(METADATA.read_text(encoding="utf-8"))
    art = json.loads((FONT_DIR / f"{ART_FONT}.json").read_text(encoding="utf-8"))
    seen = set()
    for provider in art["providers"]:
        if provider["type"] != "bitmap":
            continue
        if provider["ascent"] > provider["height"]:
            raise SystemExit(f"ascent > height: {provider['file']}")
        ns, rel = provider["file"].split(":", 1)
        image = Image.open(PACK / "assets" / ns / "textures" / rel)
        cell_w = image.width // len(provider["chars"][0])
        if cell_w > MAX_GLYPH or image.height > MAX_GLYPH:
            raise SystemExit(f"glyph too large: {provider['file']}")
        for ch in provider["chars"][0]:
            if ord(ch) in seen:
                raise SystemExit(f"duplicate glyph {ord(ch):x}")
            seen.add(ord(ch))
    if {g["char"] for g in meta["glyphs"].values()} != seen:
        raise SystemExit("metadata glyphs do not match the art font")
    for style in meta["styles"].values():
        ns, rel = style["font"].split(":", 1)
        font = json.loads((PACK / "assets" / ns / "font" / f"{rel}.json").read_text(encoding="utf-8"))
        ttf = font["providers"][0]["file"].split(":", 1)[1]
        if not (FONT_DIR / ttf).is_file():
            raise SystemExit(f"missing {ttf}")
    rows = ADVANCES.read_text(encoding="ascii").splitlines()
    if len(rows) < 6000:
        raise SystemExit("advance table is incomplete")
    if VERSION.read_text(encoding="utf-8") != "1":
        raise SystemExit("challenge-panel-version.txt must be 1")
    print(f"ok glyphs={len(seen)} styles={len(meta['styles'])} chars={len(rows)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("font", type=Path, nargs="?", help="pinned local Noto Sans JP variable TTF")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check:
        check()
    elif args.font:
        generate(args.font)
    else:
        parser.error("font path or --check is required")


if __name__ == "__main__":
    main()
