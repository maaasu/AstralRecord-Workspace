"""Generate the shared nameplate mark in the two client font layouts."""

import json
from pathlib import Path

from PIL import Image


ROOT = Path(__file__).resolve().parents[1]
FONT = ROOT / "assets/astralrecord/font"
TEXTURE = ROOT / "assets/astralrecord/textures/font"
BEDROCK_GLYPHS = ROOT.parent / "05_minestom/src/main/resources/mob-overhead-bedrock-glyphs.txt"
MARK = (
    "...oo...",
    "..o++o..",
    ".o+**+o.",
    "o+*..*+o",
    "o+*..*+o",
    ".o+**+o.",
    "..o++o..",
    "...oo...",
)
PALETTE = {".": (0, 0, 0, 0), "o": (57, 42, 24, 255),
           "+": (203, 151, 70, 255), "*": (255, 233, 162, 255)}


def main():
    mark = Image.new("RGBA", (8, 8))
    mark.putdata([PALETTE[pixel] for row in MARK for pixel in row])
    full = Image.new("RGBA", (8, 8))
    full.paste((255, 255, 255, 255), (0, 3, 4, 7))
    empty = Image.new("RGBA", (8, 8))
    empty.paste((205, 205, 205, 255), (0, 3, 4, 7))
    empty.paste((70, 70, 70, 255), (1, 4, 3, 6))
    symbols = (mark, full, empty)
    atlas = Image.new("RGBA", (24, 8))
    page = Image.new("RGBA", (256, 256))
    for index, glyph in enumerate(symbols):
        atlas.paste(glyph, (index * 8, 0))
        page.paste(glyph.resize((16, 16), Image.Resampling.NEAREST), (index * 16, 0))
    atlas.save(TEXTURE / "mob_overhead.png")

    pixel_font = json.loads((FONT / "quest_hud_pixel_text.json").read_text(encoding="utf-8"))["providers"]
    for provider in pixel_font:
        if provider["type"] == "bitmap":
            provider["ascent"] = 7
    font = {"providers": [
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead.png", "height": 8, "ascent": 7,
         "chars": ["\ue000\ue001\ue002"]},
        *pixel_font, {"type": "reference", "id": "minecraft:default"},
    ]}
    (FONT / "mob_overhead.json").write_text(json.dumps(font, ensure_ascii=True, indent=2) + "\n", encoding="utf-8")

    hd_font = json.loads((FONT / "quest_hud.json").read_text(encoding="utf-8"))["providers"]
    glyphs = atlas_glyphs(next(p for p in hd_font if p.get("file", "").endswith("/quest_hud_text_hd.png")))
    glyphs.update(atlas_glyphs(pixel_font[-1]))
    names = BEDROCK_GLYPHS.read_text(encoding="utf-8").strip()
    if len(names) != len(set(names)) or len(names) + len(symbols) > 256:
        raise ValueError("Mob name glyphs exceed the available unique EA page positions")
    for index, char in enumerate(names, len(symbols)):
        page.paste(glyphs[char], (index % 16 * 16, index // 16 * 16))
    page.save(ROOT / "bedrock/font/glyph_EA.png")


def atlas_glyphs(provider):
    with Image.open(TEXTURE / provider["file"].split("/")[-1]) as image:
        rows = provider["chars"]
        width, height = image.width // len(rows[0]), image.height // len(rows)
        return {
            char: image.crop((x * width, y * height, (x + 1) * width, (y + 1) * height))
            .resize((16, 16), Image.Resampling.NEAREST)
            for y, row in enumerate(rows) for x, char in enumerate(row) if char != "\0"
        }


if __name__ == "__main__":
    main()
