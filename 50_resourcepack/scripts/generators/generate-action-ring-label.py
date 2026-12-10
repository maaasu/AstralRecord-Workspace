#!/usr/bin/env python3
"""Generate and preview the Java action-ring subtitle font using Pillow."""

import argparse
from io import BytesIO
import json
import math
from pathlib import Path
import re

from PIL import Image


PACK = Path(__file__).resolve().parents[2]
ASSETS = PACK / "assets/astralrecord"
RING = PACK / "sources/action-ring-hud"
SKILLS = PACK.parent / "40_filebase/30.features.skill"
LABEL_FONT = ASSETS / "font/action_ring_label.json"
LABEL_ATLAS = ASSETS / "textures/font/action_ring_label.png"
RING_GAP_GUI = 4
LABEL_INK_HEIGHT_GUI = 12
TITLE_Y, TITLE_SCALE = -10, 4
SUBTITLE_Y, SUBTITLE_SCALE = 5, 2
BASE_BITMAP_ASCENT = 7
TEXELS_PER_GUI_PIXEL = 2
OPEN_FRAME = "\ue408"
SHOWN_SKILL = "adventurer_lightning_bolt"
PREVIEW_NAME = "ライトニングボルト"
PREVIEW_STATUS = "  3秒"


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


def label_assets(ring_font):
    spaces, source = load_json(ASSETS / "font/location_hud_text.json")["providers"]
    atlas = load_image(ASSETS / "textures/font/location_hud_text.png")
    rows = source["chars"]
    source_glyphs = {char: atlas.crop(box) for char, box in cells(atlas, rows)}
    # The source's fullwidth body (e.g. 秒) is 36 texels high in a 36×44 cell.
    source_ink = source_glyphs["秒"].getchannel("A").getbbox()[3]
    ratio = LABEL_INK_HEIGHT_GUI * TEXELS_PER_GUI_PIXEL / source_ink
    width, height = source_glyphs["秒"].size
    resized = (round(width * ratio), round(height * ratio))
    texels_per_font_unit = TEXELS_PER_GUI_PIXEL * SUBTITLE_SCALE
    font_height = math.ceil(resized[1] / texels_per_font_unit)
    cell_height = font_height * texels_per_font_unit
    label = Image.new("RGBA", (resized[0] * len(rows[0]), cell_height * len(rows)))
    for char, (x, y, _, _) in cells(label, rows):
        label.paste(source_glyphs[char].resize(resized, Image.Resampling.BOX), (x, y))

    # The 8-slot opening_7 artwork ends at source y=96 (exclusive). Its 96px
    # cell maps to 48 font units. The ring's screen bottom is
    # 4 * (-10 + 7 - 24 + 96 * 48 / 96) = 84 GUI px.
    # The label starts at 2 * (5 + 7 - ascent) = 84 + 4 = 88, so ascent = -32.
    # The 24x29 resized glyphs use a 24x32 cell; height = 32 / 4 = 8.
    opening = load_image(RING / "opening_7.png")
    ring_bitmap = ring_font["providers"][1]
    bottom = opening.getchannel("A").getbbox()[3]
    ring_bottom = TITLE_SCALE * (TITLE_Y + BASE_BITMAP_ASCENT - ring_bitmap["ascent"]
                                 + bottom * ring_bitmap["height"] / opening.height)
    ascent = SUBTITLE_Y + BASE_BITMAP_ASCENT - (ring_bottom + RING_GAP_GUI) / SUBTITLE_SCALE
    if not ascent.is_integer():
        raise ValueError("リングの下端に合わせたラベルの ascent が整数になりません。")

    # Match the source's 1:3 space ratio at the reduced visual size.
    space_ratio = ratio * (atlas.height // len(rows) / source["height"]) / texels_per_font_unit
    advances = {char: round(advance * space_ratio) for char, advance in spaces["advances"].items()}
    font = {"providers": [
        {"type": "space", "advances": advances},
        {"type": "bitmap", "file": "astralrecord:font/action_ring_label.png",
         "height": font_height, "ascent": int(ascent), "chars": rows},
    ]}
    return font, label, ring_bottom


def check_skill_names(font, atlas):
    spaces, source = font["providers"]
    alpha = atlas.getchannel("A")
    supported = set(spaces["advances"])
    supported.update(char for char, box in cells(atlas, source["chars"]) if alpha.crop(box).getbbox())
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
    fixed_text = "0123456789秒使用不可攻撃で発動通常攻撃未習得のスキル" + PREVIEW_NAME + PREVIEW_STATUS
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


def previews(directory, font, atlas, ring_font, ring_bottom):
    spaces, bitmap = font["providers"]
    advances = spaces["advances"]
    glyphs = {char: atlas.crop(box).getchannel("A") for char, box in cells(atlas, bitmap["chars"])}
    label = []
    for word, color in ((PREVIEW_NAME, (85, 255, 255)), (PREVIEW_STATUS, (255, 170, 0))):
        for char in word:
            alpha = glyphs.get(char)
            advance = (int(alpha.getbbox()[2] * bitmap["height"] / alpha.height + 0.5) + 1
                       if alpha else advances[char])
            label.append((alpha, advance, color))
    ring = ring_preview(ring_font)
    ring_bitmap = ring_font["providers"][1]
    ring_advance = -ring_font["providers"][0]["advances"]["\ue400"]
    ring_x = -(ring_advance // 2) * TITLE_SCALE
    ring_height = ring_bitmap["height"] * TITLE_SCALE
    ring_y = TITLE_SCALE * (TITLE_Y + BASE_BITMAP_ASCENT - ring_bitmap["ascent"])
    label_y = SUBTITLE_SCALE * (SUBTITLE_Y + BASE_BITMAP_ASCENT - bitmap["ascent"])
    label_x = -(sum(advance for _, advance, _ in label) // 2) * SUBTITLE_SCALE
    directory.mkdir(parents=True, exist_ok=True)
    for scale in (2, 3):
        ring_layer = Image.new("RGBA", (280 * scale, 272 * scale))
        center_x, center_y = ring_layer.width // 2, ring_layer.height // 2
        ring_layer.alpha_composite(ring.resize((ring_height * scale, ring_height * scale), Image.Resampling.NEAREST),
                                   (center_x + ring_x * scale, center_y + ring_y * scale))
        glyph_layer = Image.new("RGBA", ring_layer.size)
        shadow_layer = Image.new("RGBA", ring_layer.size)
        x, y = center_x + label_x * scale, center_y + label_y * scale
        for alpha, advance, color in label:
            if alpha is not None:
                height = bitmap["height"] * SUBTITLE_SCALE * scale
                alpha = alpha.resize((alpha.width * height // alpha.height, height), Image.Resampling.NEAREST)
                for layer, tint, offset in ((shadow_layer, tuple(channel // 4 for channel in color), 2 * scale),
                                            (glyph_layer, color, 0)):
                    glyph = Image.new("RGBA", alpha.size, tint)
                    glyph.putalpha(alpha)
                    layer.alpha_composite(glyph, (x + offset, y + offset))
            x += advance * SUBTITLE_SCALE * scale
        ink = glyph_layer.getchannel("A").getbbox()
        assert ink[1] == center_y + (ring_bottom + RING_GAP_GUI) * scale
        assert ink[3] - ink[1] == LABEL_INK_HEIGHT_GUI * scale
        assert ring_layer.getchannel("A").getbbox()[3] <= ink[1]
        for background, color in (("grass", "#6f9a3c"), ("dark", "#202020")):
            image = Image.new("RGBA", ring_layer.size, color)
            for layer in (ring_layer, shadow_layer, glyph_layer):
                image.alpha_composite(layer)
            image.convert("RGB").save(directory / f"gui-{scale}-{background}.png")
    print(f"プレビュー 4 枚を出力しました: {directory}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--preview", type=Path, metavar="DIRECTORY")
    args = parser.parse_args()
    ring_font = load_json(RING / "java/action_ring_hud.json")
    font, atlas, ring_bottom = label_assets(ring_font)
    png = BytesIO()
    atlas.save(png, format="PNG", optimize=True)
    outputs = {LABEL_FONT: (json.dumps(font, indent=2) + "\n").encode("utf-8"),
               LABEL_ATLAS: png.getvalue()}
    for path, data in outputs.items():
        if args.check:
            actual = path.read_bytes()
            if path == LABEL_FONT:
                actual = actual.replace(b"\r\n", b"\n")
            if actual != data:
                raise SystemExit(f"生成結果が一致しません: {path}")
        else:
            path.write_bytes(data)
    check_skill_names(font, atlas)
    if args.preview:
        previews(args.preview, font, atlas, ring_font, ring_bottom)


if __name__ == "__main__":
    main()
