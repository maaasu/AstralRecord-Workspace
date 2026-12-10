#!/usr/bin/env python3
"""Rebuild the Java action-ring cooldown atlas in the Dark Fantasy theme."""
import argparse
import io
import json
import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

PACK = Path(__file__).resolve().parents[2]
ASSETS = PACK / 'assets/astralrecord'
ATLAS = ASSETS / 'textures/font/action_ring_cooldown.png'
FONT = ASSETS / 'font/action_ring_cooldown.json'
TILE = 112
SUPER = 2
PATTERNS = (
    '111101101101101101111', '010110010010010010111', '111001001111100100111',
    '111001001111001001111', '101101101111001001001', '111100100111001001111',
    '111100100111101101111', '111001001001001001001', '111101101111101101111',
    '111101101111001001111', '000010010111010010000',
)


def ring_tile(index):
    """Draw one 112x112 Dark Fantasy medallion tile (0=empty, 1..10=cooldown, 11=ready)."""
    size = TILE * SUPER
    cx = cy = size // 2
    hi = Image.new('RGBA', (size, size))
    draw = ImageDraw.Draw(hi)

    def circle_box(radius):
        return (cx - radius, cy - radius, cx + radius, cy + radius)

    if index == 0:
        # Empty / unequipped slot: muted weathered stone & faded dark walnut bezel.
        draw.ellipse(circle_box(106), fill=(26, 22, 19, 178), outline=(18, 14, 11, 200), width=4)
        draw.ellipse(circle_box(101), outline=(92, 85, 78, 172), width=6)
        draw.ellipse(circle_box(93), outline=(56, 50, 45, 190), width=10)
        draw.ellipse(circle_box(82), outline=(34, 29, 25, 185), width=3)
        draw.ellipse(circle_box(11), fill=(154, 146, 136, 230), outline=(28, 23, 19, 220), width=3)
    else:
        # Active cooldown (1..10) or Ready (11): dark obsidian dial, walnut-bronze bezel, burgundy trim.
        draw.ellipse(circle_box(107), fill=(22, 17, 15, 234), outline=(14, 9, 5, 255), width=4)
        bezel = (164, 118, 46, 255) if index == 11 else (112, 76, 32, 255)
        draw.ellipse(circle_box(103), outline=bezel, width=5)
        draw.ellipse(circle_box(98), outline=(34, 21, 12, 255), width=16)
        # Ten clockwise segments starting from 12 o'clock (-90 deg).
        for seg in range(10):
            start = -90 + seg * 36 + 2.5
            stop = -90 + (seg + 1) * 36 - 2.5
            if index == 11:
                draw.arc(circle_box(98), start, stop, fill=(38, 148, 162, 225), width=11)
                draw.arc(circle_box(95), start + 1.0, stop - 1.0, fill=(104, 216, 226, 235), width=4)
            elif seg < index:
                draw.arc(circle_box(98), start, stop, fill=(214, 162, 56, 255), width=11)
                draw.arc(circle_box(95), start + 1.0, stop - 1.0, fill=(244, 214, 134, 255), width=4)
            else:
                draw.arc(circle_box(98), start, stop, fill=(60, 48, 38, 228), width=10)
        # Inner deep burgundy accent ring and dark outline framing the dial.
        draw.ellipse(circle_box(84), outline=(92, 22, 32, 230), width=4)
        draw.ellipse(circle_box(80), outline=(16, 10, 7, 255), width=3)
        if index == 11:
            # Faceted teal-gem diamond emblem for a ready skill.
            draw.polygon(((cx, cy - 28), (cx + 28, cy), (cx, cy + 28), (cx - 28, cy)), fill=(16, 10, 6, 255))
            draw.polygon(((cx, cy - 24), (cx + 24, cy), (cx, cy + 24), (cx - 24, cy)), fill=(26, 106, 120, 255))
            draw.polygon(((cx, cy - 19), (cx + 19, cy), (cx, cy + 19), (cx - 19, cy)), fill=(47, 183, 198, 255))
            draw.polygon(((cx, cy - 15), (cx + 6, cy - 3), (cx - 4, cy + 4), (cx - 14, cy - 1)), fill=(158, 242, 248, 255))

    return hi.resize((TILE, TILE), Image.Resampling.LANCZOS)


def glyphs():
    """Generate 24 tiles, each 14 GUI px wide after scaling."""
    atlas = Image.new('RGBA', (8 * TILE, 3 * TILE))
    for index in range(12):
        paste(atlas, ring_tile(index), index)
    hub = Image.new('RGBA', (TILE, TILE))
    draw = ImageDraw.Draw(hub)
    # A subtle antique bronze/gold guide behind the individual slots, not a separate cooldown meter.
    draw.ellipse((17, 17, 94, 94), outline=(164, 122, 54, 114), width=1)
    draw.ellipse((23, 23, 88, 88), outline=(126, 88, 38, 66), width=1)
    draw.line((48, 56, 64, 56), fill=(192, 152, 78, 168), width=1)
    draw.line((56, 48, 56, 64), fill=(192, 152, 78, 168), width=1)
    paste(atlas, hub, 12)
    for number in range(11):
        tile = Image.new('RGBA', (TILE, TILE))
        if number < 10:
            number_ink(tile, number, 56, 8)
        else:
            for digit, center in zip((9, 9, 9, 10), (23, 45, 67, 89)):
                number_ink(tile, digit, center, 6)
        paste(atlas, tile, 13 + number)
    # Every BitmapProvider advance is 15. This alpha=1 sentinel measures the
    # right edge but vanilla text fragments discard it at normal opacity.
    for i in range(24):
        atlas.putpixel(((i % 8 + 1) * TILE - 1, i // 8 * TILE + TILE - 1), (255, 255, 255, 1))
    return atlas


def paste(atlas, tile, index):
    atlas.paste(tile, (index % 8 * TILE, index // 8 * TILE))


def number_ink(tile, digit, center_x, pixel):
    ink = Image.new('L', tile.size)
    draw = ImageDraw.Draw(ink)
    x0, y0 = center_x - 3 * pixel // 2, 56 - 7 * pixel // 2
    for i, bit in enumerate(PATTERNS[digit]):
        if bit == '1':
            x, y = x0 + (i % 3) * pixel, y0 + (i // 3) * pixel
            draw.rectangle((x, y, x + pixel - 1, y + pixel - 1), fill=255)
    shadow = Image.new('RGBA', tile.size, '#170e09')
    shadow.putalpha(ink.filter(ImageFilter.MaxFilter(7)))
    face = Image.new('RGBA', tile.size, '#f7e2a8')
    face.putalpha(ink)
    tile.alpha_composite(shadow)
    tile.alpha_composite(face)


def outputs():
    rows = [''.join(chr(0xE100 + i + x) for x in range(8)) for i in (0, 8, 16)]
    font = {'providers': [
        {'type': 'space', 'advances': {chr(0xE118): -15}},
        {'type': 'bitmap', 'file': 'astralrecord:font/action_ring_cooldown.png',
         'height': 14, 'ascent': -4096, 'chars': rows},
    ]}
    atlas = glyphs()
    for row in range(3):
        for col in range(8):
            rect = (col * TILE, row * TILE, (col + 1) * TILE, (row + 1) * TILE)
            assert atlas.crop(rect).getchannel('A').getbbox()[2] == TILE
    image = io.BytesIO()
    atlas.save(image, 'PNG', optimize=True)
    return {ATLAS: image.getvalue(), FONT: (json.dumps(font, indent=2, ensure_ascii=True) + '\n').encode()}


def preview(path):
    atlas = Image.open(ATLAS).convert('RGBA')
    tile = lambda index: atlas.crop((index % 8 * TILE, index // 8 * TILE,
        (index % 8 + 1) * TILE, (index // 8 + 1) * TILE))
    out = Image.new('RGBA', (252, 252), '#171311')
    out.alpha_composite(tile(12).resize((224, 224), Image.Resampling.LANCZOS), (14, 14))
    for i, (base, nums) in enumerate(((4, (3,)), (11, ()), (7, (7,)), (0, ()),
                                      (8, (3, 0, 0)), (11, ()), (3, (2,)), (11, ()))):
        angle = math.tau * i / 8
        x = round(126 + 84 * math.sin(angle) - 28)
        y = round(126 - 84 * math.cos(angle) - 28)
        out.alpha_composite(tile(base).resize((56, 56), Image.Resampling.LANCZOS), (x, y))
        for column, digit in enumerate(nums):
            shift = (10 if column else -10) if len(nums) == 2 else (column - 1) * 16 if len(nums) == 3 else 0
            out.alpha_composite(tile(13 + digit).resize((56, 56), Image.Resampling.LANCZOS), (x + shift, y))
    path.parent.mkdir(parents=True, exist_ok=True)
    out.convert('RGB').save(path)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', type=Path)
    args = parser.parse_args()
    for path, data in outputs().items():
        if args.check:
            if path.suffix == '.png':
                with Image.open(path) as committed, Image.open(io.BytesIO(data)) as generated:
                    assert committed.tobytes() == generated.tobytes(), f'Stale {path}'
            else:
                assert path.read_text(encoding='utf8') == data.decode(), f'Stale {path}'
        else:
            path.write_bytes(data)
    if args.preview:
        preview(args.preview)
    print('Action ring cooldown font, dark-fantasy atlas, and zero advance validated.')
