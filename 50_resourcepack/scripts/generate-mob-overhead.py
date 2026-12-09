"""Generate the mob nameplate glyphs and the Java mob attack telegraphs.

The nameplate mark and the Bedrock EA page are shared by both editions. The thin gauges, the cast
warning and the ground telegraphs are Java-only assets advertised by mob-combat-cues-version.txt.
The code points and the gauge resolution are a contract with
05_minestom/src/main/java/dev/astralrecord/server/feature/mob/MobOverhead.java.
"""

import argparse
import json
import math
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[1]
FONT = ROOT / "assets/astralrecord/font"
TEXTURE = ROOT / "assets/astralrecord/textures/font"
ITEMS = ROOT / "assets/astralrecord/items"
MODELS = ROOT / "assets/astralrecord/models/item"
ITEM_TEXTURES = ROOT / "assets/astralrecord/textures/item"
BEDROCK_GLYPHS = ROOT.parent / "05_minestom/src/main/resources/mob-overhead-bedrock-glyphs.txt"
RASTER_SCALE = 4
NUMBER_CHARS = "0123456789./<"

# Cast warning badge. White is tinted by the server; the exclamation mark and outline stay dark.
WARNING = (
    "...oo...",
    "..o**o..",
    ".o*##*o.",
    "o**##**o",
    "o**##**o",
    ".o*..*o.",
    "..o##o..",
    "...oo...",
)
WARNING_PALETTE = {".": (0, 0, 0, 0), "o": (30, 18, 10, 255),
                   "*": (255, 255, 255, 255), "#": (44, 26, 14, 255)}
WARNING_CHAR = "\ue003"
GAUGE_BACK = "\ue00f"
GAUGE_STEPS = 40
GAUGE_WIDTH = GAUGE_STEPS + 2
GAUGE_COLUMNS = 7
GAUGE_BASE = 0xE010
SHIELD_BASE = 0xE040

TELEGRAPHS = ("mob_telegraph_lane", "mob_telegraph_lane_fill", "mob_telegraph_circle", "mob_telegraph_circle_fill")
PULSE = (0.72, 0.86, 1.0, 0.86)
DANGER_RIM, DANGER_EDGE, DANGER_BODY = (255, 112, 64), (255, 80, 48), (230, 56, 36)
CHARGE = (255, 196, 92)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="compare the generated assets with the files on disk")
    parser.add_argument("--preview", type=Path, help="write a static PNG of the gauges and telegraph textures")
    args = parser.parse_args()
    outputs = generate()
    if args.check:
        stale = [path for path, data in outputs.items() if not same(path, data)]
        for path in stale:
            print(f"stale: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        if stale:
            return 1
        print(f"mob overhead assets: {len(outputs)} files up to date")
    else:
        for path, data in outputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            if isinstance(data, Image.Image):
                data.save(path)
            else:
                path.write_text(data, encoding="utf-8")
    if args.preview:
        preview(outputs).save(args.preview)
        print(f"preview: {args.preview}")
    return 0


def jewel():
    image = Image.new("RGBA", (32, 32))
    draw = ImageDraw.Draw(image)
    draw.polygon([(15, 0), (31, 15), (31, 17), (16, 31), (0, 17), (0, 14)], fill="#523521")
    top, right, bottom, left, center = (15, 2), (29, 16), (16, 29), (2, 15), (15, 15)
    for points, color in (([left, top, center], "#fff0a9"), ([top, right, center], "#f2bd65"),
                          ([right, bottom, center], "#9d5c29"), ([bottom, left, center], "#d18b3e")):
        draw.polygon(points, fill=color)
    draw.polygon([(15, 8), (22, 15), (16, 23), (9, 16)], fill="#754423")
    draw.polygon([(15, 10), (20, 15), (16, 20), (11, 16)], fill="#ffde86")
    draw.line([(11, 15), (15, 10), (17, 12)], fill="#ffffda", width=2)
    return image


def numeric_glyphs():
    # Keep the digit advances of the normal Minecraft font at 6 logical pixels (2 for a period).
    font = ImageFont.truetype(str(FONT / "challenge_panel/noto_sans_jp_700.ttf"), size=36)
    glyphs = {}
    for char in NUMBER_CHARS:
        alpha = Image.new("L", (40, 32))
        ImageDraw.Draw(alpha).text((0, 28), char, fill=255, font=font, anchor="ls")
        left, _, right, _ = alpha.getbbox()
        width = RASTER_SCALE if char == "." else 5 * RASTER_SCALE
        ink = alpha.crop((left, 0, right, 32)).resize((width, 32), Image.Resampling.LANCZOS)
        glyph = Image.new("RGBA", (width, 32), "white")
        glyph.putalpha(ink)
        glyphs[char] = glyph
    return glyphs


def generate():
    outputs = {}
    symbols = (jewel(), gauge(1, 4, width=4, steps=1), gauge(0, 4, width=4, steps=1))
    digits = numeric_glyphs()
    atlas = Image.new("RGBA", ((len(symbols) + len(digits)) * 32, 32))
    page = Image.new("RGBA", (256, 256))
    for index, glyph in enumerate(symbols):
        cell = Image.new("RGBA", (32, 32))
        cell.paste(glyph, (0, 0 if index == 0 else 12))
        atlas.paste(cell, (index * 32, 0))
        page.paste(cell.resize((16, 16), Image.Resampling.BOX), (index * 16, 0))
    for index, glyph in enumerate(digits.values(), len(symbols)):
        atlas.paste(glyph, (index * 32, 0))
    outputs[TEXTURE / "mob_overhead.png"] = atlas

    warning = Image.new("RGBA", (8, 8))
    warning.putdata([WARNING_PALETTE[pixel] for row in WARNING for pixel in row])
    outputs[TEXTURE / "mob_overhead_warning.png"] = warning
    outputs[TEXTURE / "mob_overhead_gauge.png"] = gauge_atlas(5)
    outputs[TEXTURE / "mob_overhead_shield.png"] = gauge_atlas(3)

    pixel_font = json.loads((FONT / "quest_hud_pixel_text.json").read_text(encoding="utf-8"))["providers"]
    for provider in pixel_font:
        if provider["type"] == "bitmap":
            provider["ascent"] = 7
    font = {"providers": [
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead.png", "height": 8, "ascent": 7,
         "chars": ["\ue000\ue001\ue002" + NUMBER_CHARS]},
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_warning.png", "height": 8, "ascent": 7,
         "chars": [WARNING_CHAR]},
        # Bitmap ascent may not exceed height. The health gauge is centred on the 8px text rows and
        # the shield strip is drawn 1px under it after GAUGE_BACK.
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_gauge.png", "height": 5, "ascent": 5,
         "chars": gauge_chars(GAUGE_BASE)},
        {"type": "bitmap", "file": "astralrecord:font/mob_overhead_shield.png", "height": 3, "ascent": -1,
         "chars": gauge_chars(SHIELD_BASE)},
        {"type": "space", "advances": {GAUGE_BACK: -(GAUGE_WIDTH + 1)}},
        *pixel_font, {"type": "reference", "id": "minecraft:default"},
    ]}
    for provider in font["providers"]:
        # The client rejects the whole font when a bitmap provider breaks this rule.
        if provider["type"] == "bitmap" and provider["ascent"] > provider.get("height", 8):
            raise ValueError(f"Bitmap ascent exceeds height: {provider['file']}")
    outputs[FONT / "mob_overhead.json"] = json.dumps(font, ensure_ascii=True, indent=2) + "\n"

    hd_font = json.loads((FONT / "quest_hud.json").read_text(encoding="utf-8"))["providers"]
    glyphs = atlas_glyphs(next(p for p in hd_font if p.get("file", "").endswith("/quest_hud_text_hd.png")))
    glyphs.update(atlas_glyphs(pixel_font[-1]))
    names = BEDROCK_GLYPHS.read_text(encoding="utf-8").strip()
    if len(names) != len(set(names)) or len(names) + len(symbols) > 256:
        raise ValueError("Mob name glyphs exceed the available unique EA page positions")
    for index, char in enumerate(names, len(symbols)):
        glyph = glyphs[char]
        if char in digits:
            number = digits[char]
            glyph = number.resize((number.width // 2, 16), Image.Resampling.BOX)
        page.paste(glyph, (index % 16 * 16, index // 16 * 16))
    outputs[ROOT / "bedrock/font/glyph_EA.png"] = page

    textures = {
        "mob_telegraph_lane": animated([lane(pulse, DANGER_RIM, DANGER_EDGE, DANGER_BODY) for pulse in PULSE]),
        "mob_telegraph_lane_fill": lane_fill(),
        "mob_telegraph_circle": animated([circle(pulse) for pulse in PULSE]),
        "mob_telegraph_circle_fill": circle_fill(),
    }
    for name in TELEGRAPHS:
        outputs[ITEM_TEXTURES / f"{name}.png"] = textures[name]
        if textures[name].height > textures[name].width:
            outputs[ITEM_TEXTURES / f"{name}.png.mcmeta"] = json.dumps(
                {"animation": {"frametime": 3, "interpolate": True}}, indent=1) + "\n"
        outputs[MODELS / f"{name}.json"] = json.dumps(flat_model(name), indent=2) + "\n"
        outputs[ITEMS / f"{name}.json"] = json.dumps(
            {"model": {"type": "minecraft:model", "model": f"astralrecord:item/{name}"}}, indent=2) + "\n"
    return outputs


def gauge(filled, height, width=GAUGE_WIDTH, steps=GAUGE_STEPS):
    # A faceted rim and a narrow specular highlight stay legible when the billboard is close.
    width *= RASTER_SCALE
    height *= RASTER_SCALE
    image = Image.new("RGBA", (width, height))
    draw = ImageDraw.Draw(image)
    bevel = height // 3
    for y in range(height):
        edge = min(y, height - 1 - y)
        x = max(0, bevel - edge)
        draw.line((x, y, width - 1 - x, y), fill="#201b1c")
        if edge < 1:
            continue
        draw.line((x + 1, y, width - 2 - x, y), fill="#baa99b" if y < height // 2 else "#695b56")
        if edge < 3:
            continue
        start, end = max(4, x + 3), min(width - 5, width - 4 - x)
        if start > end:
            continue
        sheen = max(0., 1 - abs((y - 3) / (height - 6) - .22) * 2)
        trough = round(46 + 32 * sheen)
        draw.line((start, y, end, y), fill=(trough, trough, trough, 255))
        stop = min(end, 3 + (width - 8) * filled // steps)
        if start <= stop:
            light = round(164 + 91 * sheen)
            draw.line((start, y, stop, y), fill=(light, light, light, 255))
    return image


def gauge_atlas(height):
    rows = math.ceil((GAUGE_STEPS + 1) / GAUGE_COLUMNS)
    cell_width, cell_height = GAUGE_WIDTH * RASTER_SCALE, height * RASTER_SCALE
    atlas = Image.new("RGBA", (cell_width * GAUGE_COLUMNS, cell_height * rows))
    for filled in range(GAUGE_STEPS + 1):
        atlas.paste(gauge(filled, height), (filled % GAUGE_COLUMNS * cell_width, filled // GAUGE_COLUMNS * cell_height))
    return atlas


def gauge_chars(base):
    chars = [chr(base + index) for index in range(GAUGE_STEPS + 1)]
    chars += ["\0"] * (-len(chars) % GAUGE_COLUMNS)
    return ["".join(chars[row:row + GAUGE_COLUMNS]) for row in range(0, len(chars), GAUGE_COLUMNS)]


def animated(frames):
    sheet = Image.new("RGBA", (frames[0].width, frames[0].height * len(frames)))
    for index, frame in enumerate(frames):
        sheet.paste(frame, (0, index * frame.height))
    return sheet


def lane(pulse, rim, edge, body):
    """U runs across the lane and V along it. Only the long edges carry detail so stretching is safe."""
    image = Image.new("RGBA", (32, 32))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        if side <= 1:
            colour = (*rim, round(235 * pulse))
        elif side == 2:
            colour = (*edge, round(150 * pulse))
        else:
            colour = (*body, round(110 - 60 * (side - 3) / 12))
        for y in range(32):
            pixels[x, y] = colour
    return image


def lane_fill():
    image = Image.new("RGBA", (32, 32))
    pixels = image.load()
    for x in range(32):
        side = min(x, 31 - x)
        alpha = 200 if side <= 1 else round(130 - 34 * (side - 2) / 13)
        for y in range(32):
            pixels[x, y] = (*CHARGE, alpha)
    return image


def disc(size, shade):
    """Supersampled disc. shade(r) returns the RGBA of the unit radius r, or None outside it."""
    image = Image.new("RGBA", (size, size))
    pixels = image.load()
    samples = 4
    for y in range(size):
        for x in range(size):
            colour, coverage = None, 0
            for sy in range(samples):
                for sx in range(samples):
                    dx = (x + (sx + .5) / samples) / size * 2 - 1
                    dy = (y + (sy + .5) / samples) / size * 2 - 1
                    radius = math.hypot(dx, dy)
                    if radius <= 1:
                        coverage += 1
                        if colour is None or radius < colour[0]:
                            colour = (radius, shade(radius))
            if colour:
                red, green, blue, alpha = colour[1]
                pixels[x, y] = (red, green, blue, round(alpha * coverage / samples ** 2))
    return image


def circle(pulse):
    def shade(radius):
        if radius >= .9:
            return (*DANGER_RIM, round(235 * pulse))
        if radius >= .84:
            return (*DANGER_EDGE, round(140 * pulse))
        return (*DANGER_BODY, round(40 + 70 * (radius / .84) ** 2))
    return disc(64, shade)


def circle_fill():
    return disc(64, lambda radius: (*CHARGE, 190 if radius >= .9 else 120))


def flat_model(name):
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    return {
        "ambientocclusion": False,
        "textures": {"0": f"astralrecord:item/{name}"},
        "elements": [{"from": [0, 7.99, 0], "to": [16, 8.01, 16], "shade": False, "light_emission": 15,
                      "faces": {"up": face, "down": face}}],
    }


def atlas_glyphs(provider):
    with Image.open(TEXTURE / provider["file"].split("/")[-1]) as image:
        rows = provider["chars"]
        width, height = image.width // len(rows[0]), image.height // len(rows)
        return {
            char: image.crop((x * width, y * height, (x + 1) * width, (y + 1) * height))
            .resize((16, 16), Image.Resampling.NEAREST)
            for y, row in enumerate(rows) for x, char in enumerate(row) if char != "\0"
        }


def same(path, data):
    if not path.is_file():
        return False
    if isinstance(data, Image.Image):
        with Image.open(path) as current:
            return current.size == data.size and current.convert("RGBA").tobytes() == data.convert("RGBA").tobytes()
    return path.read_text(encoding="utf-8") == data


def tinted(image, colour):
    """Multiply like the client text colour does. Alpha is multiplied by 255, so it is unchanged."""
    return ImageChops.multiply(image, Image.new("RGBA", image.size, (*colour, 255)))


def preview(outputs):
    """Static drawing of the distributed glyphs and textures, not a client capture."""
    scale = 4
    gauges = outputs[TEXTURE / "mob_overhead_gauge.png"]
    shields = outputs[TEXTURE / "mob_overhead_shield.png"]
    warning = outputs[TEXTURE / "mob_overhead_warning.png"]

    def cell(atlas, height, filled):
        width, height = GAUGE_WIDTH * RASTER_SCALE, height * RASTER_SCALE
        x, y = filled % GAUGE_COLUMNS * width, filled // GAUGE_COLUMNS * height
        return atlas.crop((x, y, x + width, y + height))

    rows = []
    for health, shield in ((40, None), (25, None), (6, None), (31, 18)):
        row = Image.new("RGBA", ((GAUGE_WIDTH + 2) * RASTER_SCALE, 10 * RASTER_SCALE))
        row.alpha_composite(tinted(cell(gauges, 5, health), (255, 85, 85)), (0, 0))
        if shield is not None:
            row.alpha_composite(tinted(cell(shields, 3, shield), (85, 255, 255)), (0, 6 * RASTER_SCALE))
        rows.append(row)
    for progress, colour in ((12, (255, 170, 0)), (34, (255, 85, 51))):
        row = Image.new("RGBA", ((GAUGE_WIDTH + 2) * RASTER_SCALE, 10 * RASTER_SCALE))
        row.alpha_composite(tinted(cell(gauges, 5, progress), colour), (0, 0))
        rows.append(row)
        icon = Image.new("RGBA", row.size)
        icon.alpha_composite(tinted(warning, colour).resize((8 * RASTER_SCALE, 8 * RASTER_SCALE), Image.Resampling.NEAREST))
        rows.append(icon)

    textures = [outputs[ITEM_TEXTURES / f"{name}.png"] for name in TELEGRAPHS]
    lane_frame = textures[0].crop((0, 64, 32, 96))
    circle_frame = textures[2].crop((0, 128, 64, 192))
    lane_x = 16 + (GAUGE_WIDTH + 2) * scale + 32
    circle_x = lane_x + 64 + 32
    size = (circle_x + 192 + 16, max(16 + len(rows) * 12 * scale, 16 + 320) + 16)
    canvas = Image.new("RGBA", size, (78, 92, 70, 255))
    for index, row in enumerate(rows):
        canvas.alpha_composite(row, (16, 16 + index * 12 * scale))
    x = lane_x
    lane_preview = Image.new("RGBA", (32, 160))
    lane_preview.alpha_composite(lane_frame.resize((32, 160), Image.Resampling.NEAREST))
    fill_preview = textures[1].resize((24, 96), Image.Resampling.NEAREST)
    lane_preview.alpha_composite(fill_preview, (4, 64))
    canvas.alpha_composite(lane_preview.resize((64, 320), Image.Resampling.NEAREST), (x, 16))
    x = circle_x
    disc_preview = circle_frame.copy()
    fill = textures[3].resize((36, 36), Image.Resampling.LANCZOS)
    disc_preview.alpha_composite(fill, (14, 14))
    canvas.alpha_composite(disc_preview.resize((192, 192), Image.Resampling.NEAREST), (x, 16))
    return canvas


if __name__ == "__main__":
    sys.exit(main())
