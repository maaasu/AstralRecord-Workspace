#!/usr/bin/env python3
"""Generate and preview the Java action-ring pixel subtitle font and prompt icons using Pillow."""

import argparse
from io import BytesIO
import json
from pathlib import Path
import re

from PIL import Image, ImageColor


PACK = Path(__file__).resolve().parents[2]
ASSETS = PACK / "assets/astralrecord"
RING = PACK / "sources/action-ring-hud"
SKILLS = PACK.parent / "40_filebase/30.features.skill"
LABEL_FONT = ASSETS / "font/action_ring_label.json"
LABEL_ATLAS = ASSETS / "textures/font/action_ring_label.png"
LABEL_ICONS = ASSETS / "textures/font/action_ring_label_icons.png"
RING_GAP_GUI = 4
LABEL_INK_HEIGHT_GUI = 12
TITLE_Y, TITLE_SCALE = -10, 4
SUBTITLE_Y, SUBTITLE_SCALE = 5, 2
BASE_BITMAP_ASCENT = 7
OPEN_FRAME = "\ue408"
SHOWN_SKILL = "adventurer_lightning_bolt"
PREVIEW_NAME = "ライトニングボルト"
PREVIEW_STATUS = "  \ue4e2 3秒"
PREVIEW_CONFIRMED = "  \ue4e0 左クリックで発動"
ICON_CHARS = "\ue4e0\ue4e1\ue4e2\ue4e3"

# Crisp 12x12 pixel icons matching the action ring's dark-fantasy gold/emerald palette.
ICON_PALETTE = {
    ".": (0, 0, 0, 0),
    "#": ImageColor.getcolor("#181311", "RGBA"),  # dark outline
    "w": ImageColor.getcolor("#dad4c8", "RGBA"),  # mouse body light
    "s": ImageColor.getcolor("#9a958c", "RGBA"),  # mouse body shadow
    "d": ImageColor.getcolor("#4e4945", "RGBA"),  # divider / unlit button
    "g": ImageColor.getcolor("#54e696", "RGBA"),  # LMB active emerald
    "G": ImageColor.getcolor("#d4ffe8", "RGBA"),  # LMB highlight / click glint
    "a": ImageColor.getcolor("#f0b854", "RGBA"),  # RMB active gold / clock rim
    "A": ImageColor.getcolor("#fff0c0", "RGBA"),  # gold highlight / clock hand
    "b": ImageColor.getcolor("#301d12", "RGBA"),  # dark clock face / medallion interior
    "r": ImageColor.getcolor("#e25664", "RGBA"),  # blocked crimson
    "R": ImageColor.getcolor("#ffa8b0", "RGBA"),  # blocked highlight
}

ICON_ART = (
    # U+E4E0: Left-click mouse icon with bright emerald left button and click spark.
    (
        "G....####...",
        ".G..#GG#d#..",
        "...#GGg#dd#.",
        "...#ggg#dd#.",
        "...#ggg#dd#.",
        "...########.",
        "...#wwwwss#.",
        "...#wwwwss#.",
        "...#wwwwss#.",
        "...#wwwsss#.",
        "....#ssss#..",
        ".....####...",
    ),
    # U+E4E1: Right-click mouse icon with warm gold right button and click spark.
    (
        "...####....A",
        "..#d#AA#..A.",
        ".#dd#aAA#...",
        ".#dd#aaa#...",
        ".#dd#aaa#...",
        ".########...",
        ".#wwwwss#...",
        ".#wwwwss#...",
        ".#wwwwss#...",
        ".#wwwsss#...",
        "..#ssss#....",
        "...####.....",
    ),
    # U+E4E2: Cooldown clock icon matching the ring's gold cooldown badge.
    (
        "....####....",
        "..##aAAa##..",
        ".#aAb##baA#.",
        ".#Ab#AA#bA#.",
        "#ab##A###ba#",
        "#ab##A###ba#",
        "#ab##AAA#ba#",
        "#ab######ba#",
        ".#ab####ba#.",
        ".#aAb##baA#.",
        "..##aaaa##..",
        "....####....",
    ),
    # U+E4E3: Blocked / unavailable badge icon.
    (
        "....####....",
        "..##rRRr##..",
        ".#rRb##bRr#.",
        ".#R#RbbR#r#.",
        "#rbb#RR#bbr#",
        "#rbbb##bbbr#",
        "#rbbb##bbbr#",
        "#rbb#rr#bbr#",
        ".#r#rbbr#r#.",
        ".#rRb##brr#.",
        "..##rrrr##..",
        "....####....",
    ),
)


def load_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def load_image(path):
    with Image.open(path) as image:
        return image.convert("RGBA")


def cells(atlas, rows):
    width, height = atlas.width // len(rows[0]), atlas.height // len(rows)
    for y, row in enumerate(rows):
        for x, char in enumerate(row):
            if char != "\0":
                yield char, (x * width, y * height, (x + 1) * width, (y + 1) * height)


def build_icon_atlas():
    size = LABEL_INK_HEIGHT_GUI
    atlas = Image.new("RGBA", (size * len(ICON_ART), size))
    for index, grid in enumerate(ICON_ART):
        assert len(grid) == size and all(len(row) == size for row in grid)
        for y, row in enumerate(grid):
            for x, token in enumerate(row):
                atlas.putpixel((index * size + x, y), ICON_PALETTE[token])
        # Anchor advance at 7 font units (14 GUI px) with a faint bottom-right marker.
        if atlas.getpixel(((index + 1) * size - 1, size - 1))[3] == 0:
            atlas.putpixel(((index + 1) * size - 1, size - 1), (0, 0, 0, 1))
    return atlas


def label_assets(ring_font):
    # Match the Action Bar's DotGothic16 pixel typeface at native 12x12 binary resolution
    # (height=6 at subtitle scale 2x => 12 GUI px = exact 1:1 pixel ratio, zero blur).
    spaces, source = load_json(ASSETS / "font/profile_hud_class_name.json")["providers"]
    atlas = load_image(ASSETS / "textures/font/profile_hud_class_name.png")
    rows = source["chars"]
    cell_width = atlas.width // len(rows[0])
    cell_height = LABEL_INK_HEIGHT_GUI
    if cell_width != LABEL_INK_HEIGHT_GUI:
        raise ValueError(f"Expected 12px action bar pixel font cells, got {cell_width}px.")

    label = Image.new("RGBA", (cell_width * len(rows[0]), cell_height * len(rows)))
    for char, (x0, y0, x1, _) in cells(atlas, rows):
        # In profile_hud_class_name.png, the 12px ink sits at the top of each 12x39 cell.
        glyph = atlas.crop((x0, y0, x1, y0 + cell_height))
        col = x0 // cell_width
        row_index = y0 // (atlas.height // len(rows))
        label.paste(glyph, (col * cell_width, row_index * cell_height))

    # The 8-slot opening_7 artwork ends at source y=96 (exclusive). Its 96px
    # cell maps to 48 font units. The ring's screen bottom is
    # 4 * (-10 + 7 - 24 + 96 * 48 / 96) = 84 GUI px.
    # The label starts at 2 * (5 + 7 - ascent) = 84 + 4 = 88, so ascent = -32.
    opening = load_image(RING / "opening_7.png")
    ring_bitmap = ring_font["providers"][1]
    bottom = opening.getchannel("A").getbbox()[3]
    ring_bottom = TITLE_SCALE * (TITLE_Y + BASE_BITMAP_ASCENT - ring_bitmap["ascent"]
                                 + bottom * ring_bitmap["height"] / opening.height)
    ascent = SUBTITLE_Y + BASE_BITMAP_ASCENT - (ring_bottom + RING_GAP_GUI) / SUBTITLE_SCALE
    if not ascent.is_integer():
        raise ValueError("リングの下端に合わせたラベルの ascent が整数になりません。")

    font_height = LABEL_INK_HEIGHT_GUI // SUBTITLE_SCALE
    advances = {char: advance // SUBTITLE_SCALE for char, advance in spaces["advances"].items()}
    icons = build_icon_atlas()
    font = {"providers": [
        {"type": "space", "advances": advances},
        {"type": "bitmap", "file": "astralrecord:font/action_ring_label.png",
         "height": font_height, "ascent": int(ascent), "chars": rows},
        {"type": "bitmap", "file": "astralrecord:font/action_ring_label_icons.png",
         "height": font_height, "ascent": int(ascent), "chars": [ICON_CHARS]},
    ]}
    return font, label, icons, ring_bottom


def check_skill_names(font, atlas, icons):
    spaces, source, icon_provider = font["providers"]
    alpha = atlas.getchannel("A")
    supported = set(spaces["advances"])
    supported.update(char for char, box in cells(atlas, source["chars"]) if alpha.crop(box).getbbox())
    icon_alpha = icons.getchannel("A")
    supported.update(char for char, box in cells(icons, icon_provider["chars"]) if icon_alpha.crop(box).getbbox())
    definitions = sorted(SKILLS.rglob("*.yml"))
    if not definitions:
        raise ValueError("スキル定義が見つかりません。")
    missing = {}
    for path in definitions:
        # Filebase stores each name as a double-quoted, single-line scalar.
        match = re.search(r'^name:[ \t]*("(?:[^"\\]|\\.)*")[ \t]*(?:#.*)?$',
                          path.read_text(encoding="utf-8-sig"), re.M)
        if not match:
            raise ValueError(f"スキル名を読み取れません: {path.name}")
        name = re.sub(r"&[0-9a-fk-or]", "", json.loads(match[1]), flags=re.I)
        for char in set(name) - supported:
            missing.setdefault(char, []).append(path.stem)
    fixed_text = (
        "0123456789秒使用不可攻撃で発動左クリック右キャンセル通常未習得のスキル"
        + ICON_CHARS + PREVIEW_NAME + PREVIEW_STATUS + PREVIEW_CONFIRMED
    )
    if absent := set(fixed_text) - supported:
        raise ValueError(f"固定表示に必要な字形がありません: {''.join(sorted(absent))}")
    print(f"スキル名 {len(definitions)} 件を照合しました。")
    for char, names in sorted(missing.items()):
        print(f"未収録 {char} (U+{ord(char):04X}): {', '.join(names)}")


def ring_preview(ring_font):
    catalog = load_json(PACK / "hud-metadata/action-ring-icons.json")
    selected = 4
    sprites = [1, 5, 6, 7, catalog[SHOWN_SKILL], 8, 9, 10]
    overlay_codes = [0xe420 + selected]
    overlay_codes.extend(0xe800 + 256 * slot + sprite for slot, sprite in enumerate(sprites))
    overlay_codes.extend((0xe428 + selected, 0xe470 + selected * 10 + 2, 0xe450 + 18))
    codes = [ord(OPEN_FRAME), *overlay_codes]
    layers = {}
    for bitmap in ring_font["providers"][1:]:
        path = RING / "java" / Path(bitmap["file"]).name
        chars = set("".join(bitmap["chars"]))
        if not any(chr(code) in chars for code in codes):
            continue
        atlas = load_image(path)
        for char, bounds in cells(atlas, bitmap["chars"]):
            if ord(char) in codes:
                layers[ord(char)] = atlas.crop(bounds)

    ring = Image.new("RGBA", layers[ord(OPEN_FRAME)].size)
    for code in codes:
        layer = layers[code]
        # The generator's 1-alpha corner pixel controls advance and leaves the art unchanged.
        layer.putpixel((layer.width - 1, layer.height - 1), (0, 0, 0, 0))
        if code == 0xe800 + 256 * selected + sprites[selected]:
            red, green, blue, alpha = layer.split()
            layer = Image.merge("RGBA", (red.point(lambda x: x * 154 // 255),
                                         green.point(lambda x: x * 158 // 255),
                                         blue.point(lambda x: x * 174 // 255), alpha))
        ring.alpha_composite(layer)
    return ring


def previews(directory, font, atlas, icons, ring_font, ring_bottom):
    spaces, bitmap, icon_bitmap = font["providers"]
    advances = spaces["advances"]
    glyphs = {char: (atlas.crop(box), False) for char, box in cells(atlas, bitmap["chars"])}
    glyphs.update({char: (icons.crop(box), True) for char, box in cells(icons, icon_bitmap["chars"])})

    def layout_segments(segments):
        laid = []
        for word, color in segments:
            for char in word:
                entry = glyphs.get(char)
                if entry:
                    img, full_color = entry
                    alpha = img.getchannel("A")
                    advance = int(alpha.getbbox()[2] * bitmap["height"] / alpha.height + 0.5) + 1
                    laid.append((img, full_color, advance, color))
                else:
                    laid.append((None, False, advances[char], color))
        return laid

    ring = ring_preview(ring_font)
    ring_bitmap = ring_font["providers"][1]
    ring_advance = -ring_font["providers"][0]["advances"]["\ue400"]
    ring_x = -(ring_advance // 2) * TITLE_SCALE
    ring_height = ring_bitmap["height"] * TITLE_SCALE
    ring_y = TITLE_SCALE * (TITLE_Y + BASE_BITMAP_ASCENT - ring_bitmap["ascent"])
    label_y = SUBTITLE_SCALE * (SUBTITLE_Y + BASE_BITMAP_ASCENT - bitmap["ascent"])
    directory.mkdir(parents=True, exist_ok=True)

    cases = (
        ("cooldown", ((PREVIEW_NAME, (85, 255, 255)), (PREVIEW_STATUS, (255, 170, 0)))),
        ("confirmed", ((PREVIEW_NAME, (255, 255, 255)), ("  ", (255, 255, 255)),
                       ("\ue4e0", (255, 255, 255)), (" 左クリックで発動", (85, 255, 85)))),
    )
    for case_name, segments in cases:
        label = layout_segments(segments)
        label_x = -(sum(advance for _, _, advance, _ in label) // 2) * SUBTITLE_SCALE
        for scale in (2, 3):
            ring_layer = Image.new("RGBA", (320 * scale, 272 * scale))
            center_x, center_y = ring_layer.width // 2, ring_layer.height // 2
            ring_layer.alpha_composite(
                ring.resize((ring_height * scale, ring_height * scale), Image.Resampling.NEAREST),
                (center_x + ring_x * scale, center_y + ring_y * scale),
            )
            glyph_layer = Image.new("RGBA", ring_layer.size)
            shadow_layer = Image.new("RGBA", ring_layer.size)
            x, y = center_x + label_x * scale, center_y + label_y * scale
            for img, full_color, advance, color in label:
                if img is not None:
                    height = bitmap["height"] * SUBTITLE_SCALE * scale
                    resized = img.resize((img.width * height // img.height, height), Image.Resampling.NEAREST)
                    alpha = resized.getchannel("A")
                    if full_color:
                        shadow = Image.new("RGBA", resized.size, (0, 0, 0, 255))
                        shadow.putalpha(alpha.point(lambda a: a // 2 if a > 1 else 0))
                        shadow_layer.alpha_composite(shadow, (x + 2 * scale, y + 2 * scale))
                        glyph_layer.alpha_composite(resized, (x, y))
                    else:
                        for layer, tint, offset in ((shadow_layer, tuple(channel // 4 for channel in color), 2 * scale),
                                                    (glyph_layer, color, 0)):
                            glyph = Image.new("RGBA", resized.size, tint)
                            glyph.putalpha(alpha)
                            layer.alpha_composite(glyph, (x + offset, y + offset))
                x += advance * SUBTITLE_SCALE * scale
            ink = glyph_layer.getchannel("A").getbbox()
            assert ink[1] >= center_y + (ring_bottom + RING_GAP_GUI) * scale
            assert ink[3] - ink[1] <= LABEL_INK_HEIGHT_GUI * scale
            assert ring_layer.getchannel("A").getbbox()[3] <= ink[1]
            for background, color in (("grass", "#6f9a3c"), ("dark", "#202020")):
                image = Image.new("RGBA", ring_layer.size, color)
                for layer in (ring_layer, shadow_layer, glyph_layer):
                    image.alpha_composite(layer)
                suffix = "" if case_name == "cooldown" else f"-{case_name}"
                image.convert("RGB").save(directory / f"gui-{scale}-{background}{suffix}.png")
    print(f"プレビュー 8 枚を出力しました: {directory}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--preview", type=Path, metavar="DIRECTORY")
    args = parser.parse_args()
    ring_font = load_json(RING / "java/action_ring_hud.json")
    font, atlas, icons, ring_bottom = label_assets(ring_font)
    atlas_png = BytesIO()
    atlas.save(atlas_png, format="PNG", optimize=True)
    icons_png = BytesIO()
    icons.save(icons_png, format="PNG", optimize=True)
    outputs = {
        LABEL_FONT: (json.dumps(font, indent=2) + "\n").encode("utf-8"),
        LABEL_ATLAS: atlas_png.getvalue(),
        LABEL_ICONS: icons_png.getvalue(),
    }
    for path, data in outputs.items():
        if args.check:
            actual = path.read_bytes() if path.exists() else b""
            if path == LABEL_FONT:
                actual = actual.replace(b"\r\n", b"\n")
            if actual != data:
                if actual and path.suffix == ".png":
                    with Image.open(BytesIO(actual)) as old, Image.open(BytesIO(data)) as new:
                        if old.mode == new.mode and old.size == new.size and old.tobytes() == new.tobytes():
                            continue
                raise SystemExit(f"生成結果が一致しません: {path}")
        else:
            path.write_bytes(data)
    check_skill_names(font, atlas, icons)
    if args.preview:
        previews(args.preview, font, atlas, icons, ring_font, ring_bottom)


if __name__ == "__main__":
    main()
