#!/usr/bin/env python3
"""Generate dark-fantasy pixel-art Java HUD hotbar sprites and the shared animated selection art."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from runpy import run_path

PANELS = run_path(str(Path(__file__).with_name("generate-gui-panels.py")))
Raster = PANELS["Raster"]
png = PANELS["png"]
OUTPUT = Path(__file__).resolve().parents[2] / "assets/minecraft/textures/gui/sprites/hud"
FRAME_COUNT = 12
FRAME_TIME = 2

OUTLINE = "#120a06"
WOOD_DARK = "#1b1008"
WOOD_0 = "#2d1b0f"
WOOD_1 = "#3d2616"
WOOD_LIGHT = "#634128"

SLOT_FACE = "#24201d"
SLOT_MID = "#2c2724"
SLOT_DEEP = "#1e1a18"
SLOT_SHADE = "#13100e"
SLOT_LIGHT = "#544d46"

BRONZE_DARK = "#4a3012"
BRONZE = "#825a1f"
BRONZE_LIGHT = "#cfa13e"
GOLD_BRIGHT = "#ebd082"
GOLD_CREAM = "#fff0b8"

RIBBON = "#58141c"
RIBBON_LIGHT = "#842632"

TEAL_DARK = "#1a6a78"
TEAL = "#2899a8"
TEAL_GLINT = "#8eeaf2"


def slot(draw: Raster, x: int, y: int) -> None:
    draw.rectangle((x - 1, y - 1, x + 16, y + 16), fill=SLOT_SHADE)
    for yy in range(y, y + 16):
        for xx in range(x, x + 16):
            h = ((xx * 37) ^ (yy * 19)) % 9
            draw.point((xx, yy), fill=SLOT_MID if h == 0 else (SLOT_DEEP if h == 1 else SLOT_FACE))
    draw.line((x, y + 16, x + 16, y + 16), fill=SLOT_LIGHT)
    draw.line((x + 16, y, x + 16, y + 16), fill=SLOT_LIGHT)


def hotbar() -> Raster:
    draw = Raster(182, 22)
    for y in range(22):
        for x in range(182):
            if (x == 0 or x == 181) and (y == 0 or y == 21):
                continue
            if x == 0 or x == 181 or y == 0 or y == 21:
                draw.point((x, y), fill=OUTLINE)
            elif y == 1:
                draw.point((x, y), fill=WOOD_LIGHT if x % 4 != 0 else WOOD_1)
            elif y == 20 or x == 180:
                draw.point((x, y), fill=WOOD_DARK)
            elif x == 1:
                draw.point((x, y), fill=WOOD_1)
            else:
                draw.point((x, y), fill=WOOD_1 if ((x + y * 3) % 7 == 0) else WOOD_0)
    for cx, cy in ((1, 1), (180, 1), (1, 20), (180, 20)):
        draw.point((cx, cy), fill=GOLD_BRIGHT)
    for cx, cy in ((2, 1), (179, 1), (1, 2), (180, 2), (2, 20), (179, 20)):
        draw.point((cx, cy), fill=BRONZE)
    for x in range(3, 164, 20):
        slot(draw, x, 3)
    for x in range(21, 162, 20):
        draw.point((x, 1), fill=BRONZE_LIGHT)
        draw.point((x, 10), fill=GOLD_BRIGHT)
        draw.point((x, 11), fill=BRONZE_DARK)
        draw.point((x, 20), fill=BRONZE)
    return draw


def offhand(right: bool) -> Raster:
    draw = Raster(29, 24)
    left = 0 if right else 1
    for y in range(1, 23):
        for x in range(left, left + 28):
            if (x == left or x == left + 27) and (y == 1 or y == 22):
                continue
            if x == left or x == left + 27 or y == 1 or y == 22:
                draw.point((x, y), fill=OUTLINE)
            elif y == 2:
                draw.point((x, y), fill=WOOD_LIGHT if x % 3 != 0 else WOOD_1)
            elif y == 21:
                draw.point((x, y), fill=WOOD_DARK)
            else:
                draw.point((x, y), fill=WOOD_1 if ((x + y * 3) % 7 == 0) else WOOD_0)
    slot(draw, 10 if right else 3, 4)
    cap = 4 if right else 24
    draw.point((cap, 9), fill=GOLD_BRIGHT)
    draw.point((cap - 1, 10), fill=BRONZE)
    draw.point((cap, 10), fill=TEAL_GLINT)
    draw.point((cap + 1, 10), fill=BRONZE)
    draw.point((cap, 11), fill=BRONZE_LIGHT)
    return draw


def selection_frame(frame: int, height: int) -> Raster:
    """Return a 24px-wide dark-fantasy frame, with an unpainted center for the item."""
    draw = Raster(24, height)
    bottom = height - 1
    draw.line((4, 0, 19, 0), fill=OUTLINE)
    draw.line((4, bottom, 19, bottom), fill=OUTLINE)
    draw.line((0, 4, 0, bottom - 3), fill=OUTLINE)
    draw.line((23, 4, 23, bottom - 3), fill=OUTLINE)
    draw.line((3, 1, 20, 1), fill=GOLD_BRIGHT)
    draw.line((3, bottom - 1, 20, bottom - 1), fill=BRONZE_LIGHT)
    draw.line((1, 3, 1, bottom - 2), fill=GOLD_BRIGHT)
    draw.line((22, 3, 22, bottom - 2), fill=BRONZE_LIGHT)
    draw.line((4, 2, 19, 2), fill=RIBBON_LIGHT)
    draw.line((4, bottom - 2, 19, bottom - 2), fill=RIBBON)
    draw.line((2, 4, 2, bottom - 3), fill=RIBBON_LIGHT)
    draw.line((21, 4, 21, bottom - 3), fill=RIBBON)

    glow = (TEAL_DARK, TEAL, TEAL_GLINT, "#d4ffff", TEAL_GLINT, TEAL)
    corners = ((2, 2), (21, 2), (21, bottom - 1), (2, bottom - 1))
    for index, (x, y) in enumerate(corners):
        color = glow[(frame * len(glow) // FRAME_COUNT + index) % len(glow)]
        draw.point((x, y), fill=color)
        draw.point((x - 1 if x == 2 else x + 1, y), fill=BRONZE_DARK)
        draw.point((x, y - 1 if y == 2 else y + 1), fill=GOLD_CREAM)

    track = (
        [(x, 2) for x in range(3, 21)]
        + [(21, y) for y in range(3, bottom - 1)]
        + [(x, bottom - 2) for x in range(20, 2, -1)]
        + [(2, y) for y in range(bottom - 2, 2, -1)]
    )
    step = frame * len(track) // FRAME_COUNT
    for lead, core, mid, tail in (
        (step, GOLD_CREAM, GOLD_BRIGHT, BRONZE_LIGHT),
        (step + len(track) // 2, TEAL_GLINT, TEAL, TEAL_DARK),
    ):
        for distance, color in ((3, tail), (2, mid), (1, mid), (0, core)):
            draw.point(track[(lead - distance) % len(track)], fill=color)
    return draw


def assets() -> dict[Path, bytes]:
    result = {
        OUTPUT / "hotbar.png": png(hotbar().pixels),
        OUTPUT / "hotbar_offhand_left.png": png(offhand(False).pixels),
        OUTPUT / "hotbar_offhand_right.png": png(offhand(True).pixels),
        OUTPUT / "hotbar_selection.png": png(
            [row for frame in range(FRAME_COUNT) for row in selection_frame(frame, 23).pixels]
        ),
    }
    metadata = {"animation": {"width": 24, "height": 23, "frametime": FRAME_TIME}}
    result[OUTPUT / "hotbar_selection.png.mcmeta"] = (json.dumps(metadata, indent=2) + "\n").encode()
    return result


def preview(path: Path) -> None:
    canvas = Raster(250, 4 * 29, (22, 20, 18, 255))
    for row, frame in enumerate((0, 3, 6, 9)):
        top = 3 + row * 29
        canvas.paste(hotbar().pixels, 34, top)
        canvas.paste(offhand(False).pixels, 5, top - 1)
        canvas.paste(offhand(True).pixels, 216, top - 1)
        canvas.paste(selection_frame(frame, 23).pixels, 34 - 1 + 80, top - 1)
    pixels = [[pixel for pixel in row for _ in range(3)] for row in canvas.pixels]
    path.write_bytes(png([row for row in pixels for _ in range(3)]))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify generated bytes without writing assets")
    parser.add_argument("--preview", type=Path, help="Optional enlarged comparison of four animation frames")
    args = parser.parse_args()
    for path, expected in assets().items():
        if args.check:
            if not path.is_file():
                raise SystemExit(f"Missing Java hotbar asset: {path}")
            actual = path.read_bytes()
            if path.suffix == ".mcmeta":
                actual = actual.replace(b"\r\n", b"\n")
            if actual != expected:
                raise SystemExit(f"Out-of-date Java hotbar asset: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(expected)
    if args.preview:
        preview(args.preview)
    print(f"Java HUD hotbar: {FRAME_COUNT} selection frames at {FRAME_TIME} ticks each")


if __name__ == "__main__":
    main()
