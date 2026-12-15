#!/usr/bin/env python3
"""Generate and preview the high-density shader-driven Java action-ring VFX atlas and font."""

import argparse
import base64
from io import BytesIO
import json
import math
from pathlib import Path

from PIL import Image, ImageDraw


PACK = Path(__file__).resolve().parents[2]
ASSETS = PACK / "assets/astralrecord"
VFX_FONT = ASSETS / "font/action_ring_vfx.json"
VFX_ATLAS = ASSETS / "textures/font/action_ring_vfx.png"
VFX_ICONS = ASSETS / "textures/font/action_ring_vfx_icons.png"

# 96x96 pixel-art cells rendered at logical height 48 -> advance = round(96 * 48 / 96) + 1 = 49.
VFX_SIZE = 96
ICON_SIZE = 32
ICON_COLUMNS = 16
VFX_ASCENT = -3200
VFX_HEIGHT = 48
VFX_REWIND = "\ue2ff"

# Pixel-art palette matching the existing action ring HUD.
GOLD = (224, 178, 84, 255)
GOLD_BRIGHT = (250, 228, 162, 255)
BRONZE = (134, 90, 38, 255)
WALNUT_DARK = (30, 18, 11, 255)
BURGUNDY_BG = (46, 16, 22, 200)
BURGUNDY_MID = (92, 24, 34, 235)
TEAL_GEM = (52, 188, 202, 255)
TEAL_GLINT = (168, 244, 248, 255)

VFX_SPRITE_COUNT = 9
VFX_CODEPOINTS = "".join(chr(0xE200 + i) for i in range(VFX_SPRITE_COUNT))


def blend_pixel(img, x, y, color):
    if 0 <= x < img.width and 0 <= y < img.height:
        base = img.getpixel((x, y))
        if color[3] >= base[3]:
            img.putpixel((x, y), color)


def sprite_arcane_halo():
    """U+E200: High-density 96x96 pixel-art concentric arcane rune ring with 8 diamond nodes."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            ang = math.atan2(dy, dx)
            # Outer delicate double filigree ring
            if 40.6 <= r <= 43.0:
                sector = abs(math.sin(ang * 4.0))
                alpha = 225 if sector > 0.30 else 118
                img.putpixel((x, y), (255, 255, 255, alpha))
            elif 37.8 <= r <= 39.0:
                if math.sin(ang * 16.0) > -0.15:
                    img.putpixel((x, y), (255, 255, 255, 130))
            # Mid dashed rune circle
            elif 31.8 <= r <= 34.0:
                dash = math.sin(ang * 8.0)
                if dash > -0.10:
                    img.putpixel((x, y), (255, 255, 255, 175))
            # Inner delicate arcane ticks
            elif 25.4 <= r <= 27.0:
                if math.cos(ang * 8.0) > 0.32:
                    img.putpixel((x, y), (255, 255, 255, 100))
    # 8 crisp pixel diamonds on outer ring
    for i in range(8):
        a = i * math.tau / 8.0
        nx, ny = c + math.cos(a) * 41.8, c + math.sin(a) * 41.8
        rad = 4.6 if i % 2 == 0 else 3.3
        for py in range(int(ny - 6), int(ny + 7)):
            for px in range(int(nx - 6), int(nx + 7)):
                d = abs(px - nx) + abs(py - ny)
                if d <= rad:
                    alpha = 255 if d <= rad * 0.55 else 195
                    blend_pixel(img, px, py, (255, 255, 255, alpha))
    return img


def sprite_starburst():
    """U+E201: Crisp 96x96 8-ray pixel starburst flash with luminous hollow core."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if r < 9.0 or r > 45.8:
                continue
            ax, ay = abs(dx), abs(dy)
            card_dist = min(ax, ay)
            diag_dist = abs(ax - ay) / math.sqrt(2.0)
            alpha = 0
            if card_dist <= 3.4 and r <= 45.2:
                falloff = max(0.0, 1.0 - (r - 10.0) / 36.0)
                taper = max(0.0, 1.0 - card_dist / (3.4 * (0.35 + 0.65 * falloff)))
                alpha = max(alpha, int(round(255 * falloff * (0.35 + 0.65 * taper))))
            if diag_dist <= 2.6 and r <= 34.0:
                falloff = max(0.0, 1.0 - (r - 10.0) / 25.0)
                taper = max(0.0, 1.0 - diag_dist / (2.6 * (0.35 + 0.65 * falloff)))
                alpha = max(alpha, int(round(235 * falloff * (0.30 + 0.70 * taper))))
            # Bright inner flash ring
            if 10.4 <= r <= 16.4:
                ring = 1.0 - abs(r - 13.4) / 3.2
                alpha = max(alpha, int(round(225 * ring)))
            if alpha > 22:
                img.putpixel((x, y), (255, 255, 255, min(255, alpha)))
    return img


def sprite_shockwave():
    """U+E202: Crisp 96x96 double shockwave ring with 8 diamond spikes."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if 40.0 <= r <= 43.8:
                img.putpixel((x, y), (255, 255, 255, 248))
            elif 36.4 <= r < 40.0:
                img.putpixel((x, y), (255, 255, 255, 145))
            elif 32.6 <= r < 36.4:
                img.putpixel((x, y), (255, 255, 255, 72))
    for i in range(8):
        a = i * math.tau / 8.0
        nx, ny = c + math.cos(a) * 42.6, c + math.sin(a) * 42.6
        rad = 3.8 if i % 2 == 0 else 2.4
        for py in range(int(ny - 5), int(ny + 6)):
            for px in range(int(nx - 5), int(nx + 6)):
                d = abs(px - nx) + abs(py - ny)
                if d <= rad:
                    alpha = 255 if d <= rad * 0.6 else 185
                    blend_pixel(img, px, py, (255, 255, 255, alpha))
    return img


def sprite_armed_medallion():
    """U+E203: High-density 96x96 dark-fantasy medallion plate for the off-crosshair armed dock."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            oct_r = max(abs(dx), abs(dy), (abs(dx) + abs(dy)) * 0.72)
            d = r * 0.65 + oct_r * 0.35
            if d > 42.6:
                continue
            if d > 39.8:
                img.putpixel((x, y), WALNUT_DARK)
            elif d > 36.8:
                img.putpixel((x, y), GOLD_BRIGHT if (dx + dy) < -4.0 else GOLD)
            elif d > 34.0:
                img.putpixel((x, y), BRONZE if (dx + dy) > 4.0 else GOLD)
            elif d > 31.6:
                img.putpixel((x, y), BURGUNDY_MID)
            elif d > 29.8:
                img.putpixel((x, y), (224, 182, 96, 185))
            else:
                img.putpixel((x, y), BURGUNDY_BG)
    # 4 cardinal crystal diamond clasps (teal top/bottom, bright gold left/right)
    for i in range(4):
        a = i * math.tau / 4.0
        nx, ny = c + math.cos(a) * 39.0, c + math.sin(a) * 39.0
        gem = TEAL_GEM if i % 2 == 1 else GOLD
        glint = TEAL_GLINT if i % 2 == 1 else GOLD_BRIGHT
        for py in range(int(ny - 7), int(ny + 8)):
            for px in range(int(nx - 7), int(nx + 8)):
                d = abs(px - nx) + abs(py - ny)
                if d <= 2.2:
                    blend_pixel(img, px, py, glint)
                elif d <= 4.5:
                    blend_pixel(img, px, py, gem)
                elif d <= 6.2:
                    blend_pixel(img, px, py, WALNUT_DARK)
    return img


def sprite_open_reticle():
    """U+E204: High-density 96x96 open-center crosshair reticle (inner 52x52 is 100% transparent)."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for sx in (-1, 1):
        for sy in (-1, 1):
            for t in range(14):
                for ox, oy, col in (
                    (41 - t, 43, (24, 16, 12, 195)),
                    (43, 41 - t, (24, 16, 12, 195)),
                    (41 - t, 42, (24, 16, 12, 175)),
                    (42, 41 - t, (24, 16, 12, 175)),
                    (40 - t, 41, (255, 238, 175, 250)),
                    (41, 40 - t, (255, 238, 175, 250)),
                    (40 - t, 40, (255, 248, 212, 245)),
                    (40, 40 - t, (255, 248, 212, 245)),
                    (39 - t, 39, (255, 255, 244, 225)),
                    (39, 39 - t, (255, 255, 244, 225)),
                ):
                    if t >= 12 and ox < 29 and oy < 29:
                        continue
                    px = int(round(c + sx * ox))
                    py = int(round(c + sy * oy))
                    blend_pixel(img, px, py, col)
            # Crisp teal-white diamond glint at each outer corner
            for dx in range(-2, 3):
                for dy in range(-2, 3):
                    d = abs(dx) + abs(dy)
                    if d <= 2:
                        px = int(round(c + sx * (42 + dx)))
                        py = int(round(c + sy * (42 + dy)))
                        col = (255, 255, 255, 255) if d <= 1 else (140, 245, 250, 230)
                        blend_pixel(img, px, py, col)
    # 4 delicate cardinal sight ticks (r = 36..43) guiding the eye to the open crosshair center
    for i in range(4):
        a = i * math.tau / 4.0
        for step in range(36, 44):
            cx_t = c + math.cos(a) * step
            cy_t = c + math.sin(a) * step
            alpha = 240 if 38 <= step <= 41 else 150
            for off in (-0.5, 0.5):
                px = int(round(cx_t - math.sin(a) * off))
                py = int(round(cy_t + math.cos(a) * off))
                blend_pixel(img, px, py, (255, 250, 220, alpha))
    # Safety guarantee: inner 52x52 box around center MUST be completely empty!
    for y in range(22, 74):
        for x in range(22, 74):
            assert img.getpixel((x, y))[3] == 0, f"Reticle leaked into crosshair center at ({x},{y})"
    return img


def sprite_orbit_sparkles():
    """U+E205: High-density 96x96 counter-rotating 4-point pixel stars and sparkle trails."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for i in range(4):
        a = i * math.tau / 4.0 + math.pi / 4.0
        nx, ny = c + math.cos(a) * 41.2, c + math.sin(a) * 41.2
        # Crisp 4-point star
        for d in range(-4, 5):
            alpha = 255 if d == 0 else (230 if abs(d) == 1 else (175 if abs(d) == 2 else (115 if abs(d) == 3 else 65)))
            blend_pixel(img, int(round(nx + d)), int(round(ny)), (255, 255, 255, alpha))
            blend_pixel(img, int(round(nx)), int(round(ny + d)), (255, 255, 255, alpha))
        for sx in (-1, 1):
            for sy in (-1, 1):
                blend_pixel(img, int(round(nx + sx)), int(round(ny + sy)), (255, 255, 255, 190))
        # Trailing dust dots behind each star
        for a_off, radius, alpha, dot_r in (
            (-0.18, 40.0, 210, 1.3),
            (-0.34, 39.2, 155, 1.1),
            (-0.50, 38.4, 95, 0.8),
        ):
            tx, ty = c + math.cos(a + a_off) * radius, c + math.sin(a + a_off) * radius
            for py in range(int(ty - 2), int(ty + 3)):
                for px in range(int(tx - 2), int(tx + 3)):
                    if math.hypot(px - tx, py - ty) <= dot_r:
                        blend_pixel(img, px, py, (255, 255, 255, alpha))
    return img


def sprite_selection_aura():
    """U+E206: High-density 96x96 octagonal glow halo framing the hovered slot."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = abs(x - c), abs(y - c)
            oct_r = max(dx, dy, (dx + dy) * 0.72)
            if 36.8 <= oct_r <= 41.0:
                img.putpixel((x, y), (255, 255, 255, 232))
            elif 33.4 <= oct_r < 36.8:
                img.putpixel((x, y), (255, 255, 255, 118))
            elif 41.0 < oct_r <= 44.2:
                img.putpixel((x, y), (255, 255, 255, 85))
    for sx in (-1, 1):
        for sy in (-1, 1):
            nx, ny = c + sx * 32.5, c + sy * 32.5
            for py in range(int(ny - 4), int(ny + 5)):
                for px in range(int(nx - 4), int(nx + 5)):
                    d = abs(px - nx) + abs(py - ny)
                    if d <= 3.8:
                        alpha = 255 if d <= 2.0 else 190
                        blend_pixel(img, px, py, (255, 255, 255, alpha))
    return img


def sprite_ring_shimmer():
    """U+E207: High-density 96x96 dual crescent energy sweep gliding around the outer ring rim."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if not (40.2 <= r <= 45.4):
                continue
            ang = math.atan2(dy, dx) % math.pi
            if ang < 1.25:
                tail = 1.0 - ang / 1.25
                radial = 1.0 - abs(r - 42.8) / 2.7
                alpha = int(round(242 * (tail ** 1.35) * max(0.0, radial)))
                if alpha > 20:
                    img.putpixel((x, y), (255, 255, 255, min(255, alpha)))
    # Leading bright spark heads on both opposite arcs
    for a in (0.0, math.pi):
        nx, ny = c + math.cos(a) * 42.8, c + math.sin(a) * 42.8
        for py in range(int(ny - 3), int(ny + 4)):
            for px in range(int(nx - 3), int(nx + 4)):
                d = abs(px - nx) + abs(py - ny)
                if d <= 2.8:
                    blend_pixel(img, px, py, (255, 255, 255, 255 if d <= 1.4 else 200))
    return img


def sprite_ring_retract():
    """U+E208: Ornate outer ring silhouette for smooth high-FPS shrink-out on confirm."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            # Outer bronze-gold ring matching the action-ring wheel silhouette
            if 38.5 <= r <= 41.5:
                img.putpixel((x, y), (255, 240, 198, 225))
            elif 35.8 <= r < 38.5 or 41.5 < r <= 43.2:
                img.putpixel((x, y), (218, 174, 96, 130))
            elif 26.8 <= r <= 28.4:
                img.putpixel((x, y), (240, 212, 152, 160))
    # 8 small slot socket beads around the ring
    for i in range(8):
        a = i * math.tau / 8.0
        nx, ny = c + math.cos(a) * 33.4, c + math.sin(a) * 33.4
        for py in range(int(ny - 4), int(ny + 5)):
            for px in range(int(nx - 4), int(nx + 5)):
                d = math.hypot(px - nx, py - ny)
                if 2.0 <= d <= 3.6:
                    blend_pixel(img, px, py, (255, 232, 170, 210))
    return img


def build_vfx_atlas():
    sprites = [
        sprite_arcane_halo(),
        sprite_starburst(),
        sprite_shockwave(),
        sprite_armed_medallion(),
        sprite_open_reticle(),
        sprite_orbit_sparkles(),
        sprite_selection_aura(),
        sprite_ring_shimmer(),
        sprite_ring_retract(),
    ]
    atlas = Image.new("RGBA", (VFX_SIZE * len(sprites), VFX_SIZE))
    for i, sp in enumerate(sprites):
        atlas.paste(sp, (i * VFX_SIZE, 0))
        # Fix advance at 49 font units (matched by \uE2FF = -49) with a GPU-discarded 1-alpha pixel.
        if atlas.getpixel(((i + 1) * VFX_SIZE - 1, VFX_SIZE - 1))[3] == 0:
            atlas.putpixel(((i + 1) * VFX_SIZE - 1, VFX_SIZE - 1), (0, 0, 0, 1))
    return atlas


def build_icon_atlas():
    tiles = json.loads((PACK / "bedrock/action-ring-icon-tiles.json").read_bytes())
    items = sorted((int(k), Image.open(BytesIO(base64.b64decode(v))).convert("RGBA")) for k, v in tiles.items())
    rows = math.ceil(len(items) / ICON_COLUMNS)
    atlas = Image.new("RGBA", (ICON_SIZE * ICON_COLUMNS, ICON_SIZE * rows))
    chars = []
    for row in range(rows):
        line = []
        for col in range(ICON_COLUMNS):
            idx = row * ICON_COLUMNS + col
            if idx < len(items):
                sprite_id, tile = items[idx]
                line.append(chr(0xE800 + sprite_id))
                if tile.size != (ICON_SIZE, ICON_SIZE):
                    tile = tile.resize((ICON_SIZE, ICON_SIZE), Image.Resampling.NEAREST)
                atlas.paste(tile, (col * ICON_SIZE, row * ICON_SIZE))
                # Fix advance at 49 font units (height 48 / 32 * 32 + 1 = 49).
                if atlas.getpixel(((col + 1) * ICON_SIZE - 1, (row + 1) * ICON_SIZE - 1))[3] == 0:
                    atlas.putpixel(((col + 1) * ICON_SIZE - 1, (row + 1) * ICON_SIZE - 1), (0, 0, 0, 1))
            else:
                line.append("\0")
        chars.append("".join(line))
    return atlas, chars


def png_bytes(img):
    buf = BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def build_outputs():
    vfx_atlas = build_vfx_atlas()
    icon_atlas, icon_chars = build_icon_atlas()
    font = {
        "providers": [
            {"type": "space", "advances": {VFX_REWIND: -49}},
            {
                "type": "bitmap",
                "file": "astralrecord:font/action_ring_vfx.png",
                "height": VFX_HEIGHT,
                "ascent": VFX_ASCENT,
                "chars": [VFX_CODEPOINTS],
            },
            {
                "type": "bitmap",
                "file": "astralrecord:font/action_ring_vfx_icons.png",
                "height": VFX_HEIGHT,
                "ascent": VFX_ASCENT,
                "chars": icon_chars,
            },
        ]
    }
    return {
        VFX_FONT: (json.dumps(font, indent=2) + "\n").encode("utf-8"),
        VFX_ATLAS: png_bytes(vfx_atlas),
        VFX_ICONS: png_bytes(icon_atlas),
    }, vfx_atlas, icon_atlas


def composite_shader_quad(canvas, sprite, cx, cy, size, rot_rad, tint_rgb, alpha, scale=2):
    """Simulate the vertex shader's rotated/scaled/tinted quad in Pillow for visual QA."""
    if alpha <= 0.01 or size <= 0.5:
        return
    clean = sprite.copy()
    if clean.getpixel((clean.width - 1, clean.height - 1))[3] <= 2:
        clean.putpixel((clean.width - 1, clean.height - 1), (0, 0, 0, 0))
    px_size = max(1, int(round(size * scale)))
    scaled = clean.resize((px_size, px_size), Image.Resampling.NEAREST)
    if abs(rot_rad) > 1e-4:
        scaled = scaled.rotate(-math.degrees(rot_rad), resample=Image.Resampling.NEAREST, expand=True)
    r_ch, g_ch, b_ch, a_ch = scaled.split()
    r_ch = r_ch.point(lambda v: min(255, int(v * tint_rgb[0])))
    g_ch = g_ch.point(lambda v: min(255, int(v * tint_rgb[1])))
    b_ch = b_ch.point(lambda v: min(255, int(v * tint_rgb[2])))
    a_ch = a_ch.point(lambda v: min(255, int(v * alpha)))
    tinted = Image.merge("RGBA", (r_ch, g_ch, b_ch, a_ch))
    ox = int(round(cx * scale - tinted.width / 2))
    oy = int(round(cy * scale - tinted.height / 2))
    canvas.alpha_composite(tinted, (ox, oy))


def render_preview(path, vfx_atlas):
    """Render a 2x3 storyboard verifying 96x96 sprites + smooth flight + armed off-crosshair state."""
    tiles = json.loads((PACK / "bedrock/action-ring-icon-tiles.json").read_bytes())
    icon = Image.open(BytesIO(base64.b64decode(tiles["6"]))).convert("RGBA")
    ring_img = Image.open(PACK / "sources/action-ring-hud/opening_7.png").convert("RGBA")
    sel_img = Image.open(PACK / "sources/action-ring-hud/selected_1.png").convert("RGBA")
    sprites = [vfx_atlas.crop((i * VFX_SIZE, 0, (i + 1) * VFX_SIZE, VFX_SIZE)) for i in range(VFX_SPRITE_COUNT)]

    scale = 2
    panel_w, panel_h = 240, 240
    sheet = Image.new("RGBA", (panel_w * scale * 3, panel_h * scale * 2), (24, 24, 30, 255))

    def draw_crosshair(panel, cx, cy):
        d = ImageDraw.Draw(panel)
        s = scale
        d.rectangle((cx * s - 7 * s, cy * s - s // 2, cx * s + 7 * s, cy * s + s // 2), fill=(255, 255, 255, 220))
        d.rectangle((cx * s - s // 2, cy * s - 7 * s, cx * s + s // 2, cy * s + 7 * s), fill=(255, 255, 255, 220))

    def flight_pos(slot, count, u):
        ang = math.tau * slot / count
        sx, sy = math.sin(ang) * 60.0, -12.0 - math.cos(ang) * 60.0
        ex, ey = 0.0, 52.0
        e = 1.0 - (1.0 - u) ** 3
        dx, dy = ex - sx, ey - sy
        length = math.hypot(dx, dy)
        if abs(sx) < 4.0 or length < 1e-3:
            px, py = 1.0, 0.0
        else:
            px, py = -dy / length, dx / length
            if px * sx < 0:
                px, py = -px, -py
        arc = math.sin(math.pi * u) * 22.0
        return sx + dx * e + px * arc, sy + dy * e + py * arc

    # Panel 0: 96x96 Sprite sheet overview (3x3 grid)
    p0 = Image.new("RGBA", (panel_w * scale, panel_h * scale), (22, 22, 28, 255))
    d0 = ImageDraw.Draw(p0)
    names = ["Halo", "Star", "Wave", "Medal", "Reticle", "Spark", "Aura", "Sweep", "Retract"]
    for i, sp in enumerate(sprites):
        gx, gy = (i % 3) * 154 + 28, (i // 3) * 142 + 40
        p0.alpha_composite(sp, (gx, gy))
        d0.text((gx + 22, gy + 100), names[i], fill=(235, 220, 175))
    d0.text((12, 10), "1. 96x96 VFX Atlas (9 pixel sprites)", fill=(250, 228, 162))
    sheet.alpha_composite(p0, (0, 0))

    stages = [
        ("2. Ring Open + Hover VFX", "hover", 0.0),
        ("3. Confirm t=0.18 (Retract + Burst)", "flight", 0.18),
        ("4. Flight t=0.42 (Arc + 3 Ghosts)", "flight", 0.42),
        ("5. Lock-In t=0.72 (Dock Burst)", "flight", 0.72),
        ("6. Armed Idle (Clear Crosshair!)", "idle", 1.0),
    ]
    gold = (1.0, 0.88, 0.54)
    teal = (0.43, 0.93, 0.96)
    warm = (1.0, 0.96, 0.84)

    for idx, (title, mode, t) in enumerate(stages, start=1):
        panel = Image.new("RGBA", (panel_w * scale, panel_h * scale), (34, 42, 34, 255))
        cx, cy = panel_w / 2.0, panel_h / 2.0
        rcx, rcy = cx, cy - 12.0
        dock_x, dock_y = cx, cy + 52.0
        slot, count = 1, 8
        ang = math.tau * slot / count
        sx, sy = rcx + math.sin(ang) * 60.0, rcy - math.cos(ang) * 60.0

        if mode == "hover":
            composite_shader_quad(panel, sprites[0], rcx, rcy, 210, 0.4, gold, 0.42, scale)
            composite_shader_quad(panel, sprites[7], rcx, rcy, 198, 0.9, teal, 0.72, scale)
            ring_scaled = ring_img.resize((192 * scale, 192 * scale), Image.Resampling.NEAREST)
            panel.alpha_composite(ring_scaled, (int((rcx - 96) * scale), int((rcy - 96) * scale)))
            composite_shader_quad(panel, sprites[0], sx, sy, 62, 0.8, gold, 0.88, scale)
            composite_shader_quad(panel, sprites[6], sx, sy, 50, 0.0, teal, 0.82, scale)
            sel_scaled = sel_img.resize((192 * scale, 192 * scale), Image.Resampling.NEAREST)
            panel.alpha_composite(sel_scaled, (int((rcx - 96) * scale), int((rcy - 96) * scale)))
            composite_shader_quad(panel, icon, sx, sy, 36, 0.0, (1.0, 1.0, 1.0), 1.0, scale)
        elif mode == "flight":
            # Smooth retracting outer ring (t = 0..0.38)
            if t < 0.38:
                rt = t / 0.38
                composite_shader_quad(panel, sprites[8], rcx, rcy, 196.0 - 116.0 * (rt * rt), rt * 0.28, warm, 0.82 * (1.0 - rt), scale)
            # Confirm slot burst (t = 0..0.68)
            if t < 0.68:
                bt = t / 0.68
                composite_shader_quad(panel, sprites[2], sx, sy, 34 + 78 * (1 - (1 - bt) ** 3), bt * 0.6, gold, (1 - bt) ** 1.4, scale)
                composite_shader_quad(panel, sprites[1], sx, sy, 28 + 68 * bt, bt * 1.6, warm, (1 - bt) ** 1.7, scale)
            # Reticle lock-in around crosshair (t = 0..0.62)
            ru = min(1.0, t / 0.62)
            re = 1.0 - (1.0 - ru) ** 3
            composite_shader_quad(panel, sprites[4], cx, cy, 78 - 34 * re, (1 - re) * 0.785, gold, 0.45 + 0.47 * re, scale)
            # Dock medallion + halo + sparkles pop-in
            if t > 0.30:
                ht = min(1.0, (t - 0.30) / 0.38)
                he = 1.0 - (1.0 - ht) ** 3
                composite_shader_quad(panel, sprites[0], dock_x, dock_y, 62 * (0.55 + 0.45 * he), ht * 1.4, teal, 0.85 * he, scale)
            if t > 0.34:
                st = min(1.0, (t - 0.34) / 0.38)
                se = 1.0 - (1.0 - st) ** 3
                composite_shader_quad(panel, sprites[5], dock_x, dock_y, 68 * (0.60 + 0.40 * se), -st * 1.4, teal, 0.92 * se, scale)
            if t > 0.24:
                mt = min(1.0, (t - 0.24) / 0.38)
                me = 1.0 - (1.0 - mt) ** 3
                bounce = math.sin(math.pi * mt) * 3.5
                composite_shader_quad(panel, sprites[3], dock_x, dock_y, 54 * (0.35 + 0.65 * me) + bounce, 0.0, (1.0, 1.0, 1.0), me, scale)
            # 3 trailing ghosts + main flying icon (u = t / 0.62)
            u = min(1.0, t / 0.62)
            for ghost, dt, tint, galpha in ((3, 0.165, teal, 0.32), (2, 0.10, gold, 0.48), (1, 0.045, warm, 0.68)):
                gt = u - dt
                if gt > 0.0 and t < 0.74:
                    fade = max(0.0, 1.0 - max(0.0, (t - 0.56) / 0.18))
                    gx, gy = flight_pos(slot, count, min(1.0, gt))
                    composite_shader_quad(panel, icon, cx + gx, cy + gy, 34 * (1 - 0.07 * ghost), 0.0, tint, galpha * fade * (1 - 0.35 * min(1.0, gt)), scale)
            fx, fy = flight_pos(slot, count, u)
            pop = 36 - 4 * (1 - (1 - u) ** 3) + 8 * math.sin(math.pi * u)
            composite_shader_quad(panel, icon, cx + fx, cy + fy, pop, 0.0, (1.0, 1.0, 1.0), 1.0, scale)
            if t >= 0.58:
                lt = min(1.0, (t - 0.58) / 0.415)
                composite_shader_quad(panel, sprites[2], dock_x, dock_y, 26 + 66 * (1 - (1 - lt) ** 3), lt * 0.45, teal, (1.0 - lt) ** 1.4, scale)
                composite_shader_quad(panel, sprites[1], dock_x, dock_y, 24 + 60 * lt, lt * 1.4, warm, (1.0 - lt) ** 1.6, scale)
        else:
            composite_shader_quad(panel, sprites[4], cx, cy, 44, 0.0, gold, 0.92, scale)
            composite_shader_quad(panel, sprites[0], dock_x, dock_y, 62, 0.55, gold, 0.85, scale)
            composite_shader_quad(panel, sprites[5], dock_x, dock_y, 68, -0.75, teal, 0.92, scale)
            composite_shader_quad(panel, sprites[3], dock_x, dock_y, 54, 0.0, (1.0, 1.0, 1.0), 1.0, scale)
            composite_shader_quad(panel, icon, dock_x, dock_y, 32, 0.0, (1.0, 1.0, 1.0), 1.0, scale)

        draw_crosshair(panel, cx, cy)
        dp = ImageDraw.Draw(panel)
        dp.text((12, 10), title, fill=(250, 228, 162))
        col, row = idx % 3, idx // 3
        sheet.alpha_composite(panel, (col * panel_w * scale, row * panel_h * scale))

    path.parent.mkdir(parents=True, exist_ok=True)
    sheet.convert("RGB").save(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--preview", type=Path)
    args = parser.parse_args()
    outputs, vfx_atlas, _ = build_outputs()
    for path, data in outputs.items():
        actual = path.read_bytes() if path.exists() else b""
        if path.suffix == ".json":
            actual = actual.replace(b"\r\n", b"\n")
        if actual != data:
            if actual and path.suffix == ".png":
                with Image.open(BytesIO(actual)) as old, Image.open(BytesIO(data)) as new:
                    if old.mode == new.mode and old.size == new.size and old.tobytes() == new.tobytes():
                        continue
            if args.check:
                parser.exit(1, f"Generated output differs: {path}\n")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    if args.preview:
        render_preview(args.preview, vfx_atlas)
    print("Action ring VFX atlas & font verified.")


if __name__ == "__main__":
    main()
