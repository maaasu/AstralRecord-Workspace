#!/usr/bin/env python3
"""ダンジョン生成カットインのJavaフォントと配布アセットを作成します。"""

import argparse
import io
import json
import math
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
FONT = "assets/astralrecord/font/dungeon_generation.json"
BOARD = "assets/astralrecord/textures/font/dungeon_generation_board.png"
TILES = "assets/astralrecord/textures/font/dungeon_generation_tiles.png"

# DungeonGenerationCutin.java の文字番号・字送りと合わせる。
WIDTH, HEIGHT = 72, 48
# バニラのタイトルは画面中央から y=-10 に描き、bitmap の基準線は +7。
ASCENT = HEIGHT // 2 - 10 + 7
ART_SCALE = 3
FRAMES = 12
ROWS, STRIDE, TILE_TOP = 8, 4, 8
TILE_SIZE, TILE_COUNT = 7, 38
TILE_HEIGHT = ASCENT - TILE_TOP
SPACE_CENTER, BOARD_BASE, TILE_BASE = 0xE100, 0xE200, 0xE300


def intro_inscription():
    title = "DUNGEON ATLAS"
    assets = ROOT / "assets/astralrecord"
    font = json.loads((assets / "font/location_hud_text.json").read_text(encoding="utf-8"))
    bitmap = next(provider for provider in font["providers"]
                  if provider.get("file") == "astralrecord:font/location_hud_text.png")
    rows = bitmap["chars"]
    positions = {char: (x, y) for y, row in enumerate(rows) for x, char in enumerate(row) if char in title}
    with Image.open(assets / "textures" / bitmap["file"].split(":", 1)[1]) as source:
        atlas = source.getchannel("A")
    cell_width, cell_height = atlas.width // len(rows[0]), atlas.height // len(rows)
    height = bitmap["height"]
    width = round(cell_width * height / cell_height)
    mask = Image.new("L", (len(title) * (width + 2), height))
    cursor = 0
    for char in title:
        if char == " ":
            cursor += 4
            continue
        x, y = positions[char]
        glyph = atlas.crop((x * cell_width, y * cell_height, (x + 1) * cell_width, (y + 1) * cell_height))
        glyph = glyph.resize((width, height), Image.Resampling.NEAREST)
        mask.paste(glyph, (cursor, 0))
        cursor += glyph.getbbox()[2] + 2
    mask = mask.crop(mask.getbbox())
    ink = Image.new("RGBA", mask.size, "#e0c797")
    ink.putalpha(mask)
    return ink


PALETTE = ("#302e35", "#353239", "#39363d", "#343138", "#3c383e")
MOSS = ("#4c583c", "#63704a", "#768052")


def masonry(draw, box, palette=PALETTE, seam="#2a282f"):
    """石板に段違いの目地と欠けを入れます。"""
    x1, y1, x2, y2 = box
    draw.rectangle(box, fill=seam)
    for row, y in enumerate(range(y1, y2, 11)):
        x = x1
        column = 0
        while x < x2:
            span = (16, 25, 19, 23)[(row + column * 3) % 4]
            if not column and row % 2:
                span -= 9
            end_x, end_y = min(x + span - 1, x2), min(y + 9, y2)
            shade = palette[(row * 3 + column * 4) % len(palette)]
            draw.rectangle((x, y, end_x, end_y), fill=shade)
            if end_x - x > 7 and end_y - y > 4:
                draw.line((x + 2, y + 1, end_x - 3, y + 1), fill=palette[(row + column + 1) % len(palette)])
                if (row + column) % 3 == 0:
                    draw.line((end_x - 6, end_y - 3, end_x - 4, end_y - 3, end_x - 4, end_y - 1), fill=seam)
            x = end_x + 2
            column += 1


def moss(draw, x, y, width, seed):
    """石の割れ目に沿った角ばった苔の形を重ねます。"""
    for step in range(0, width, 3):
        run = (seed + step * 5) % 7 + 2
        shade = MOSS[(seed + step) % len(MOSS)]
        draw.rectangle((x + step, y + (step % 2), x + step + 2, y + run), fill=shade)
        if run > 4:
            draw.point((x + step, y + 1), fill="#879060")


def flame(draw, x, y, sway):
    """下端に芯がある、暖色の松明の炎です。"""
    draw.polygon([(x - 4, y + 7), (x - 4, y + 3), (x - 2, y + 1),
                  (x + sway, y - 4), (x + 1, y + 1), (x + 4, y + 3),
                  (x + 4, y + 7), (x + 2, y + 9), (x - 2, y + 9)], fill="#793b32")
    draw.polygon([(x - 3, y + 7), (x - 3, y + 3), (x - 1, y + 2),
                  (x + sway, y - 2), (x + 1, y + 3), (x + 3, y + 4),
                  (x + 2, y + 7), (x, y + 8)], fill="#ed924a")
    draw.polygon([(x - 2, y + 6), (x, y + 2), (x + 2, y + 5), (x + 1, y + 7), (x - 1, y + 7)], fill="#ffe4a3")
    draw.point((x + sway * 2, y - 8), fill="#d88b54")


def lantern(draw, x, y, frame, offset):
    """鉄枠の小さな角灯を卓の縁に配置します。"""
    lit = frame > offset
    draw.line((x - 2, y - 3, x - 2, y - 5, x + 2, y - 5, x + 2, y - 3), fill="#84705a")
    draw.polygon([(x - 4, y - 1), (x - 2, y - 3), (x + 2, y - 3),
                  (x + 4, y - 1), (x + 3, y + 6), (x - 3, y + 6)], fill="#211d25")
    draw.rectangle((x - 2, y, x + 2, y + 4), fill="#cd7947" if lit else "#584638")
    draw.line((x - 1, y, x - 1, y + 3), fill="#ffdb8d" if lit else "#967452")
    if lit:
        draw.point((x + frame % 2, y + 1), fill="#fff3c6")
    draw.line((x - 3, y + 5, x + 3, y + 5), fill="#8f684a")


def brick(draw, x, y, width, height, shade, light, shadow, chip=0):
    draw.rectangle((x, y, x + width - 1, y + height - 1), fill=shade)
    draw.line((x, y, x + width - 2, y), fill=light)
    draw.line((x, y + 1, x, y + height - 2), fill=light)
    draw.line((x + 1, y + height - 1, x + width - 1, y + height - 1), fill=shadow)
    draw.line((x + width - 1, y + 1, x + width - 1, y + height - 2), fill=shadow)
    if chip:
        cx = x + 3 + (chip * 3) % (width - 5)
        cy = y + 3 + chip % (height - 4)
        draw.line((cx - 2, cy, cx, cy, cx, cy + 1, cx + 2, cy + 1), fill=shadow)
        draw.line((cx - 1, cy + 2, cx + 1, cy + 2), fill=light)
        draw.point((x + 2, y + height - 2), fill=shadow)


def board_art(frame, inscription):
    image = Image.new("RGBA", (WIDTH * ART_SCALE, HEIGHT * ART_SCALE))
    draw = ImageDraw.Draw(image)
    outline = [(7, 0), (208, 0), (215, 7), (215, 136), (208, 143), (7, 143), (0, 136), (0, 7)]
    draw.polygon(outline, fill=(28, 25, 32, 246))
    draw.line(outline + [outline[0]], fill="#574739", width=2)
    draw.line((7, 2, 208, 2), fill="#8c674c")
    draw.line((8, 140, 207, 140), fill="#6a4d3d")
    draw.line((8, 142, 207, 142), fill="#332931")
    draw.rectangle((6, 23, 209, 129), fill="#161620")
    masonry(draw, (8, 25, 207, 127))
    draw.line((8, 25, 207, 25), fill="#26252c")
    draw.line((8, 128, 207, 128), fill="#54494b")
    for x, y, width, seed in ((9, 28, 15, 3), (190, 26, 15, 8), (182, 119, 20, 3), (10, 118, 14, 7)):
        moss(draw, x, y, width, seed)
    for x in (8, 207):
        for y in (9, 134):
            draw.rectangle((x - 3, y - 2, x + 3, y + 2), fill="#514138")
            draw.rectangle((x - 1, y - 1, x + 1, y + 1), fill="#be8a63")
            draw.point((x - 1, y - 1), fill="#ecd1a0")
    rule_end = (image.width - inscription.width) // 2 - 7 if frame == 0 else 94
    for start, end in ((31, rule_end), (184, image.width - 1 - rule_end)):
        draw.line((start, 12, end, 12), fill="#664d3e")
        draw.point((end, 12), fill="#bc875b")

    if frame == 0:
        intro_art(draw)
        image.alpha_composite(inscription, ((image.width - inscription.width) // 2, 12 - inscription.height // 2))
    else:
        # 門と同じ菱形の印章を銅枠に刻み、完成時だけ芯を琥珀色に灯す。
        draw.polygon([(107, 5), (114, 12), (107, 19), (100, 12)], outline="#805c42", fill="#30272a")
        draw.line((103, 12, 107, 8, 110, 11), fill="#bc9168")
        draw.line((107, 10, 107, 14), fill="#ffd99c" if frame == FRAMES else "#bd9670")
        # 奥へ続く道に合わせ、卓の縁を照らす角灯が順に点る。
        for x, y, offset in ((24, 12, 0), (191, 12, 3), (35, 133, 6), (180, 133, 9)):
            lantern(draw, x, y, frame, offset)
        for x, direction in ((61, -1), (154, 1)):
            color = "#9b6748" if frame == FRAMES else "#544139"
            draw.line((x, 135, x + 12 * direction, 135, x + 14 * direction, 133), fill=color)
    return image


def intro_art(draw):
    """三段の石床と焚火が手前にある、封印された石窟門を描きます。"""
    draw.rectangle((8, 24, 207, 127), fill="#201d29")
    for x, direction in ((8, 1), (207, -1)):
        for width, height, top, color in (
            (26, 48, 29, "#302d37"), (39, 39, 40, "#292631"), (46, 23, 63, "#25232e"),
        ):
            edge = x + width * direction
            draw.polygon([(x, top), (edge - 5 * direction, top), (edge, top + 8),
                          (edge, top + height), (x, top + height + 8)], fill=color)
    draw.polygon([(8, 108), (40, 100), (81, 92), (133, 92), (175, 100), (207, 108),
                  (207, 127), (8, 127)], fill="#3c3438")
    draw.polygon([(63, 115), (82, 95), (135, 95), (152, 115), (163, 127), (51, 127)], fill="#27252e")
    for x, sign in ((36, 1), (178, -1)):
        draw.polygon([(x - 15, 106), (x - 9, 94), (x + 9, 93), (x + 20 * sign, 103),
                      (x + 15, 114), (x - 15, 114)], fill="#503837")
        draw.line((x - 13, 113, x + 12, 113), fill="#785043")
    for x, y in ((15, 119), (26, 72), (38, 63), (51, 117), (166, 116),
                 (179, 67), (186, 79), (195, 116)):
        draw.line((x, y, x + 5, y, x + 6, y + 1), fill="#635052")
        draw.line((x + 1, y + 2, x + 6, y + 2), fill="#2b242a")

    # 門の奥行きと段違いの石積み。
    draw.polygon([(52, 107), (52, 70), (63, 70), (63, 55), (75, 55),
                  (75, 43), (88, 43), (88, 34), (132, 34), (142, 39),
                  (158, 49), (169, 67), (169, 105), (153, 116), (69, 116)], fill="#17151e")
    draw.polygon([(131, 34), (144, 39), (144, 49), (155, 49), (155, 60), (167, 65),
                  (167, 79), (177, 88), (177, 107), (158, 113), (158, 73),
                  (145, 67), (145, 53), (133, 53)], fill="#38323d")
    draw.line((134, 36, 144, 41, 144, 48, 155, 50, 155, 60, 165, 65), fill="#595057")
    draw.line((158, 89, 174, 94), fill="#57464a")
    draw.line((158, 103, 176, 105), fill="#544447")
    draw.polygon([(77, 106), (77, 70), (87, 70), (87, 59), (97, 59), (97, 51),
                  (120, 51), (120, 59), (130, 59), (130, 70), (140, 70), (140, 106)], fill="#2b222e")
    draw.polygon([(84, 104), (84, 73), (93, 73), (93, 63), (122, 63), (122, 74), (132, 74),
                  (132, 104)], fill="#17151f")
    for x in (92, 101, 111, 120):
        draw.rectangle((x, 73, x + 5, 101), fill="#30252f")
        draw.line((x, 74, x, 98), fill="#4e333e")
    draw.line((91, 86, 125, 86), fill="#65413f", width=3)
    draw.line((92, 95, 124, 95), fill="#483137", width=2)

    stones = (
        (55, 90, 21, 19), (56, 74, 19, 15), (63, 60, 20, 13), (72, 48, 19, 11),
        (84, 38, 16, 12), (101, 34, 17, 14), (119, 38, 16, 12), (130, 48, 19, 11),
        (138, 60, 20, 13), (146, 74, 17, 15), (144, 90, 22, 19),
        (76, 78, 9, 21), (80, 62, 11, 15), (88, 52, 13, 13),
        (101, 49, 17, 13), (118, 52, 13, 13), (128, 62, 11, 15), (136, 78, 9, 21),
    )
    shades = (
        ("#756b65", "#918474", "#504750"), ("#665c5c", "#8a7a6a", "#483e48"),
        ("#85786b", "#a49782", "#5a5255"), ("#746a68", "#968675", "#504650"),
    )
    for index, (x, y, width, height) in enumerate(stones[:11]):
        draw.polygon([(x, y), (x + 4, y - 3), (x + width + 3, y - 3),
                      (x + width - 1, y)], fill="#a2907c" if 2 <= index <= 8 else "#937968")
        draw.polygon([(x + width - 1, y), (x + width + 3, y - 3),
                      (x + width + 3, y + height - 3), (x + width - 1, y + height - 1)], fill="#4b3f47")
    for index, rect in enumerate(stones):
        brick(draw, *rect, *shades[(index * 5) % len(shades)], index % 4)
    draw.line((58, 103, 70, 103), fill="#c18b63")
    draw.line((149, 103, 162, 103), fill="#ba855f")
    draw.line((57, 92, 57, 98), fill="#aa835f")
    draw.line((146, 93, 146, 98), fill="#aa835f")
    draw.line((85, 46, 95, 46), fill="#a1a084")
    draw.line((105, 36, 114, 36), fill="#c8b198")

    # 封印紋の周りに赤銅色の反射を落とす。
    draw.polygon([(109, 74), (118, 81), (118, 89), (109, 96), (100, 89), (100, 81)], fill="#4d303c")
    draw.line((109, 70, 121, 83, 109, 98, 97, 83, 109, 70), fill="#7b4b44", width=2)
    draw.line((109, 73, 118, 83, 109, 95, 100, 83, 109, 73), fill="#e5a46a", width=2)
    draw.line((109, 78, 109, 90), fill="#f8c181", width=2)
    draw.point((109, 84), fill="#fff1c0")
    draw.point((96, 84), fill="#a87059")
    draw.point((122, 84), fill="#a87059")

    for front, left, right, level in ((105, 83, 135, 0), (114, 74, 144, 1), (124, 64, 155, 2)):
        draw.polygon([(left + 8, front - 6), (right - 8, front - 6), (right, front),
                      (left, front)], fill=("#897866", "#736459", "#6a5a54")[level])
        draw.polygon([(left, front), (right, front), (right, front + 4), (left, front + 4)], fill="#4b4044")
        draw.line((left + 3, front, right - 3, front), fill="#ad926f")
        for x in (left + 14, (left + right) // 2, right - 14):
            draw.line((x + level - 1, front - 4, x, front + 3), fill="#57494a")

    for x, y in ((36, 92), (178, 92)):
        draw.polygon([(x - 12, y + 14), (x, y + 10), (x + 12, y + 14),
                      (x + 9, y + 17), (x - 9, y + 17)], fill="#573b38")
        brick(draw, x - 7, y + 10, 14, 5, "#65514a", "#987051", "#402f36", 0)
        draw.line((x - 5, y + 9, x + 5, y + 5), fill="#b77650", width=2)
        draw.line((x - 5, y + 5, x + 5, y + 9), fill="#c98b58", width=2)
        flame(draw, x, y, -2 if x < 100 else 2)
        draw.point((x - 6, y - 4), fill="#a4684e")
        draw.point((x + 6, y - 12), fill="#c68255")
    for x, y in ((17, 119), (31, 121), (50, 111), (164, 112), (184, 121), (194, 118)):
        brick(draw, x, y, 8, 4, "#655251", "#856a5d", "#423338")
    for x, y, width, seed in ((52, 79, 9, 3), (64, 60, 12, 1), (129, 48, 9, 7),
                               (155, 88, 12, 9), (29, 118, 18, 3), (168, 117, 15, 5)):
        moss(draw, x, y, width, seed)
    draw.line((15, 131, 48, 131, 52, 134, 70, 134), fill="#815b48")
    draw.line((145, 134, 163, 134, 167, 131, 200, 131), fill="#815b48")


def tile_image():
    return Image.new("RGBA", (TILE_SIZE * ART_SCALE, TILE_HEIGHT * ART_SCALE))


def route_art(mask, active):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    endpoints = [(10, 0), (20, 10), (10, 20), (0, 10)]
    edges = [point for index, point in enumerate(endpoints) if mask & (1 << index)]
    for x, y in edges:
        draw.line((10, 12, x, min(20, y + 2)), fill="#221d25", width=9)
        draw.line((10, 12, x, min(20, y + 2)), fill="#785e52" if active else "#514850", width=7)
    for x, y in edges:
        draw.line((10, 10, x, y), fill="#ab926e" if active else "#7c7474", width=7)
    for x, y in edges:
        draw.line((10, 10, x, y), fill="#e1b985" if active else "#ada2a0", width=3)
        mortar = "#81654f" if active else "#5e555b"
        edge = "#ecd19a" if active else "#bab0aa"
        if x == 10:
            joint = 4 if y < 10 else 16
            draw.line((7, joint, 10, joint, 11, joint + 1, 13, joint + 1), fill=mortar)
            draw.line((8, joint + 1, 9, joint + 1), fill=edge)
        else:
            joint = 4 if x < 10 else 16
            draw.line((joint, 7, joint, 10, joint + 1, 11, joint + 1, 13), fill=mortar)
            draw.line((joint + 1, 8, joint + 1, 9), fill=edge)
    draw.point((10, 9), fill="#ffe7aa" if active else "#ddd1bf")
    return image


def foundation(draw, round_room=False, highlight=False):
    rim = "#c9b28d" if highlight else "#9e9494"
    if round_room:
        draw.polygon([(2, 9), (6, 5), (14, 5), (18, 9), (18, 15), (14, 19),
                      (6, 19), (2, 15)], fill="#332b32")
        draw.polygon([(2, 8), (6, 4), (14, 4), (18, 8), (18, 13), (14, 17),
                      (6, 17), (2, 13)], fill=rim)
        draw.polygon([(5, 9), (7, 7), (13, 7), (15, 9), (15, 12), (13, 14),
                      (7, 14), (5, 12)], fill="#56494d")
        draw.line((2, 8, 6, 4, 14, 4), fill="#c9bab0")
        draw.polygon([(2, 13), (6, 17), (6, 19), (2, 15)], fill="#786a6d")
        draw.polygon([(6, 17), (14, 17), (14, 19), (6, 19)], fill="#5d5059")
        draw.polygon([(14, 17), (18, 13), (18, 15), (14, 19)], fill="#4c404a")
    else:
        draw.polygon([(1, 8), (6, 4), (19, 4), (19, 15), (15, 19), (1, 19)], fill="#332b32")
        draw.polygon([(1, 8), (6, 4), (19, 4), (19, 12), (15, 16), (1, 16)], fill=rim)
        draw.polygon([(4, 9), (7, 7), (16, 7), (16, 11), (14, 13), (4, 13)], fill="#56494d")
        draw.line((1, 8, 6, 4, 19, 4), fill="#cebeaf")
        draw.polygon([(1, 16), (15, 16), (15, 19), (1, 19)], fill="#71646a")
        draw.polygon([(15, 16), (19, 12), (19, 15), (15, 19)], fill="#4e424b")
        draw.line((1, 16, 15, 16, 19, 12), fill="#ab9993")
        draw.line((6, 17, 6, 19), fill="#4c424a")
        draw.line((11, 17, 11, 19), fill="#50454d")


def chamber(round_room=False, rising=False):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, round_room, rising)
    if round_room:
        draw.line((2, 8, 2, 11, 6, 15, 14, 15, 18, 11, 18, 8), fill="#76696b", width=2)
        draw.line((2, 8, 6, 4, 14, 4, 18, 8), fill="#c9bab0", width=2)
        for x, y in ((6, 5), (14, 5), (6, 15), (14, 15)):
            draw.point((x, y), fill="#8d7f78")
        draw.line((7, 10, 13, 10), fill="#82736b")
        draw.point((10, 10), fill="#db9c5a")
    else:
        draw.line((1, 8, 1, 13, 14, 13, 18, 9, 18, 5), fill="#6c6066", width=3)
        draw.line((1, 8, 6, 4, 18, 4), fill="#c9bab0", width=2)
        draw.line((2, 10, 2, 15, 12, 15), fill="#93837e")
        for x, y in ((3, 13), (9, 13), (14, 12), (9, 4), (15, 4)):
            draw.point((x, y), fill="#544854")
        draw.line((5, 9, 9, 9, 9, 11, 14, 11), fill="#887972")
        draw.point((6, 8), fill="#dfa35f")
    if rising:
        draw.point((7, 3), fill="#fff0bc")
        draw.point((15, 1), fill="#db9b64")
        draw.line((10, 0, 10, 2), fill="#e5ab70")
    return image


def entrance_art(rising):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, highlight=rising)
    draw.polygon([(2, 15), (2, 8), (4, 8), (4, 5), (6, 5), (6, 3), (14, 3), (14, 5),
                  (16, 5), (16, 8), (18, 8), (18, 15)], fill="#a59d96")
    draw.polygon([(6, 14), (6, 8), (8, 8), (8, 6), (12, 6), (12, 8), (14, 8), (14, 14)],
                 fill="#263d41")
    draw.line((7, 13, 7, 9, 9, 7, 11, 7), fill="#466d62")
    draw.line((2, 8, 4, 8, 4, 5, 6, 5, 6, 3, 14, 3), fill="#e0cbb6")
    draw.line((18, 8, 18, 15, 15, 17), fill="#594953")
    draw.line((2, 11, 5, 11), fill="#6b5d60")
    draw.line((15, 11, 17, 11), fill="#6b5d60")
    draw.line((6, 14, 14, 14), fill="#78b6a0")
    draw.point((3, 10), fill="#d0ebce")
    draw.point((17, 10), fill="#9acbb1")
    draw.line((10, 9, 10, 12), fill="#a2ebc9" if rising else "#86cfb2")
    if rising:
        draw.line((9, 11, 11, 11), fill="#d4f6d7")
        draw.point((10, 1), fill="#c4e8ce")
    return image


def boss_art(rising):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, highlight=rising)
    draw.polygon([(1, 16), (1, 6), (4, 6), (4, 3), (16, 3), (16, 6), (19, 6), (19, 16),
                  (16, 19), (4, 19)], fill="#55404a")
    draw.rectangle((4, 5, 16, 15), fill="#a36e51")
    draw.line((4, 5, 16, 5, 16, 14), fill="#eab77e")
    draw.line((4, 6, 4, 14), fill="#d79157")
    draw.rectangle((6, 7, 14, 15), fill="#713f46")
    draw.line((6, 7, 14, 7), fill="#9c5754")
    draw.line((10, 7, 10, 15), fill="#51333b")
    draw.line((4, 17, 16, 17), fill="#80624e")
    draw.line((10, 8, 13, 11, 10, 14, 7, 11, 10, 8), fill="#ffe2aa" if rising else "#edb879")
    draw.point((10, 11), fill="#fff5cd")
    draw.line((3, 9, 3, 11), fill="#fbd998")
    draw.line((17, 9, 17, 11), fill="#edb574")
    return image


def make_tiles():
    footing = tile_image()
    foundation(ImageDraw.Draw(footing), highlight=True)
    tiles = [route_art(mask, active) for active in (False, True) for mask in range(1, 16)]
    tiles.extend((
        footing, entrance_art(True), entrance_art(False), chamber(rising=True),
        chamber(), chamber(round_room=True), boss_art(True), boss_art(False),
    ))
    assert len(tiles) == TILE_COUNT
    atlas = Image.new("RGBA", (TILE_SIZE * ART_SCALE * TILE_COUNT, TILE_HEIGHT * ART_SCALE))
    for index, tile in enumerate(tiles):
        # 右端まで走査させ、描画時に見えない低アルファの画素で字送りを固定する。
        tile.putpixel((tile.width - 1, tile.height - 1), (0, 0, 0, 1))
        atlas.paste(tile, (index * tile.width, 0))
    return atlas


def bitmap(texture, height, ascent, first, count, columns=None):
    columns = columns or count
    chars = [chr(first + index) if index < count else "\0"
             for index in range(math.ceil(count / columns) * columns)]
    return {"type": "bitmap", "file": f"astralrecord:font/{Path(texture).name}",
            "height": height, "ascent": ascent,
            "chars": ["".join(chars[index:index + columns]) for index in range(0, len(chars), columns)]}


def png_bytes(image):
    buffer = io.BytesIO()
    image.save(buffer, format="PNG", optimize=True)
    return buffer.getvalue()


def make_assets():
    inscription = intro_inscription()
    columns = 4
    rows = math.ceil((FRAMES + 1) / columns)
    boards = Image.new("RGBA", (WIDTH * ART_SCALE * columns, HEIGHT * ART_SCALE * rows))
    for frame in range(FRAMES + 1):
        board = board_art(frame, inscription)
        boards.paste(board, (frame % columns * board.width, frame // columns * board.height))
    providers = [bitmap(BOARD, HEIGHT, ASCENT, BOARD_BASE, FRAMES + 1, columns)]
    providers.extend(bitmap(TILES, TILE_HEIGHT, ASCENT - (TILE_TOP + STRIDE * row),
                            TILE_BASE + TILE_COUNT * row, TILE_COUNT) for row in range(ROWS))
    providers.append({"type": "space",
                      "advances": {chr(SPACE_CENTER + value): value for value in range(-WIDTH, WIDTH + 1) if value}})
    font = json.dumps({"providers": providers}, indent=2) + "\n"
    return {FONT: font.encode("utf-8"), BOARD: png_bytes(boards), TILES: png_bytes(make_tiles())}


def load_glyphs(read_asset):
    """配布フォントの定義とテクスチャを使い、字送りと盤面内の位置を求める。"""
    content = json.loads(read_asset(FONT))
    glyphs = {}
    for provider in content["providers"]:
        if provider["type"] == "space":
            glyphs.update({char: (int(advance), 0, None) for char, advance in provider["advances"].items()})
            continue
        filename = provider["file"].removeprefix("astralrecord:")
        with Image.open(io.BytesIO(read_asset(f"assets/astralrecord/textures/{filename}"))) as loaded:
            atlas = loaded.convert("RGBA")
        rows = provider["chars"]
        columns = len(rows[0])
        width, height = atlas.width // columns, atlas.height // len(rows)
        if (provider["ascent"] > provider["height"] or provider["height"] <= 0
                or height != provider["height"] * ART_SCALE
                or atlas.width % columns or atlas.height % len(rows)
                or any(len(line) != columns for line in rows)):
            raise ValueError(f"配布フォントのビットマップ寸法が不正です: {filename}")
        for row, chars in enumerate(rows):
            for column, char in enumerate(chars):
                if char == "\0":
                    continue
                x, y = column * width, row * height
                image = atlas.crop((x, y, x + width, y + height))
                ink = image.getchannel("A").getbbox()
                advance = math.floor((ink[2] if ink else 0) * provider["height"] / height + 0.5) + 1
                expected_advance = (WIDTH if filename == f"font/{Path(BOARD).name}" else TILE_SIZE) + 1
                if advance != expected_advance:
                    raise ValueError(f"配布フォントの字送りが不正です: {filename}: U+{ord(char):04X}")
                # テキストのフラグメント処理で落ちる低アルファの字送り用ピクセルを除く。
                image.putalpha(image.getchannel("A").point(lambda alpha: alpha if alpha >= 26 else 0))
                # 字送りと ascent のための透明な余白は、画面上の描画範囲から外す。
                visible = image.getchannel("A").getbbox()
                sprite = image.crop((0, 0, visible[2], visible[3])) if visible else None
                glyphs[char] = (advance, ASCENT - provider["ascent"], sprite)
    return glyphs


def render_line(text, glyphs):
    image = Image.new("RGBA", (WIDTH * ART_SCALE, HEIGHT * ART_SCALE))
    cursor = 0
    for char in text:
        advance, y, sprite = glyphs[char]
        if sprite is not None:
            if not (0 <= cursor * ART_SCALE <= image.width - sprite.width
                    and 0 <= y * ART_SCALE <= image.height - sprite.height):
                raise ValueError(f"盤面外の字形です: ({cursor}, {y})")
            image.alpha_composite(sprite, (cursor * ART_SCALE, y * ART_SCALE))
        cursor += advance
    if cursor != WIDTH:
        raise ValueError(f"中央寄せに必要な字送りは {WIDTH} です。描画した字送り: {cursor}")
    return image


def save_preview(read_asset, text_lines, output, scale):
    glyphs = load_glyphs(read_asset)
    frames = [render_line(line, glyphs) for line in text_lines]
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.suffix.lower() == ".gif":
        background = (28, 35, 40, 255)
        gif_frames = []
        for frame in frames:
            image = Image.new("RGBA", frame.size, background)
            image.alpha_composite(frame)
            gif_frames.append(image.convert("RGB").resize((WIDTH * scale, HEIGHT * scale), Image.Resampling.NEAREST))
        durations = [100] * len(frames)
        durations[0], durations[-1] = 350, 600
        gif_frames[0].save(output, save_all=True, append_images=gif_frames[1:], duration=durations, loop=0)
    else:
        columns = min(4, len(frames))
        rows = (len(frames) + columns - 1) // columns
        sheet_width = columns * WIDTH + (columns - 1) * 3
        sheet_height = rows * HEIGHT + (rows - 1) * 3
        sheet = Image.new("RGBA", (sheet_width * ART_SCALE, sheet_height * ART_SCALE))
        for index, image in enumerate(frames):
            sheet.paste(image, (index % columns * (WIDTH + 3) * ART_SCALE,
                                index // columns * (HEIGHT + 3) * ART_SCALE))
        sheet.resize((sheet_width * scale, sheet_height * scale), Image.Resampling.NEAREST).save(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="アセットを再生成した結果と比較します")
    parser.add_argument("--glyphs", type=Path, help="プラグインで作成したフレームのUTF-8 JSON文字列配列")
    parser.add_argument("--preview", type=Path, help="PNG または GIF の描画先")
    parser.add_argument("--pack", type=Path, help="プレビューに使う配布版 Java リソースパック ZIP")
    parser.add_argument("--scale", type=int, default=4, help="画素の表示倍率（既定はJava版タイトルの4）")
    args = parser.parse_args()
    if args.scale < 1:
        parser.error("--scale は正の整数を指定してください")

    assets = make_assets()
    load_glyphs(assets.__getitem__)
    for name, data in assets.items():
        path = ROOT / name
        if args.check:
            actual = path.read_bytes() if path.is_file() else None
            if actual is not None and name.endswith(".json"):
                actual = actual.replace(b"\r\n", b"\n")
            if actual != data:
                parser.exit(1, f"再生成結果と一致しません: {name}\n")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    if args.preview:
        lines = json.loads(args.glyphs.read_text(encoding="utf-8-sig")) if args.glyphs else [chr(BOARD_BASE) + chr(SPACE_CENTER - 1)]
        if not isinstance(lines, list) or not lines or not all(isinstance(line, str) for line in lines):
            parser.error("--glyphs は空でない JSON 文字列配列を指定してください")
        if args.pack:
            with ZipFile(args.pack) as archive:
                save_preview(archive.read, lines, args.preview, args.scale)
        else:
            save_preview(lambda name: (ROOT / name).read_bytes(), lines, args.preview, args.scale)


if __name__ == "__main__":
    main()
