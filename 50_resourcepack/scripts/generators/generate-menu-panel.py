#!/usr/bin/env python3
"""Java版のキー操作メニュー（メインメニュー・プレイヤー設定）の字形・文字フォント・サーバー用の配置情報を生成します。

パネルは挑戦開始パネルと同じ 104×62 論理px（タイトル倍率4で 1 論理px = GUI 4px）。絵柄は GUI 1px 単位の
ドット絵（416×248）で描き、1 論理px = 8 画素のビットマップ字形に 2 倍で拡大して登録します。アイコンは配布中の
GUI アイコン（32×32）をそのまま使います。文字は挑戦開始パネルが配布している Noto Sans JP の部分フォントを
そのまま参照し、行ごとの縦位置を shift で決めます。横位置はサーバーが小数の字送り（space 定義）で合わせます。

再生成（配布中の部分フォントを使うため、元のフォントは不要）:
    uv run --no-project --with pillow==13.0.0 python 50_resourcepack/scripts/generate-menu-panel.py
配布物の整合確認だけ:
    uv run --no-project --with pillow==13.0.0 python 50_resourcepack/scripts/generate-menu-panel.py --check
"""

import argparse
from io import BytesIO
import json
import math
from pathlib import Path
import random
import struct

from PIL import Image, ImageDraw, ImageFont

PACK = Path(__file__).resolve().parents[2]
NAMESPACE = "astralrecord"
FONT_DIR = PACK / "assets/astralrecord/font"
TEXTURE_DIR = PACK / "assets/astralrecord/textures/font/menu_panel"
TTF_DIR = FONT_DIR / "challenge_panel"
ICON_DIR = PACK / "assets/astralrecord/textures/item/gui"
ADVANCES = PACK / "hud-metadata/challenge-panel-advances.txt"
METADATA = PACK / "hud-metadata/menu-panel.json"
VERSION = PACK / "versions/menu-panel-version.txt"
ART_FONT = "menu_panel"
TEXT_FONT_PREFIX = "menu_panel_"

PW, PH = 104, 62            # 論理px
VW, VH = PW * 4, PH * 4     # GUI px（絵柄を描く単位）
K = 2                       # GUI 1px = 2 画素
S = 8                       # 1 論理px = 8 画素
BASELINE = 28               # タイトルの基準線をパネル上端から測った位置（挑戦開始パネルと同じ）
MAX_GLYPH = 256
OVERSAMPLE = 16
WEIGHTS = (500, 700, 800)
ART_BASE = 0xE000
SPACE_BASE = 0xF000
SPACE_STEPS = (0.125, 0.25, 0.5, 1, 2, 4, 8, 16, 32, 64, 128)

# ------------------------------------------------------------------ 配置（GUI px）
FRAME = 9                   # 木枠の太さ
STRIP = (14, 26, 401, 41)   # 状態欄・タブ欄
ROW_TOP, ROW_PITCH, ROW_H = 46, 21, 20
ROWS = 8
COL0, COL1, BTN_W = 26, 152, 112
LIST_X, LIST_W = 26, 238
SWORD_W = 14
TRACK_X = 265
DETAIL = (270, 46, 402, 213)
DETAIL_CX = (DETAIL[0] + DETAIL[2] + 1) // 2
ICON_FRAME = (DETAIL_CX - 20, 50)
DIVIDER_Y = 110
KEYS = (14, 217, 401, 234)
KEY_Y, ACT_Y = 219, 194
KEY_SMALL, KEY_WIDE, KEY_H = 14, 30, 13
TAB_W, TAB_GAP = 90, 6
TAB_X = ((STRIP[0] + STRIP[2] + 1) - (2 * TAB_W + TAB_GAP)) // 2
BANNER_W = 176

# メインメニューの並び（2 列 × 7 行、最後の行は閉じる）。名前は InventoryMenusLayout.MAIN の役割。
MENU = ("status", "equipment", "skill", "currency", "quest", "guide", "adventure", "party",
        "players", "mail", "warp", "item_protection", "settings", "trash")
# 役割 → GUI アイコン（textures/item/gui/gui_<名前>.png）。
MENU_ICONS = {"status": "profile", "close": "close"}
SETTING_ICONS = ("setting_damage_log", "setting_damage_size", "setting_damage_message", "setting_particles",
                 "setting_buff_sidebar", "equipment", "setting_night_vision", "setting_skill_tree",
                 "setting_status_range", "setting_action_ring", "setting_drop_log", "setting_auto_save", "guide",
                 "quest", "setting_action_ring_cooldown", "setting_equipped_skill_cooldown", "setting_dps",
                 "setting_world_name", "setting_area_name", "setting_dodge_charge", "setting_performance",
                 "setting_ping", "setting_screen_hud", "settings", "menu", "setting_save_guide")


def lv(v):
    """GUI px → 論理px。"""
    return v / 4


def row_y(row):
    return ROW_TOP + ROW_PITCH * row


def center_top(center, size):
    """文字の大きさ size（論理px）を中心 center（GUI px）に置くときの上端（論理px）。"""
    return round(lv(center) - size / 2, 3)


# 文字の行: (大きさ, 太さ, 文字の上端の y)。ttf の shift は基準線からのずれ。
TEXT_STYLES = {
    "title": (3.0, 800, center_top(10.5, 3.0)),
    "strip": (2.2, 700, center_top((STRIP[1] + STRIP[3] + 1) / 2, 2.2)),
    **{f"row{i}": (2.2, 700, center_top(row_y(i) + ROW_H / 2, 2.2)) for i in range(ROWS)},
    "d_name": (2.6, 800, center_top(99.5, 2.6)),
    **{f"d_line{i}": (2.0, 500, center_top(121 + 13 * i, 2.0)) for i in range(5)},
    "d_action": (2.1, 700, center_top(ACT_Y + KEY_H / 2, 2.1)),
    "keys": (2.0, 700, center_top(KEY_Y + KEY_H / 2, 2.0)),
}
ASCENT_EM = 0.86


def layout():
    """サーバーが文字や字形を置く位置（論理px）。"""
    return {
        "menuColumns": [lv(COL0), lv(COL1)],
        "buttonWidth": lv(BTN_W),
        "listX": lv(LIST_X),
        "listWidth": lv(LIST_W),
        "sword": lv(SWORD_W),
        "rows": ROWS,
        "iconInset": lv(22),
        "labelInset": lv(6),
        "trackX": lv(TRACK_X),
        "stripLeft": lv(STRIP[0] + 6),
        "stripRight": lv(STRIP[2] - 5),
        "tabs": [lv(TAB_X), lv(TAB_X + TAB_W + TAB_GAP)],
        "tabWidth": lv(TAB_W),
        "detailCenter": lv(DETAIL_CX),
        "detailWidth": lv(DETAIL[2] - DETAIL[0] - 14),
        "detailIcon": lv(DETAIL_CX - 16),
        "keysLeft": lv(KEYS[0] + 8),
        "keysRight": lv(KEYS[2] - 8),
        "keySmall": lv(KEY_SMALL),
        "keyWide": lv(KEY_WIDE),
        "menu": list(MENU),
    }


# ------------------------------------------------------------------ 色と部品（GUI px で描く）
def rgb(value):
    value = value.lstrip("#")
    return tuple(int(value[i:i + 2], 16) for i in (0, 2, 4)) + (255,)


BLACK = rgb("#0d0804")
WOOD = tuple(map(rgb, ("#3a2415", "#2d1b0f", "#482e1b")))
WOOD_LINE, WOOD_LIGHT, WOOD_DARK = rgb("#22140a"), rgb("#5b3c24"), rgb("#1b1008")
PANEL, PANEL_LIGHT, PANEL_DARK = rgb("#7e7871"), rgb("#9c958c"), rgb("#3e3a36")
PANEL_TONES = tuple(map(rgb, ("#7e7871", "#77716a", "#857f78")))
STONE = tuple(map(rgb, ("#46423e", "#3e3a37", "#504b47")))
STONE_ON = tuple(map(rgb, ("#5a4c42", "#50433a", "#65554a")))
STONE_OFF = tuple(map(rgb, ("#2b2826", "#252220", "#322e2b")))
GOLD, GOLD_LIGHT, GOLD_DARK = rgb("#c99a36"), rgb("#f2d68a"), rgb("#78531a")
GEM, GEM_LIGHT, GEM_GLINT = rgb("#1a6a78"), rgb("#2899a8"), rgb("#74dce6")
OUTLINE = rgb("#0d0804")
PARCH = tuple(map(rgb, ("#d7c496", "#cbb684", "#e2d2a8")))
PARCH_EDGE = rgb("#a68c58")
INSET_FILL = rgb("#241810")


def rng(seed):
    return random.Random(seed)


def rect(im, box, color):
    x0, y0, x1, y1 = box
    if x1 < x0 or y1 < y0:
        return
    ImageDraw.Draw(im).rectangle((x0, y0, x1, y1), fill=color)


def noise(im, box, palette, seed, low=.16, high=.86):
    r = rng(seed)
    px = im.load()
    x0, y0, x1, y1 = box
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            v = r.random()
            px[x, y] = palette[1] if v < low else palette[2] if v > high else palette[0]


def wood(im, box, seed):
    x0, y0, x1, y1 = box
    noise(im, box, WOOD, seed, .2, .9)
    r = rng(seed * 7 + 3)
    for y in range(y0 + 3, y1 + 1, 4):
        rect(im, (x0, y, x1, y), WOOD_LINE)
    for y in range(y0, y1 + 1, 4):
        for _ in range(2):
            x = r.randint(x0, x1)
            rect(im, (x, y, x, min(y1, y + 2)), WOOD_LINE)


def wood_frame(im, box, thick, seed):
    """黒い外線・木目の帯・上左の明るい縁と下右の影・内側の黒線。"""
    x0, y0, x1, y1 = box
    rect(im, box, BLACK)
    wood(im, (x0 + 1, y0 + 1, x1 - 1, y1 - 1), seed)
    rect(im, (x0 + 1, y0 + 1, x1 - 1, y0 + 2), WOOD_LIGHT)
    rect(im, (x0 + 1, y0 + 1, x0 + 2, y1 - 1), WOOD_LIGHT)
    rect(im, (x0 + 1, y1 - 2, x1 - 1, y1 - 1), WOOD_DARK)
    rect(im, (x1 - 2, y0 + 1, x1 - 1, y1 - 1), WOOD_DARK)
    rect(im, (x0 + thick, y0 + thick, x1 - thick, y1 - thick), BLACK)


def vanilla_panel(im, box, seed=91):
    x0, y0, x1, y1 = box
    noise(im, box, PANEL_TONES, seed, .18, .86)
    rect(im, (x0, y0, x1 - 2, y0 + 1), PANEL_LIGHT)
    rect(im, (x0, y0, x0 + 1, y1 - 2), PANEL_LIGHT)
    rect(im, (x0 + 2, y1 - 1, x1, y1), PANEL_DARK)
    rect(im, (x1 - 1, y0 + 2, x1, y1), PANEL_DARK)


def inset(im, box, fill):
    """ダークファンタジー盤面の凹み（上左が暗く、下右が淡い石縁）。"""
    x0, y0, x1, y1 = box
    rect(im, box, fill)
    rect(im, (x0, y0, x1 - 1, y0), rgb("#221e1b"))
    rect(im, (x0, y0, x0, y1 - 1), rgb("#221e1b"))
    rect(im, (x0 + 1, y1, x1, y1), PANEL_LIGHT)
    rect(im, (x1, y0 + 1, x1, y1), PANEL_LIGHT)


def stone(im, box, palette, seed):
    """暗色石ボタン：石目・上左の控えめな光・下右の影・暗線。"""
    x0, y0, x1, y1 = box
    noise(im, box, palette, seed)
    light = rgb("#706961") if palette is not STONE_OFF else rgb("#3e3a36")
    dark = rgb("#26221f") if palette is not STONE_OFF else rgb("#1a1715")
    rect(im, (x0 + 1, y0 + 1, x1 - 1, y0 + 1), light)
    rect(im, (x0 + 1, y0 + 1, x0 + 1, y1 - 2), light)
    rect(im, (x0 + 1, y1 - 2, x1 - 1, y1 - 1), dark)
    rect(im, (x1 - 1, y0 + 1, x1 - 1, y1 - 2), dark)
    ImageDraw.Draw(im).rectangle(box, outline=BLACK)


def parchment(im, box, seed):
    x0, y0, x1, y1 = box
    noise(im, box, PARCH, seed, .15, .88)
    ImageDraw.Draw(im).rectangle(box, outline=PARCH_EDGE)


def corner_sprite():
    """四隅の金具と宝石（14×14）。左上の向きで描き、反転して使う。"""
    im = Image.new("RGBA", (14, 14))
    rect(im, (0, 0, 13, 4), OUTLINE)
    rect(im, (0, 0, 4, 13), OUTLINE)
    rect(im, (1, 1, 12, 3), GOLD)
    rect(im, (1, 1, 3, 12), GOLD)
    rect(im, (1, 1, 12, 1), GOLD_LIGHT)
    rect(im, (1, 1, 1, 12), GOLD_LIGHT)
    rect(im, (1, 3, 12, 3), GOLD_DARK)
    rect(im, (3, 4, 3, 12), GOLD_DARK)
    rect(im, (0, 0, 6, 6), OUTLINE)
    rect(im, (1, 1, 5, 5), GEM)
    rect(im, (1, 1, 4, 4), GEM_LIGHT)
    rect(im, (2, 2, 3, 3), GEM_GLINT)
    rect(im, (2, 2, 2, 2), rgb("#e8fdff"))
    return im


def corners(im, box):
    x0, y0, x1, y1 = box
    sprite = corner_sprite()
    for flip_x in (False, True):
        for flip_y in (False, True):
            piece = sprite
            if flip_x:
                piece = piece.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
            if flip_y:
                piece = piece.transpose(Image.Transpose.FLIP_TOP_BOTTOM)
            im.alpha_composite(piece, (x1 - 13 if flip_x else x0, y1 - 13 if flip_y else y0))


def banner(im, cx, y, width, height):
    """題名の暗いワインレッドの帯（両端の燕尾・折り返し・アンティーク金の縫い目）。"""
    tail, drop = 14, 4
    left = cx - width // 2
    parts = []
    for k in range(height):
        d = round((1 - abs(k + .5 - height / 2) / (height / 2)) * 6)
        color = rgb("#460f16") if k % 3 else rgb("#3b0b12")
        parts.append((left - (tail - 3) + d, y + drop + k, tail - d, 1, color))
        parts.append((left + width - 3, y + drop + k, tail - d, 1, color))
    for j in range(drop):
        q = 3 - (j * 3) // drop
        parts.append((left, y + height + j, q, 1, rgb("#26060b")))
        parts.append((left + width - q, y + height + j, q, 1, rgb("#26060b")))
    parts.append((left, y, width, height, rgb("#58141c")))
    for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        for x, py, w, h, _ in parts:
            rect(im, (x + dx, py + dy, x + dx + w - 1, py + dy + h - 1), BLACK)
    for x, py, w, h, color in parts:
        rect(im, (x, py, x + w - 1, py + h - 1), color)
    rect(im, (left, y, left + width - 1, y), rgb("#78222d"))
    rect(im, (left, y + height - 1, left + width - 1, y + height - 1), rgb("#360a10"))
    for x in range(left + 2, left + width - 3, 4):
        rect(im, (x, y + 2, x + 1, y + 2), rgb("#c99b44"))
        rect(im, (x, y + height - 3, x + 1, y + height - 3), rgb("#c99b44"))


SWORD = ("...G.........", "...GG........", "PbbGGsssssss.", "PbbGGSSSSSSSs", "PbbGGsssssss.",
         "...GG........", "...G.........")
SWORD_COLORS = {"P": "#f0cf6a", "b": "#6b4a2b", "G": "#e3b955", "s": "#eef3f8", "S": "#9fb0c0"}


def sword():
    im = Image.new("RGBA", (15, 9))
    px = im.load()
    for dx, dy in ((0, 1), (2, 1), (1, 0), (1, 2)):
        for y, row in enumerate(SWORD):
            for x, key in enumerate(row):
                if key != ".":
                    px[x + dx, y + dy] = rgb("#120a04")
    for y, row in enumerate(SWORD):
        for x, key in enumerate(row):
            if key != ".":
                px[x + 1, y + 1] = rgb(SWORD_COLORS[key])
    return im


def divider(im, cx, y, width):
    a = cx - width // 2
    rect(im, (a, y, a + width - 1, y), GOLD_DARK)
    rect(im, (a, y - 1, a + width - 1, y - 1), GOLD)
    rect(im, (a - 2, y - 1, a - 1, y), GOLD)
    rect(im, (a + width, y - 1, a + width + 1, y), GOLD)
    rect(im, (cx - 4, y - 2, cx + 3, y + 1), GOLD)
    rect(im, (cx - 2, y - 4, cx + 1, y + 3), GOLD)
    rect(im, (cx - 2, y - 2, cx + 1, y + 1), GEM_LIGHT)
    rect(im, (cx - 2, y - 2, cx - 2, y - 2), rgb("#e8fdff"))


def icon_frame(im, x, y, size):
    rect(im, (x + 2, y - 1, x + size - 3, y + size), OUTLINE)
    rect(im, (x - 1, y + 2, x + size, y + size - 3), OUTLINE)
    rect(im, (x + 3, y, x + size - 4, y + size - 1), GOLD)
    rect(im, (x, y + 3, x + size - 1, y + size - 4), GOLD)
    rect(im, (x + 3, y, x + size - 4, y), GOLD_LIGHT)
    rect(im, (x, y + 3, x, y + size - 4), GOLD_LIGHT)
    rect(im, (x + 3, y + size - 1, x + size - 4, y + size - 1), GOLD_DARK)
    rect(im, (x + size - 1, y + 3, x + size - 1, y + size - 4), GOLD_DARK)
    rect(im, (x + 3, y + 3, x + size - 4, y + size - 4), rgb("#22160e"))
    rect(im, (x + 4, y + 4, x + size - 5, y + size - 5), rgb("#150d14"))
    for a, b in ((0, 0), (size - 4, 0), (0, size - 4), (size - 4, size - 4)):
        rect(im, (x + a - 1, y + b - 1, x + a + 4, y + b + 4), OUTLINE)
        rect(im, (x + a, y + b, x + a + 3, y + b + 3), GEM)
        rect(im, (x + a, y + b, x + a + 2, y + b + 2), GEM_LIGHT)
        rect(im, (x + a + 1, y + b + 1, x + a + 1, y + b + 1), rgb("#e8fdff"))


def keycap(width, lit=False):
    im = Image.new("RGBA", (width, KEY_H))
    stone(im, (0, 0, width - 1, KEY_H - 1), STONE_ON if lit else STONE, width * 31 + (7 if lit else 0))
    return im


def stud(im, x, y):
    rect(im, (x - 1, y - 1, x + 2, y + 2), OUTLINE)
    rect(im, (x, y, x + 1, y + 1), GOLD)
    rect(im, (x, y, x, y), GOLD_LIGHT)


def icon(name):
    path = ICON_DIR / f"gui_{name}.png"
    image = Image.open(path).convert("RGBA")
    if image.size != (32, 32):
        raise ValueError(f"{path.name}: GUI icons must be 32x32")
    return image


def menu_icon(role):
    return MENU_ICONS.get(role, role)


# ------------------------------------------------------------------ 背景
def base_panel(seed):
    im = Image.new("RGBA", (VW, VH))
    wood_frame(im, (0, 0, VW - 1, VH - 1), FRAME, seed)
    vanilla_panel(im, (FRAME + 1, FRAME + 1, VW - FRAME - 2, VH - FRAME - 2), seed + 5)
    corners(im, (0, 0, VW - 1, VH - 1))
    banner(im, VW // 2, 2, BANNER_W, 17)
    # 詳細欄：木枠の中に羊皮紙、上に額縁と飾り線。
    wood_frame(im, DETAIL, 3, seed + 11)
    parchment(im, (DETAIL[0] + 3, DETAIL[1] + 3, DETAIL[2] - 3, DETAIL[3] - 3), seed + 12)
    icon_frame(im, ICON_FRAME[0], ICON_FRAME[1], 40)
    divider(im, DETAIL_CX, DIVIDER_Y, DETAIL[2] - DETAIL[0] - 26)
    # 操作案内：木の板と金の鋲。
    rect(im, KEYS, BLACK)
    wood(im, (KEYS[0] + 1, KEYS[1] + 1, KEYS[2] - 1, KEYS[3] - 1), seed + 21)
    rect(im, (KEYS[0] + 1, KEYS[1] + 1, KEYS[2] - 1, KEYS[1] + 1), WOOD_LIGHT)
    rect(im, (KEYS[0] + 1, KEYS[3] - 1, KEYS[2] - 1, KEYS[3] - 1), WOOD_DARK)
    for x in (KEYS[0] + 4, KEYS[2] - 5):
        stud(im, x, (KEYS[1] + KEYS[3]) // 2)
    return im


def menu_background():
    im = base_panel(101)
    inset(im, STRIP, INSET_FILL)
    for index, role in enumerate(MENU):
        x, y = (COL0, COL1)[index % 2], row_y(index // 2)
        stone(im, (x, y, x + BTN_W - 1, y + ROW_H - 1), STONE, 300 + index)
    stone(im, (COL0, row_y(7), COL1 + BTN_W - 1, row_y(7) + ROW_H - 1), STONE, 399)
    return im


def menu_icons(texels):
    """ボタンの小さいアイコンは 16 GUI px = 32 画素で、元の画像を等倍で置く。"""
    for index, role in enumerate(MENU):
        x, y = (COL0, COL1)[index % 2], row_y(index // 2)
        texels.alpha_composite(icon(menu_icon(role)), ((x + 3) * K, (y + 2) * K))
    texels.alpha_composite(icon("close"), ((COL0 + 3) * K, (row_y(7) + 2) * K))


def settings_background():
    im = base_panel(202)
    inset(im, STRIP, INSET_FILL)
    for i in range(2):
        x = TAB_X + i * (TAB_W + TAB_GAP)
        stone(im, (x, STRIP[1] + 2, x + TAB_W - 1, STRIP[3] - 1), STONE_OFF, 500 + i)
    for row in range(ROWS):
        stone(im, (LIST_X, row_y(row), LIST_X + LIST_W - 1, row_y(row) + ROW_H - 1), STONE, 600 + row)
    track = (TRACK_X, ROW_TOP, TRACK_X + 3, row_y(ROWS - 1) + ROW_H - 1)
    inset(im, track, rgb("#373737"))
    return im


def to_texels(im):
    return im.resize((im.width * K, im.height * K), Image.Resampling.NEAREST)


# ------------------------------------------------------------------ 動く部品
def selection(width):
    """選択中の枠：剣のカーソル・白い外線・内側の淡い光。width はボタンの幅（GUI px）。"""
    im = Image.new("RGBA", (SWORD_W + width, ROW_H))
    im.alpha_composite(sword(), (-1, (ROW_H - 9) // 2))
    x0 = SWORD_W
    rect(im, (x0 + 1, 1, x0 + width - 2, ROW_H - 2), (255, 255, 255, 34))
    draw = ImageDraw.Draw(im)
    draw.rectangle((x0, 0, x0 + width - 1, ROW_H - 1), outline=rgb("#ffffff"))
    draw.rectangle((x0 + 1, 1, x0 + width - 2, ROW_H - 2), outline=(255, 255, 160, 150))
    return im


def dimmer(width, height):
    im = Image.new("RGBA", (width, height))
    rect(im, (1, 1, width - 2, height - 2), (16, 16, 16, 150))
    return im


def tab_on():
    im = Image.new("RGBA", (TAB_W, STRIP[3] - STRIP[1] - 2))
    stone(im, (0, 0, TAB_W - 1, im.height - 1), STONE, 777)
    rect(im, (2, im.height - 3, TAB_W - 3, im.height - 3), GOLD)
    return im


def tab_selection():
    height = STRIP[3] - STRIP[1] - 2
    im = Image.new("RGBA", (SWORD_W + TAB_W, height))
    im.alpha_composite(sword(), (-1, (height - 9) // 2))
    ImageDraw.Draw(im).rectangle((SWORD_W, 0, SWORD_W + TAB_W - 1, height - 1), outline=rgb("#ffffff"))
    return im


def arrow(left):
    im = Image.new("RGBA", (6, 9))
    px = im.load()
    for y in range(9):
        reach = 4 - abs(y - 4)
        for x in range(reach + 1):
            px[(5 - x) if left else x, y] = OUTLINE if x == reach or y in (0, 8) else GOLD_LIGHT if y < 4 else GOLD
    return im


def thumb():
    """スクロールのつまみ（1 行分）。行を続けて置くと 1 本の棒になる。"""
    im = Image.new("RGBA", (4, ROW_PITCH))
    rect(im, (0, 0, 3, ROW_PITCH - 1), rgb("#9a938b"))
    rect(im, (0, 0, 0, ROW_PITCH - 1), rgb("#b8b1a8"))
    rect(im, (3, 0, 3, ROW_PITCH - 1), rgb("#58534e"))
    return im


# ------------------------------------------------------------------ 字形の登録
def ink_width(cell):
    alpha = cell.getchannel("A")
    for x in range(cell.width - 1, -1, -1):
        if alpha.crop((x, 0, x + 1, cell.height)).getbbox():
            return x + 1
    return 0


def java_advance(width_px, height_u, cell_px):
    """Minecraft の bitmap 定義と同じ字送り：(int)(0.5 + 幅 × (height / 画素高)) + 1（float で計算）。"""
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

    def grid(self, texture, entries, y_gui):
        """同じ大きさ・同じ縦位置（GUI px）の字形を 1 枚の画像に横並びで登録する。entries は (名前, 画素の画像)。"""
        y_u = lv(y_gui)
        cells = [(name, *self._cell(img, y_u)) for name, img in entries]
        width, height = cells[0][1].size
        sheet = Image.new("RGBA", (width * len(cells), height))
        chars = ""
        for i, (name, cell, units, ascent) in enumerate(cells):
            if cell.size != (width, height):
                raise ValueError(f"{texture}: mixed cell sizes")
            sheet.alpha_composite(cell, (i * width, 0))
            cp = self.next
            self.next += 1
            chars += chr(cp)
            self.glyphs[name] = {"char": cp, "advance": java_advance(ink_width(cell), units, height)}
        self.textures[texture] = sheet
        self.providers.append({"type": "bitmap", "file": f"{NAMESPACE}:font/menu_panel/{texture}.png",
                               "height": cells[0][2], "ascent": cells[0][3], "chars": [chars]})


def tiles(reg, kind, texels):
    """パネル全体を 26×31 論理px の 8 片に分ける（上段は基準線の上、下段は下）。"""
    for row in range(2):
        pieces = [(f"bg.{kind}.{row * 4 + col}",
                   texels.crop((col * 26 * S, row * 31 * S, (col + 1) * 26 * S, (row + 1) * 31 * S)))
                  for col in range(4)]
        reg.grid(f"bg_{kind}_{row}", pieces, row * 31 * 4)


def build_art():
    reg = Registry()
    menu = to_texels(menu_background())
    menu_icons(menu)
    tiles(reg, "menu", menu)
    tiles(reg, "settings", to_texels(settings_background()))
    half = to_texels(selection(BTN_W))
    full = to_texels(selection(LIST_W))
    mid = full.width // 2
    dim = to_texels(dimmer(BTN_W, ROW_H))
    left, right, bar = to_texels(arrow(True)), to_texels(arrow(False)), to_texels(thumb())
    for row in range(ROWS):
        y = row_y(row)
        reg.grid(f"sel_{row}", [(f"sel.half.{row}", half)], y)
        reg.grid(f"dim_{row}", [(f"dim.{row}", dim)], y)
        reg.grid(f"full_{row}", [(f"sel.full.{row}.0", full.crop((0, 0, mid, full.height))),
                                 (f"sel.full.{row}.1", full.crop((mid, 0, full.width, full.height)))], y)
        reg.grid(f"arrow_{row}", [(f"arrow.l.{row}", left), (f"arrow.r.{row}", right)], y + (ROW_H - 9) // 2)
        reg.grid(f"thumb_{row}", [(f"thumb.{row}", bar)], y)
    reg.grid("tab", [("tab.on", to_texels(tab_on()))], STRIP[1] + 1)
    reg.grid("tab_sel", [("tab.sel", to_texels(tab_selection()))], STRIP[1] + 1)
    for kind, y in (("keys", KEY_Y), ("act", ACT_Y)):
        reg.grid(f"key_{kind}_s", [(f"key.{kind}.s", to_texels(keycap(KEY_SMALL)))], y)
        reg.grid(f"key_{kind}_w", [(f"key.{kind}.w", to_texels(keycap(KEY_WIDE)))], y)
    names = sorted({menu_icon(role) for role in (*MENU, "close")} | set(SETTING_ICONS))
    big = [(f"icon.{name}", icon(name).resize((64, 64), Image.Resampling.NEAREST)) for name in names]
    reg.grid("icons", big, ICON_FRAME[1] + 4)
    spaces = {}
    for i, step in enumerate(SPACE_STEPS):
        spaces[chr(SPACE_BASE + i)] = step
        spaces[chr(SPACE_BASE + 0x10 + i)] = -step
    reg.providers.append({"type": "space", "advances": spaces})
    return reg


# ------------------------------------------------------------------ 文字フォント
def load_advances():
    table = {}
    for line in ADVANCES.read_text(encoding="ascii").splitlines():
        cp, *row = line.split(" ")
        table[int(cp, 16)] = dict(zip(WEIGHTS, map(int, row)))
    return table


def server_advance(units, size):
    ppem = round(size * OVERSAMPLE)
    return round(units * ppem / 1000)


def hinted_overrides(advances):
    """FreeType（Pillow）の自動ヒンティング後の字送りが式と違う文字だけを、行ごとに画素で記録する。"""
    overrides = {}
    fonts = {}
    for name, (size, weight, _) in TEXT_STYLES.items():
        key = (size, weight)
        if key not in fonts:
            font = ImageFont.truetype(str(TTF_DIR / f"noto_sans_jp_{weight}.ttf"), round(size * OVERSAMPLE),
                                      layout_engine=ImageFont.Layout.BASIC)
            rows = {}
            for cp, row in advances.items():
                actual = font.getlength(chr(cp))
                if actual != int(actual):
                    raise ValueError(f"fractional hinted advance {name} {cp:x} {actual}")
                if int(actual) != server_advance(row[weight], size):
                    rows[f"{cp:x}"] = int(actual)
            fonts[key] = rows
        overrides[name] = fonts[key]
    return overrides


def text_font(style):
    size, weight, y = TEXT_STYLES[style]
    shift = round(y + ASCENT_EM * size - BASELINE, 3)
    return {"providers": [{"type": "ttf", "file": f"{NAMESPACE}:challenge_panel/noto_sans_jp_{weight}.ttf",
                           "size": size, "oversample": OVERSAMPLE, "shift": [0, shift], "skip": ""}]}


# ------------------------------------------------------------------ 書き出しと照合
def json_bytes(data):
    return (json.dumps(data, ensure_ascii=True, indent=2) + "\n").encode("utf-8")


def png_bytes(image):
    out = BytesIO()
    image.save(out, format="PNG", optimize=True)
    return out.getvalue()


def metadata(reg, overrides):
    return {
        "version": 1,
        "panel": {"width": PW, "height": PH},
        "artFont": f"{NAMESPACE}:{ART_FONT}",
        "spaces": [{"step": step, "positive": SPACE_BASE + i, "negative": SPACE_BASE + 0x10 + i}
                   for i, step in enumerate(SPACE_STEPS)],
        "glyphs": reg.glyphs,
        "heads": {},
        "oversample": OVERSAMPLE,
        "styles": {name: {"font": f"{NAMESPACE}:{TEXT_FONT_PREFIX}{name}", "size": size, "weight": weight,
                          "advanceOverrides": overrides[name]}
                   for name, (size, weight, _) in TEXT_STYLES.items()},
        "layout": layout(),
    }


def outputs():
    reg = build_art()
    files = {TEXTURE_DIR / f"{name}.png": png_bytes(img) for name, img in reg.textures.items()}
    files[FONT_DIR / f"{ART_FONT}.json"] = json_bytes({"providers": reg.providers})
    for style in TEXT_STYLES:
        files[FONT_DIR / f"{TEXT_FONT_PREFIX}{style}.json"] = json_bytes(text_font(style))
    files[METADATA] = json_bytes(metadata(reg, hinted_overrides(load_advances())))
    files[VERSION] = b"1"
    return files


def stale_files(expected):
    old = set(TEXTURE_DIR.glob("*.png")) | set(FONT_DIR.glob(f"{TEXT_FONT_PREFIX}*.json"))
    return sorted(path for path in old if path not in expected)


def generate():
    files = outputs()
    for path in stale_files(files):
        path.unlink()
    for path, data in files.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    glyphs = json.loads(files[METADATA])["glyphs"]
    print(f"menu panel: glyphs={len(glyphs)} textures={sum(1 for p in files if p.suffix == '.png')} "
          f"styles={len(TEXT_STYLES)}")


def unchanged(path, data):
    if not path.is_file():
        return False
    current = path.read_bytes()
    # チェックアウト時の改行変換を許すのはテキストだけ。PNG の署名には CR LF が含まれる。
    if path.suffix != ".png":
        current = current.replace(b"\r\n", b"\n")
    return current == data


def check():
    files = outputs()
    mismatches = [str(path.relative_to(PACK)) for path, data in files.items() if not unchanged(path, data)]
    mismatches += [f"{path.relative_to(PACK)} (stale)" for path in stale_files(files)]
    if mismatches:
        raise SystemExit("Out-of-date menu panel assets: " + ", ".join(mismatches))
    print(f"ok menu panel files={len(files)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="生成物を書き換えずに一致を確かめる")
    args = parser.parse_args()
    if args.check:
        check()
    else:
        generate()


if __name__ == "__main__":
    main()
