#!/usr/bin/env python3
"""Generate the original Java player inventory background on its native pixel grid."""

from __future__ import annotations

import argparse
from pathlib import Path
from runpy import run_path

PANELS = run_path(str(Path(__file__).with_name("generate-gui-panels.py")))
(
    Raster,
    png,
    cut_rect,
    diamond,
    fantasy_wood_frame,
    fantasy_corners,
    dark_fantasy_slot,
    fantasy_gem,
    logo,
) = (
    PANELS[name]
    for name in (
        "Raster",
        "png",
        "cut_rect",
        "diamond",
        "fantasy_wood_frame",
        "fantasy_corners",
        "dark_fantasy_slot",
        "fantasy_gem",
        "logo",
    )
)
(
    OUTLINE,
    WOOD_TONES,
    WOOD_LIGHT,
    INV_FACE,
    INV_LIGHT,
    INV_SHADE,
    BRONZE_DARK,
    BRONZE,
    BRONZE_LIGHT,
    RIBBON,
    RIBBON_DARK,
    SLATE,
) = (
    PANELS[name]
    for name in (
        "OUTLINE",
        "WOOD_TONES",
        "WOOD_LIGHT",
        "INV_FACE",
        "INV_LIGHT",
        "INV_SHADE",
        "BRONZE_DARK",
        "BRONZE",
        "BRONZE_LIGHT",
        "RIBBON",
        "RIBBON_DARK",
        "SLATE",
    )
)
ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "assets/minecraft/textures/gui/container/inventory.png"
RECIPE_BOOK = ROOT / "sources/java-gui-native/assets/minecraft/textures/gui/sprites/recipe_book"


def crafting_arrow(draw: Raster, x: int, y: int) -> None:
    """Small antique bronze/gold arrow between the 2x2 crafting grid and result slot."""
    draw.rectangle((x, y + 2, x + 7, y + 4), BRONZE_DARK)
    draw.line((x + 1, y + 3, x + 8, y + 3), BRONZE_LIGHT)
    for step, half in enumerate((3, 2, 1, 0)):
        draw.line((x + 7 + step, y + 3 - half, x + 7 + step, y + 3 + half), BRONZE)
    for step, half in enumerate((2, 1, 0)):
        draw.line((x + 8 + step, y + 3 - half, x + 8 + step, y + 3 + half), BRONZE_LIGHT)


def inventory() -> Raster:
    draw = Raster(256, 256)
    fantasy_wood_frame(draw, 176, 166, 404, fill=INV_FACE, light=INV_LIGHT, shade=INV_SHADE)

    # The client renders its character and the empty armor/offhand icons separately.
    draw.rectangle((25, 7, 75, 78), BRONZE)
    draw.rectangle((26, 8, 74, 77), WOOD_TONES[0])
    draw.rectangle((27, 9, 73, 76), "#171311")
    # Subtle stone plinth and arched alcove shadow inside the character chamber.
    draw.rectangle((27, 70, 73, 76), "#211c19")
    draw.line((27, 70, 73, 70), "#352e28")
    draw.line((29, 10, 71, 10), "#211b17")
    draw.line((28, 11, 28, 69), "#1d1815")
    draw.line((72, 11, 72, 69), "#1d1815")
    for x in (26, 74):
        for y in (8, 77):
            draw.point((x, y), BRONZE_LIGHT)

    # The inventory heading is opaque #404040 without shadow in both Java
    # endpoints. Give it a flush surface of the same color, leaving translations intact.
    cut_rect(draw, (96, 4, 171, 56), BRONZE, 2)
    draw.line((98, 4, 169, 4), WOOD_LIGHT)
    cut_rect(draw, (97, 5, 171, 55), SLATE, 1)
    crafting_arrow(draw, 138, 34)

    # Vertical medieval crest between the character chamber and crafting slab.
    draw.rectangle((80, 12, 91, 52), OUTLINE)
    draw.rectangle((81, 13, 90, 51), RIBBON_DARK)
    draw.rectangle((82, 14, 89, 50), RIBBON)
    draw.line((82, 14, 89, 14), BRONZE)
    draw.line((82, 50, 89, 50), BRONZE)
    fantasy_gem(draw, 86, 32, 3)
    draw.point((86, 18), BRONZE_LIGHT)
    draw.point((86, 46), BRONZE_LIGHT)

    # Dark burgundy AstralRecord plaque (covers x=98..167, y=54..68).
    # Keep (104..123, 69..78) plain INV_FACE so java_recipe_icon matches pixel-for-pixel.
    draw.paste(logo().pixels, 98, 54)
    draw.line((132, 73, 164, 73), BRONZE_DARK)
    draw.line((133, 72, 163, 72), INV_LIGHT)
    diamond(draw, 148, 73, 2, BRONZE)
    draw.point((148, 73), BRONZE_LIGHT)
    draw.point((132, 73), BRONZE_LIGHT)
    draw.point((164, 73), BRONZE_LIGHT)

    for y in (8, 26, 44, 62):
        dark_fantasy_slot(draw, 8, y)
    dark_fantasy_slot(draw, 77, 62)
    for y in (18, 36):
        for x in (98, 116):
            dark_fantasy_slot(draw, x, y)
    dark_fantasy_slot(draw, 154, 28)
    for y in (84, 102, 120, 142):
        for column in range(9):
            dark_fantasy_slot(draw, 8 + column * 18, y)

    # Single boundary between functional groups. No detached line ornaments.
    draw.line((7, 80, 168, 80), OUTLINE)
    draw.line((7, 81, 168, 81), BRONZE)
    draw.line((7, 139, 168, 139), INV_SHADE)
    draw.line((7, 140, 168, 140), INV_LIGHT)
    fantasy_gem(draw, 87, 2, 2)
    fantasy_gem(draw, 87, 163, 2)
    fantasy_corners(draw, 176, 166)
    return draw


def java_recipe_icon(highlighted: bool) -> Raster:
    draw = Raster(20, 18)
    # The shared button is visible on vanilla workbench/furnace backgrounds.
    # In survival it is drawn at (104, 61), over the plain INV_FACE below the plaque.
    for y, row in enumerate((
        ".###...###.",
        "#####.#####",
        "#####.#####",
        "###########",
        "##..###..##",
    ), start=10):
        for x, pixel in enumerate(row, start=5):
            if pixel == "#":
                draw.point((x, y), INV_FACE)
    if highlighted:
        for x in (3, 17):
            draw.line((x, 10, x, 14), INV_FACE)
            draw.point((x + (1 if x == 3 else -1), 9), INV_FACE)
            draw.point((x + (1 if x == 3 else -1), 15), INV_FACE)
    return draw


def assets(draw: Raster) -> dict[Path, bytes]:
    result = {OUTPUT: png(draw.pixels)}
    for name, highlighted in (("button", False), ("button_highlighted", True)):
        button = java_recipe_icon(highlighted)
        for y, row in enumerate(button.pixels):
            for x, pixel in enumerate(row):
                if pixel[3] and draw.pixels[y + 61][x + 104] != pixel:
                    raise ValueError(f"Recipe button is visible on the inventory background: {name}")
        result[RECIPE_BOOK / f"{name}.png"] = png(button.pixels)
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify the committed PNGs without writing them")
    parser.add_argument("--preview", type=Path, help="Optional enlarged background mock without client overlays")
    args = parser.parse_args()
    draw = inventory()
    for path, expected in assets(draw).items():
        if args.check:
            if not path.is_file() or path.read_bytes() != expected:
                raise SystemExit(f"Out-of-date Java inventory asset: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(expected)
    if args.preview:
        rows = [[pixel for pixel in row[:176] for _ in range(3)] for row in draw.pixels[:166]]
        args.preview.parent.mkdir(parents=True, exist_ok=True)
        args.preview.write_bytes(png([row for row in rows for _ in range(3)]))
    print("Java inventory background and recipe buttons: 176x166 viewport")


if __name__ == "__main__":
    main()
