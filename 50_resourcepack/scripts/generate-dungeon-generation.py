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


def phase_labels():
    font = json.loads((ROOT / "assets/astralrecord/font/quest_hud_pixel_text.json").read_text(encoding="utf-8"))
    font_map = next(provider for provider in font["providers"] if provider.get("file", "").endswith("quest_hud_pixel_text.png"))
    with Image.open(ROOT / "assets/astralrecord/textures/font/quest_hud_pixel_text.png") as source:
        atlas = source.convert("RGBA").getchannel("A")
    rows = font_map["chars"]
    cell_width, cell_height = atlas.width // len(rows[0]), atlas.height // len(rows)
    positions = {char: (x, y) for y, line in enumerate(rows) for x, char in enumerate(line) if char != "\0"}
    labels = []
    for label, color in (("地形生成", "#c8e8df"), ("区画接続", "#c8e8df"), ("構造確定", "#f1e8c6")):
        image = Image.new("RGBA", ((cell_width + 1) * len(label) - 1, cell_height))
        for index, char in enumerate(label):
            x, y = positions[char]
            mask = atlas.crop((x * cell_width, y * cell_height, (x + 1) * cell_width, (y + 1) * cell_height))
            image.paste(color, (index * (cell_width + 1), 0, index * (cell_width + 1) + cell_width, cell_height), mask)
        labels.append(image)
    return labels


def board_art(frame, labels):
    image = Image.new("RGBA", (WIDTH, HEIGHT))
    draw = ImageDraw.Draw(image)
    draw.polygon([(2, 0), (69, 0), (71, 2), (71, 45), (69, 47), (2, 47), (0, 45), (0, 2)],
                 fill=(30, 56, 70, 241))
    draw.polygon([(2, 1), (69, 1), (70, 2), (70, 45), (68, 46), (3, 46), (1, 44), (1, 3)],
                 fill=(11, 22, 36, 232))
    draw.rectangle((3, 8, 68, 42), fill=(15, 31, 47, 229))
    draw.line((4, 7, 67, 7), fill=(47, 82, 95, 225))
    draw.line((4, 42, 67, 42), fill=(39, 68, 80, 220))

    for x in (16, 28, 40, 52, 64):
        draw.line((x, 8, x, 41), fill=(24, 45, 59, 210))
    for y in (15, 27, 39):
        draw.line((4, y, 67, y), fill=(24, 45, 59, 210))
    for y in range(11, 43, 4):
        for x in range(8, 68, 4):
            draw.point((x, y), fill=(36, 61, 73, 222))

    draw.line((4, 4, 15, 4), fill="#719a9f")
    draw.line((56, 4, 67, 4), fill="#426777")
    draw.point((17, 4), fill="#a6d6cd")
    draw.point((54, 4), fill="#688b94")
    draw.line((2, 10, 2, 15), fill="#7dadad")
    draw.line((69, 35, 69, 40), fill="#648c96")
    draw.line((4, 41, 4, 39), fill="#517a85")
    draw.line((67, 8, 67, 10), fill="#517a85")
    draw.point((5, 44), fill="#678b96")
    draw.point((66, 44), fill="#678b96")
    for index in range(FRAMES):
        x = 7 + index * 5
        color = "#31505e"
        if index < frame:
            color = "#69c6b2"
        if index == frame - 1:
            color = "#e7dcb1" if frame == FRAMES else "#c1f0d7"
        draw.line((x, 44, x + 2, 44), fill=color)

    if frame == 0:
        intro_art(draw)
    elif frame < FRAMES:
        x = 7 + (frame - 1) * 5
        draw.line((x - 1, 8, x - 1, 41), fill=(29, 66, 75, 217))
        draw.line((x, 8, x, 41), fill=(43, 99, 100, 217))
        draw.point((x, 7), fill="#b7ece1")
        draw.point((x, 42), fill="#82c7bd")
    else:
        draw.line((4, 4, 15, 4), fill="#a7d9cd")
        draw.line((56, 4, 67, 4), fill="#a7d9cd")

    image = image.resize((WIDTH * ART_SCALE, HEIGHT * ART_SCALE), Image.Resampling.NEAREST)
    label = labels[2 if frame == FRAMES else 1 if frame > 4 else 0]
    image.alpha_composite(label, ((image.width - label.width) // 2, 4))
    return image


def intro_art(draw):
    for x, y, side in ((21, 14, 1), (50, 14, -1), (21, 34, 1), (50, 34, -1)):
        draw.line((x, y, x + 4 * side, y), fill="#719e9d")
        draw.point((x, y + (1 if y == 14 else -1)), fill="#94ccc4")
    draw.line((16, 24, 55, 24), fill="#365763")
    draw.point((18, 24), fill="#8ac9bf")
    draw.point((53, 24), fill="#8ac9bf")
    for x, y, colors in (
        (29, 23, ("#658e97", "#355564", "#28434f")),
        (42, 24, ("#6c9e9b", "#416f74", "#2d515e")),
        (35, 18, ("#bde8d3", "#5ea99c", "#3b777b")),
    ):
        draw.polygon([(x - 5, y), (x, y + 3), (x, y + 9), (x - 5, y + 6)], fill=colors[1])
        draw.polygon([(x + 5, y), (x, y + 3), (x, y + 9), (x + 5, y + 6)], fill=colors[2])
        draw.polygon([(x - 5, y), (x, y - 3), (x + 5, y), (x, y + 3)], fill=colors[0])
        draw.line((x - 3, y, x, y - 2), fill="#d4ede0")
    draw.point((35, 12), fill="#c1eddd")
    draw.point((35, 36), fill="#8bbdb8")


def tile_image():
    return Image.new("RGBA", (TILE_SIZE * ART_SCALE, TILE_HEIGHT * ART_SCALE))


def route_art(mask, active):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    endpoints = [(10, 0), (20, 10), (10, 20), (0, 10)]
    edges = [point for index, point in enumerate(endpoints) if mask & (1 << index)]
    for x, y in edges:
        draw.line((10, 12, x, min(20, y + 2)), fill="#101e2e", width=7)
    for x, y in edges:
        draw.line((10, 10, x, y), fill="#447478" if active else "#25464e", width=5)
    for x, y in edges:
        draw.line((10, 11, x, min(20, y + 1)), fill="#74b4a8" if active else "#396b70", width=3)
        draw.line((10, 9, x, max(0, y - 1)), fill="#b5e7ca" if active else "#69a6a1", width=2)
    draw.point((10, 9), fill="#e1f5d7" if active else "#82bcb1")
    return image


def foundation(draw, round_room=False, highlight=False):
    rim = "#dbecce" if highlight else "#aabeb5"
    if round_room:
        draw.ellipse((2, 8, 18, 20), fill="#233d4b")
        draw.ellipse((2, 6, 18, 17), fill=rim)
        draw.ellipse((4, 8, 16, 15), fill="#4b7474")
        draw.arc((2, 6, 18, 17), 194, 291, fill="#f0efcf")
    else:
        draw.polygon([(2, 10), (10, 6), (18, 10), (18, 15), (10, 20), (2, 15)], fill="#203847")
        draw.polygon([(2, 10), (10, 5), (18, 10), (10, 15)], fill=rim)
        draw.polygon([(4, 10), (10, 7), (16, 10), (10, 13)], fill="#4b7474")
        draw.line((2, 10, 10, 15, 18, 10), fill="#6d9391")
        draw.line((3, 9, 10, 5), fill="#f3f0ca")


def chamber(round_room=False, rising=False):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, round_room, rising)
    light, mid, dark = "#ebefd4", "#97b8af", "#577e81"
    if round_room:
        draw.arc((2, 4, 18, 15), 180, 359, fill=light, width=2)
        draw.arc((2, 4, 18, 15), 0, 179, fill=mid, width=2)
        draw.arc((3, 6, 17, 18), 2, 178, fill=dark, width=2)
        draw.line((2, 10, 2, 13), fill=mid)
        draw.line((18, 10, 18, 13), fill=dark)
        draw.line((6, 15, 6, 17), fill="#bdd2c0")
        draw.line((14, 15, 14, 17), fill="#bdd2c0")
    else:
        draw.polygon([(2, 8), (10, 13), (10, 18), (2, 13)], fill="#739b98")
        draw.polygon([(18, 8), (10, 13), (10, 18), (18, 13)], fill=dark)
        draw.polygon([(2, 8), (10, 3), (18, 8), (10, 13)], fill=mid)
        draw.polygon([(5, 8), (10, 5), (15, 8), (10, 11)], fill="#365766")
        draw.line((2, 8, 10, 3, 18, 8), fill=light)
        draw.line((10, 13, 10, 18), fill="#779593")
        draw.line((4, 11, 7, 13), fill="#c1ceba")
        draw.line((13, 14, 16, 12), fill="#7ba4a0")
    if rising:
        draw.line((6, 2, 10, 0, 14, 2), fill="#e0f8dc")
        draw.point((10, 4), fill="#e0f8dc")
    return image


def entrance_art(rising):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, highlight=rising)
    draw.polygon([(3, 8), (6, 3), (12, 1), (16, 3), (18, 8), (18, 14), (15, 17), (3, 15)],
                 fill="#294957")
    draw.polygon([(5, 14), (5, 7), (8, 4), (12, 4), (15, 7), (15, 14), (10, 16)], fill="#397e81")
    draw.polygon([(7, 13), (7, 8), (9, 6), (12, 6), (13, 8), (13, 13), (10, 15)],
                 fill="#74ddbc" if rising else "#4bae9f")
    draw.line((5, 13, 5, 7, 8, 3, 12, 3, 15, 7, 15, 13), fill="#adf1ca", width=2)
    draw.line((7, 14, 10, 16, 13, 14), fill="#d6fae0")
    draw.line((10, 8, 10, 12), fill="#def9e4" if rising else "#8be8c0")
    if rising:
        draw.point((3, 3), fill="#def9e4")
        draw.point((17, 3), fill="#def9e4")
    return image


def boss_art(rising):
    image = tile_image()
    draw = ImageDraw.Draw(image)
    foundation(draw, highlight=rising)
    draw.polygon([(3, 13), (10, 9), (17, 13), (17, 16), (10, 20), (3, 16)], fill="#634d40")
    draw.polygon([(3, 13), (10, 9), (17, 13), (10, 17)], fill="#a98054")
    draw.line((5, 13, 10, 16, 15, 13), fill="#e4bd7c")
    draw.polygon([(6, 6), (10, 0), (14, 6), (14, 13), (10, 16), (6, 13)], fill="#ad7650")
    draw.polygon([(6, 6), (10, 0), (10, 16), (6, 13)], fill="#d7a665")
    draw.polygon([(7, 6), (10, 2), (13, 6), (10, 8)], fill="#ffedb3" if rising else "#f5d398")
    draw.line((10, 8, 10, 13), fill="#ffe4ad")
    draw.point((10, 14), fill="#e7b86d")
    if rising:
        draw.point((4, 4), fill="#fff1ce")
        draw.point((16, 4), fill="#fff1ce")
        draw.point((10, 1), fill="#fff1ce")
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
    labels = phase_labels()
    columns = 4
    rows = math.ceil((FRAMES + 1) / columns)
    boards = Image.new("RGBA", (WIDTH * ART_SCALE * columns, HEIGHT * ART_SCALE * rows))
    for frame in range(FRAMES + 1):
        board = board_art(frame, labels)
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
