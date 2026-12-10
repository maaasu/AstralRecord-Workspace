#!/usr/bin/env python3
"""Java版挑戦開始の石造札と、同じタイトル内に収める地図フォントを生成します。"""
import argparse
import io
import json
import math
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
FONT_ROOT = "assets/astralrecord/font/"
TEXTURE_ROOT = "assets/astralrecord/textures/"
ENTRY_FONT, MAP_FONT, NAME_FONT = "challenge_entry", "challenge_entry_map", "challenge_countdown_name"
ATLAS_PATH = TEXTURE_ROOT + "font/challenge_entry.png"
WIDTH, HEIGHT, COLUMNS = 288, 128, 3
# Javaのフォントテクスチャは256×256のページに字形を載せる。表示寸法は変更せずに原寸を収める。
GLYPH_PAGE_SIZE = 256
CELL_SIZE = (WIDTH * 3 // 4, HEIGHT * 3 // 4)
DUNGEON_BASE, BOSS_BASE = 0xEC00, 0xEC10
# ChallengeCountdownPresentation と同じ字送りと文字番号。
LEFT, RIGHT, STANDALONE = "\uec30", "\uec31", "\uec32"
ADVANCES = {LEFT: -64, RIGHT: 8.75, STANDALONE: -1}
# 元の地図は72×48。タイトル倍率4では縮尺3/4の地図を216×144で描く。
MAP_SCALE, MAP_ASCENT = .75, 7

DIGITS = (
    ("01110", "11011", "11011", "11011", "11011", "11011", "01110"),
    ("00110", "01110", "00110", "00110", "00110", "00110", "01111"),
    ("01110", "11011", "00011", "00110", "01100", "11000", "11111"),
    ("11110", "00011", "00011", "01110", "00011", "00011", "11110"),
    ("00011", "00111", "01111", "11011", "11111", "00011", "00011"),
    ("11111", "11000", "11000", "11110", "00011", "11011", "01110"),
    ("01110", "11000", "11000", "11110", "11011", "11011", "01110"),
    ("11111", "00011", "00110", "00110", "01100", "01100", "11000"),
    ("01110", "11011", "11011", "01110", "11011", "11011", "01110"),
    ("01110", "11011", "11011", "01111", "00011", "00011", "01110"),
)


def assets_json(name):
    return json.loads((ROOT / FONT_ROOT / f"{name}.json").read_text(encoding="utf-8"))


START_LETTERS = {
    "A": ("01110", "11011", "11011", "11111", "11011", "11011", "11011"),
    "E": ("11111", "11000", "11000", "11110", "11000", "11000", "11111"),
    "G": ("01111", "11000", "11000", "11011", "11011", "11011", "01111"),
    "N": ("11001", "11001", "11101", "11101", "11011", "11011", "11001"),
    "R": ("11110", "11011", "11011", "11110", "11100", "11010", "11001"),
    "T": ("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
}


def start_word(draw, boss):
    word = "ENGAGE" if boss else "ENTER"
    scale = 3
    x = (WIDTH - (len(word) * 6 - 1) * scale) // 2
    color = "#ffe1a6" if boss else "#e2f4cc"
    for char in word:
        for y, row in enumerate(START_LETTERS[char]):
            for column, on in enumerate(row):
                if on == "1":
                    left, top = x + column * scale, 54 + y * scale
                    draw.rectangle((left, top, left + scale - 1, top + scale - 1), fill=color)
        x += 6 * scale


def diamond(x, y, w, h):
    return [(x, y - h), (x + w, y), (x, y + h), (x - w, y)]


def panel(draw, bottom):
    outline = [(13, 0), (274, 0), (280, 6), (283, 6), (287, 12),
               (287, bottom - 12), (280, bottom - 6), (274, bottom),
               (13, bottom), (6, bottom - 6), (0, bottom - 12), (0, 12), (4, 6), (7, 6)]
    draw.polygon(outline, fill=(36, 30, 35, 244))
    draw.line(outline + [outline[0]], fill="#573d34", width=2)
    draw.line((7, 6, 13, 1, 274, 1, 279, 6), fill="#bc8a62")
    draw.line((9, bottom - 7, 17, bottom - 3, 270, bottom - 3, 279, bottom - 7), fill="#754d3d")
    draw.line((16, bottom - 1, 272, bottom - 1), fill="#201d25")
    for x in (13, 274):
        for y in (8, bottom - 8):
            draw.rectangle((x - 2, y - 2, x + 2, y + 2), fill="#936446")
            draw.point((x - 1, y - 1), fill="#efc795")


def masonry(draw, top, bottom, lit, boss):
    tones = ("#51464a", "#62514e", "#55494d", "#473e45")
    for side in (-1, 1):
        center = 144 + side * 88
        for row, y in enumerate(range(top, bottom, 9)):
            for block in range(3):
                x = center - 32 + 18 * block + (8 if row % 2 == 0 else 0)
                draw.rectangle((x, y, x + 16, min(y + 7, bottom)), fill=tones[(row + block) % len(tones)])
                draw.line((x + 1, y, x + 12, y), fill="#78665d")
                if (row + block) % 3 == 0 and y + 5 <= bottom:
                    draw.line((x + 9, y + 2, x + 11, y + 2, x + 11, y + 5), fill="#332c34")
        color = ("#f2b375" if boss else "#85c6ac") if lit else "#8c674f"
        x = 144 + side * 46
        draw.line((x + 16 * side, top - 3, x + 8 * side, top - 3, x, top + 5), fill=color)
        draw.line((x, bottom - 7, x + 8 * side, bottom + 1, x + 16 * side, bottom + 1), fill="#947258")


def seal(draw, x, y, lit, boss, start):
    glow = "#ffc874" if boss else "#95e6bd"
    bronze, bevel = ("#ba6b47", "#e09c63") if boss else ("#756450", "#bd9a6e")
    if lit:
        draw.polygon(diamond(x, y, 25, 18), fill="#583932" if boss else "#32473f")
    if boss:
        shape = [(x - 16, y - 11), (x - 9, y - 5), (x, y - 13), (x + 9, y - 5), (x + 16, y - 11),
                 (x + 13, y + 6), (x + 7, y + 11), (x - 7, y + 11), (x - 13, y + 6)]
        draw.polygon(shape, fill="#3e2830", outline=bronze)
        draw.line(shape[:5], fill=bevel, width=2)
        draw.line((x - 12, y + 4, x - 8, y + 8, x + 8, y + 8, x + 12, y + 4), fill=bronze)
        draw.line((x - 9, y, x - 4, y + 2), fill=glow if lit else "#b27457", width=2)
        draw.line((x + 9, y, x + 4, y + 2), fill=glow if lit else "#b27457", width=2)
    else:
        shape = diamond(x, y, 19, 13)
        draw.polygon(shape, fill="#282b31", outline=bronze)
        draw.line(shape[:3], fill=bevel, width=2)
        if lit:
            draw.polygon(diamond(x, y, 13, 9), fill="#3e6656")
        if start:
            draw.line((x - 6, y, x - 1, y + 5, x + 8, y - 5), fill=glow, width=3)
        else:
            draw.line(diamond(x, y, 7, 8) + [(x, y - 8)], fill=glow if lit else "#a58a65", width=2)
    if lit:
        for dx, dy in ((-22, -8), (22, 5), (0, -16), (0, 14)):
            draw.point((x + dx, y + dy), fill=glow)


def number(draw, seconds, top, scale, boss):
    value = str(seconds)
    left = (WIDTH - (len(value) * 6 - 1) * scale) // 2
    late = seconds <= 3
    front = ("#ffdf99" if boss else "#d9f9cc") if late else "#fff1d9"
    edge = ("#ffefbc" if boss else "#f4ffdb") if late else "#fff9ee"
    side = ("#af6446" if boss else "#688569") if late else "#a68b71"
    cells = [(left + (index * 6 + col) * scale, top + row * scale)
             for index, digit in enumerate(value)
             for row, pattern in enumerate(DIGITS[int(digit)])
             for col, on in enumerate(pattern) if on == "1"]
    for x, y in cells:
        draw.rectangle((x + 1, y + 2, x + scale, y + scale + 1), fill="#231d25")
        draw.rectangle((x, y + 1, x + scale - 1, y + scale), fill=side)
    occupied = set(cells)
    for x, y in cells:
        draw.rectangle((x, y, x + scale - 1, y + scale - 1), fill=front)
        if (x, y - scale) not in occupied:
            draw.line((x, y, x + scale - 1, y), fill=edge)


def plaque(seconds, boss):
    image = Image.new("RGBA", (WIDTH, HEIGHT))
    draw = ImageDraw.Draw(image)
    compact = not boss and seconds > 0
    lit = seconds <= 3
    panel(draw, 63 if compact else 119)
    if compact:
        masonry(draw, 7, 32, lit, False)
        seal(draw, 53, 19, lit, False, False)
        seal(draw, 235, 19, lit, False, False)
        number(draw, seconds, 5, 4, False)
        draw.rectangle((4, 36, 283, 54), fill="#211d26")
        draw.line((7, 35, 280, 35), fill="#8b644a" if lit else "#5f4a41")
        draw.line((8, 55, 279, 55), fill="#50413a")
    else:
        draw.rectangle((4, 7, 283, 26), fill="#211d26")
        draw.line((7, 27, 280, 27), fill="#8c6450")
        masonry(draw, 42, 92, lit, boss)
        seal(draw, 55, 64, lit, boss, seconds == 0)
        seal(draw, 233, 64, lit, boss, seconds == 0)
        if seconds:
            number(draw, seconds, 39, 7, boss)
        else:
            start_word(draw, boss)
        draw.line((112, 104, 132, 104, 137, 108, 150, 108, 155, 104, 175, 104), fill="#8d664e")
        draw.polygon(diamond(143, 104, 4, 3), fill="#efb379" if lit else "#9b735a")
    return image


def bitmap(chars, ascent):
    padded = chars + "\0" * (-len(chars) % COLUMNS)
    return {"type": "bitmap", "file": "astralrecord:font/challenge_entry.png", "height": 32, "ascent": ascent,
            "chars": [padded[i:i + COLUMNS] for i in range(0, len(padded), COLUMNS)]}


def glyph_cell_size(image_size, rows, label):
    columns = len(rows[0])
    width, height = image_size
    if width % columns or height % len(rows) or any(len(row) != columns for row in rows):
        raise ValueError(f"字形グリッドと画像の寸法が一致しません: {label}")
    cell = width // columns, height // len(rows)
    if not all(0 < size <= GLYPH_PAGE_SIZE for size in cell):
        raise ValueError(f"フォントテクスチャのページに収まらない字形です: {label} {cell}")
    return cell


def font_assets():
    frames = [(boss, seconds) for boss in (False, True) for seconds in range(11)]
    cell_width, cell_height = CELL_SIZE
    atlas = Image.new("RGBA", (COLUMNS * cell_width, math.ceil(len(frames) / COLUMNS) * cell_height))
    top, center = "", ""
    for index, (boss, seconds) in enumerate(frames):
        char = chr((BOSS_BASE if boss else DUNGEON_BASE) + seconds)
        combined = not boss and seconds > 0
        top += char if combined else "\0"
        center += "\0" if combined else char
        sprite = plaque(seconds, boss).resize(CELL_SIZE, Image.Resampling.BOX)
        atlas.paste(sprite, ((index % COLUMNS) * cell_width, (index // COLUMNS) * cell_height))
    badge = [bitmap(top, 24), bitmap(center, 17), {"type": "space", "advances": ADVANCES}]
    for provider in badge[:2]:
        glyph_cell_size(atlas.size, provider["chars"], ATLAS_PATH)

    # 既存の地図を同じコードポイントと画像で引き、配置倍率と基準線だけを調整する。
    map_providers = assets_json("dungeon_generation")["providers"]
    source_ascent = map_providers[0]["ascent"]
    for provider in map_providers:
        if provider["type"] == "space":
            provider["advances"] = {char: value * MAP_SCALE for char, value in provider["advances"].items()}
        else:
            provider["ascent"] = MAP_ASCENT - round((source_ascent - provider["ascent"]) * MAP_SCALE)
            provider["height"] = round(provider["height"] * MAP_SCALE)
    # 地図と挑戦名は既存画像を参照するので、再生成時にも参照先のセル寸法を検査する。
    for providers in (map_providers, assets_json(NAME_FONT)["providers"]):
        for provider in providers:
            if provider["type"] == "bitmap":
                texture = provider["file"].split(":", 1)[1]
                with Image.open(ROOT / TEXTURE_ROOT / texture) as image:
                    glyph_cell_size(image.size, provider["chars"], texture)
    content = io.BytesIO()
    atlas.save(content, format="PNG", optimize=True)
    return {
        FONT_ROOT + ENTRY_FONT + ".json": (json.dumps({"providers": badge}, indent=2) + "\n").encode(),
        FONT_ROOT + MAP_FONT + ".json": (json.dumps({"providers": map_providers}, indent=2) + "\n").encode(),
        ATLAS_PATH: content.getvalue(),
    }


def load_font(read, name, used):
    """配布PNGのアルファから実際の字送りを取り出します。"""
    result = {}
    for provider in json.loads(read(FONT_ROOT + name + ".json"))["providers"]:
        if provider["type"] == "space":
            result.update({char: (advance, 0, 0, None) for char, advance in provider["advances"].items()
                           if char in used})
            continue
        if provider["height"] < provider["ascent"]:
            raise ValueError(f"不正なascent: {name}")
        rows = provider["chars"]
        if not used.intersection("".join(rows)):
            continue
        texture = provider["file"].split(":", 1)[1]
        with Image.open(io.BytesIO(read(TEXTURE_ROOT + texture))) as raw:
            image = raw.convert("RGBA")
        width, height = glyph_cell_size(image.size, rows, texture)
        scale = provider["height"] / height
        for y, line in enumerate(rows):
            for x, char in enumerate(line):
                if char not in used:
                    continue
                glyph = image.crop((x * width, y * height, (x + 1) * width, (y + 1) * height))
                alpha = glyph.getchannel("A")
                advance = math.floor((alpha.getbbox() or (0, 0, 0, 0))[2] * scale + .5) + 1
                glyph.putalpha(alpha.point(lambda value: value if value >= 26 else 0))
                result[char] = (advance, 7 - provider["ascent"], scale, glyph)
    return result


def draw_line(image, components, fonts, scale, offset_y):
    ink = [(fonts[font][char], color) for font, text, color in components for char in text]
    length = math.ceil(sum(advance for (advance, _, _, _), _ in ink))
    x = image.width // 2 - (length // 2) * scale
    for (advance, top, glyph_scale, glyph), color in ink:
        if glyph is not None and glyph.getbbox():
            if color:
                tinted = Image.new("RGBA", glyph.size, color)
                tinted.putalpha(glyph.getchannel("A"))
                glyph = tinted
            size = (round(glyph.width * glyph_scale * scale), round(glyph.height * glyph_scale * scale))
            sprite = glyph.resize(size, Image.Resampling.NEAREST)
            y = image.height // 2 + round((offset_y + top) * scale)
            box = sprite.getbbox()
            if not (0 <= round(x) + box[0] <= round(x) + box[2] <= image.width
                    and 0 <= y + box[1] <= y + box[3] <= image.height):
                raise ValueError("タイトルの字形がGUIからはみ出します")
            image.alpha_composite(sprite, (round(x), y))
        x += advance * scale
    return length


def preview(read, frames, output):
    used = {}
    for title, name in frames:
        for font, text, _ in title + name:
            used.setdefault(font, set()).update(text)
    fonts = {name: load_font(read, name, chars) for name, chars in used.items()}
    images = []
    for title, name in frames:
        image = Image.new("RGBA", (320, 240), "#23272c")
        if draw_line(image, title, fonts, 4, -10) != 72:
            raise ValueError("主行の幅が72論理pxと一致しません")
        draw_line(image, name, fonts, 2, 5)
        images.append(image)
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.suffix.lower() == ".gif":
        images[0].save(output, save_all=True, append_images=images[1:], duration=1000, loop=0)
    else:
        columns = min(4, len(images))
        sheet = Image.new("RGBA", (320 * columns, 240 * math.ceil(len(images) / columns)), "#101215")
        for index, image in enumerate(images):
            sheet.paste(image, (320 * (index % columns), 240 * (index // columns)))
        sheet.save(output)


def preview_frames(boss, name, glyphs, wanted):
    for seconds in wanted:
        char = chr((BOSS_BASE if boss else DUNGEON_BASE) + seconds)
        if not boss and seconds and glyphs:
            # DungeonService と同じく10〜4秒は構築中、3秒から完成図を保持する。
            index = (10 - seconds) * 8 // 6 if seconds >= 4 else 11
            title = [(ENTRY_FONT, char + LEFT, None), (MAP_FONT, glyphs[index + 1], None),
                     (ENTRY_FONT, RIGHT, None)]
        else:
            title = [(ENTRY_FONT, char + STANDALONE, None)]
        yield title, [(NAME_FONT, name, "#f3c970" if boss else "#71e1da")]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="配布ファイルと再生成結果を比較します")
    parser.add_argument("--preview", type=Path, help="確認用のPNGまたはGIFの書き出し先")
    parser.add_argument("--pack", type=Path, help="プレビューに使うJava配布ZIP")
    parser.add_argument("--glyphs", type=Path, help="導入と地図12枚を順に記録したUTF-8 JSON文字列配列")
    parser.add_argument("--boss", action="store_true", help="ボス戦の表示を描画します")
    parser.add_argument("--name", default="古代坑道", help="副行の挑戦名")
    parser.add_argument("--seconds", type=int, choices=range(11), nargs="+", default=list(range(10, -1, -1)),
                        help="プレビューする秒")
    args = parser.parse_args()
    for filename, data in font_assets().items():
        path = ROOT / filename
        if args.check:
            actual = path.read_bytes() if path.is_file() else None
            if filename.endswith(".json") and actual is not None:
                actual = actual.replace(b"\r\n", b"\n")
            if actual != data:
                parser.exit(1, f"再生成結果と一致しません: {filename}\n")
        else:
            path.write_bytes(data)
    if args.preview:
        glyphs = json.loads(args.glyphs.read_text(encoding="utf-8-sig")) if args.glyphs else None
        frames = list(preview_frames(args.boss, args.name, glyphs, args.seconds))
        if args.pack:
            with ZipFile(args.pack) as archive:
                preview(archive.read, frames, args.preview)
        else:
            preview(lambda name: (ROOT / name).read_bytes(), frames, args.preview)


if __name__ == "__main__":
    main()
