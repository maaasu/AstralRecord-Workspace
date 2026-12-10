#!/usr/bin/env python3
"""Generate dark-fantasy Dialog button sprites (9-slice) and the Dialog icon font."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import struct
import zlib

ROOT = Path(__file__).resolve().parents[1]
WIDGET_DIR = ROOT / "assets/minecraft/textures/gui/sprites/widget"
FONT_PATH = ROOT / "assets/astralrecord/font/dialog_icons.json"
ICON_DIR = ROOT / "assets/astralrecord/textures/item/gui"

# Must stay in exact sync with dev.astralrecord.server.shared.gui.DialogMenus.ICON_GLYPHS.
DIALOG_ICONS: list[tuple[int, str]] = [
    (0xE700, "profile"),
    (0xE701, "equipment"),
    (0xE702, "skill"),
    (0xE703, "currency"),
    (0xE704, "quest"),
    (0xE705, "guide"),
    (0xE706, "adventure"),
    (0xE707, "party"),
    (0xE708, "players"),
    (0xE709, "mail"),
    (0xE70A, "warp"),
    (0xE70B, "item_protection"),
    (0xE70C, "settings"),
    (0xE70D, "trash"),
    (0xE70E, "close"),
    (0xE70F, "menu"),
    (0xE710, "setting_screen_hud"),
    (0xE711, "back"),
]

NINE_SLICE_META = {
    "gui": {
        "scaling": {
            "type": "nine_slice",
            "width": 200,
            "height": 20,
            "border": 3,
        }
    }
}


def rgba(hex_color: str, alpha: int = 255) -> tuple[int, int, int, int]:
    h = hex_color.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), alpha)


def encode_png(pixels: list[list[tuple[int, int, int, int]]]) -> bytes:
    height, width = len(pixels), len(pixels[0])

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    raw = b"".join(b"\0" + bytes(c for px in row for c in px) for row in pixels)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )


def draw_button(
    *,
    outer: str,
    frame_top: str,
    frame_bot: str,
    face_top: str,
    face_mid: str,
    face_bot: str,
    inner_top: str,
    inner_bot: str,
    corner_gem: str | None,
) -> list[list[tuple[int, int, int, int]]]:
    w, h = 200, 20
    c_outer = rgba(outer)
    c_ft = rgba(frame_top)
    c_fb = rgba(frame_bot)
    c_top = rgba(face_top)
    c_mid = rgba(face_mid)
    c_bot = rgba(face_bot)
    c_it = rgba(inner_top)
    c_ib = rgba(inner_bot)

    grid = [[(0, 0, 0, 0)] * w for _ in range(h)]

    for y in range(h):
        for x in range(w):
            # Subtle 1px outer chamfer at the four corners
            if (x == 0 or x == w - 1) and (y == 0 or y == h - 1):
                continue
            if x == 0 or x == w - 1 or y == 0 or y == h - 1:
                grid[y][x] = c_outer
                continue
            if x == 1 or x == w - 2 or y == 1 or y == h - 2:
                grid[y][x] = c_ft if (y <= 1 or x <= 1) and not (y == h - 2 and x > 1) else c_fb
                continue
            if y == 2:
                grid[y][x] = c_it
                continue
            if y == h - 3:
                grid[y][x] = c_ib
                continue
            if x == 2:
                grid[y][x] = c_it
                continue
            if x == w - 3:
                grid[y][x] = c_ib
                continue
            # Subtle vertical dark-stone/wood gradient
            if y <= 6:
                grid[y][x] = c_top
            elif y >= h - 6:
                grid[y][x] = c_bot
            else:
                # Subtle deterministic stone texture speckle
                v = ((x * 73856093) ^ (y * 19349663)) % 17
                grid[y][x] = c_top if v == 0 else c_bot if v == 1 else c_mid

    # Restore crisp 1px outer corner diagonals
    for x, y in ((1, 1), (w - 2, 1), (1, h - 2), (w - 2, h - 2)):
        grid[y][x] = c_outer
    if corner_gem:
        cg = rgba(corner_gem)
        for x, y in ((2, 2), (w - 3, 2), (2, h - 3), (w - 3, h - 3)):
            grid[y][x] = cg
    return grid


def build_font_json() -> bytes:
    providers = []
    for codepoint, role in DIALOG_ICONS:
        icon_file = ICON_DIR / f"gui_{role}.png"
        if not icon_file.is_file():
            raise SystemExit(f"Missing GUI icon for dialog_icons.json: {icon_file}")
        providers.append(
            {
                "type": "bitmap",
                "file": f"astralrecord:item/gui/gui_{role}.png",
                "ascent": 9,
                "height": 11,
                "chars": [chr(codepoint)],
            }
        )
    return (json.dumps({"providers": providers}, indent=2, ensure_ascii=True) + "\n").encode("utf-8")


def outputs() -> dict[Path, bytes]:
    meta_bytes = (json.dumps(NINE_SLICE_META, indent=2, ensure_ascii=True) + "\n").encode("utf-8")
    normal = draw_button(
        outer="#120a06",
        frame_top="#6b4a2b",
        frame_bot="#2d1b0f",
        face_top="#3c3531",
        face_mid="#312b28",
        face_bot="#26211e",
        inner_top="#524841",
        inner_bot="#1b1715",
        corner_gem="#b8893a",
    )
    highlighted = draw_button(
        outer="#140908",
        frame_top="#e2b95b",
        frame_bot="#8c6222",
        face_top="#5c1b23",
        face_mid="#49131a",
        face_bot="#340c12",
        inner_top="#8c303a",
        inner_bot="#26070c",
        corner_gem="#56d4df",
    )
    disabled = draw_button(
        outer="#141210",
        frame_top="#3a3531",
        frame_bot="#221f1c",
        face_top="#262321",
        face_mid="#201d1b",
        face_bot="#1a1816",
        inner_top="#302c29",
        inner_bot="#151311",
        corner_gem=None,
    )
    return {
        WIDGET_DIR / "button.png": encode_png(normal),
        WIDGET_DIR / "button.png.mcmeta": meta_bytes,
        WIDGET_DIR / "button_highlighted.png": encode_png(highlighted),
        WIDGET_DIR / "button_highlighted.png.mcmeta": meta_bytes,
        WIDGET_DIR / "button_disabled.png": encode_png(disabled),
        WIDGET_DIR / "button_disabled.png.mcmeta": meta_bytes,
        FONT_PATH: build_font_json(),
    }


def render_preview(path: Path) -> None:
    normal = draw_button(
        outer="#120a06", frame_top="#6b4a2b", frame_bot="#2d1b0f",
        face_top="#3c3531", face_mid="#312b28", face_bot="#26211e",
        inner_top="#524841", inner_bot="#1b1715", corner_gem="#b8893a",
    )
    highlighted = draw_button(
        outer="#140908", frame_top="#e2b95b", frame_bot="#8c6222",
        face_top="#5c1b23", face_mid="#49131a", face_bot="#340c12",
        inner_top="#8c303a", inner_bot="#26070c", corner_gem="#56d4df",
    )
    disabled = draw_button(
        outer="#141210", frame_top="#3a3531", frame_bot="#221f1c",
        face_top="#262321", face_mid="#201d1b", face_bot="#1a1816",
        inner_top="#302c29", inner_bot="#151311", corner_gem=None,
    )
    bg = rgba("#1a1614")
    pad = 8
    w, h = 200 + pad * 2, 20 * 3 + pad * 4
    canvas = [[bg] * w for _ in range(h)]
    for idx, btn in enumerate((normal, highlighted, disabled)):
        oy = pad + idx * (20 + pad)
        for y, row in enumerate(btn):
            for x, px in enumerate(row):
                if px[3]:
                    canvas[oy + y][pad + x] = px
    scale = 3
    enlarged = [[px for px in row for _ in range(scale)] for row in canvas for _ in range(scale)]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(encode_png(enlarged))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify tracked assets without writing")
    parser.add_argument("--preview", type=Path, help="Optional 3x preview PNG of the three button states")
    args = parser.parse_args()
    generated = outputs()
    for path, expected in generated.items():
        if args.check:
            if not path.is_file() or path.read_bytes() != expected:
                raise SystemExit(f"Out-of-date dialog UI asset: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(expected)
    if args.preview:
        render_preview(args.preview)
    print(f"Dialog UI sprites (3 states) and dialog_icons font ({len(DIALOG_ICONS)} icons) validated.")


if __name__ == "__main__":
    main()
