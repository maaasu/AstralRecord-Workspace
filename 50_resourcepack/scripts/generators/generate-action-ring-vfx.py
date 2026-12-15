#!/usr/bin/env python3
"""Generate and preview the shader-driven Java action-ring VFX atlas and font."""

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

VFX_SIZE = 48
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

VFX_CODEPOINTS = "".join(chr(0xE200 + i) for i in range(8))


def put_sym(img, cx, cy, dx, dy, color, mode=8):
    """Plot pixel symmetrically (4-way or 8-way) around integer center."""
    pts = [(dx, dy), (-dx, dy), (dx, -dy), (-dx, -dy)]
    if mode == 8:
        pts += [(dy, dx), (-dy, dx), (dy, -dx), (-dy, -dx)]
    w, h = img.size
    for px, py in pts:
        x, y = int(round(cx + px)), int(round(cy + py))
        if 0 <= x < w and 0 <= y < h:
            img.putpixel((x, y), color)


def blend_pixel(img, x, y, color):
    if 0 <= x < img.width and 0 <= y < img.height:
        base = img.getpixel((x, y))
        if color[3] >= base[3]:
            img.putpixel((x, y), color)


def sprite_arcane_halo():
    """U+E200: Crisp pixel-art concentric arcane rune ring with 8 diamond nodes."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            ang = math.atan2(dy, dx)
            # Outer delicate filigree ring
            if 19.6 <= r <= 21.1:
                sector = abs(math.sin(ang * 4.0))
                alpha = 215 if sector > 0.35 else 110
                img.putpixel((x, y), (255, 255, 255, alpha))
            # Inner dashed rune circle
            elif 15.6 <= r <= 16.8:
                dash = math.sin(ang * 8.0)
                if dash > -0.1:
                    img.putpixel((x, y), (255, 255, 255, 165))
            # Subtle inner energy halo ring
            elif 12.6 <= r <= 13.4:
                if math.cos(ang * 8.0) > 0.35:
                    img.putpixel((x, y), (255, 255, 255, 90))
    # 8 crisp pixel diamonds on outer ring
    for i in range(8):
        a = i * math.tau / 8.0
        nx, ny = c + math.cos(a) * 20.4, c + math.sin(a) * 20.4
        rad = 2.4 if i % 2 == 0 else 1.7
        for py in range(int(ny - 3), int(ny + 4)):
            for px in range(int(nx - 3), int(nx + 4)):
                d = abs(px - nx) + abs(py - ny)
                if d <= rad:
                    alpha = 255 if d <= rad * 0.55 else 195
                    blend_pixel(img, px, py, (255, 255, 255, alpha))
    return img


def sprite_starburst():
    """U+E201: Crisp 8-ray pixel starburst flash with luminous hollow core."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if r < 4.5 or r > 22.8:
                continue
            ax, ay = abs(dx), abs(dy)
            # Cardinal long rays
            card_dist = min(ax, ay)
            # Diagonal medium rays
            diag_dist = abs(ax - ay) / math.sqrt(2.0)
            alpha = 0
            if card_dist <= 1.8 and r <= 22.5:
                falloff = max(0.0, 1.0 - (r - 5.0) / 18.0)
                core = 1.0 if card_dist <= 0.7 else 0.55
                alpha = max(alpha, int(round(255 * falloff * core)))
            if diag_dist <= 1.4 and r <= 16.5:
                falloff = max(0.0, 1.0 - (r - 5.0) / 12.0)
                core = 0.9 if diag_dist <= 0.6 else 0.45
                alpha = max(alpha, int(round(255 * falloff * core)))
            # Bright inner flash ring
            if 5.2 <= r <= 8.2:
                ring = 1.0 - abs(r - 6.7) / 1.7
                alpha = max(alpha, int(round(215 * ring)))
            if alpha > 24:
                img.putpixel((x, y), (255, 255, 255, min(255, alpha)))
    return img


def sprite_shockwave():
    """U+E202: Crisp pixel-art double shockwave ring with cardinal diamond tips."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if 19.6 <= r <= 21.8:
                img.putpixel((x, y), (255, 255, 255, 245))
            elif 17.6 <= r < 19.6:
                img.putpixel((x, y), (255, 255, 255, 130))
            elif 15.8 <= r < 17.6:
                img.putpixel((x, y), (255, 255, 255, 65))
    for i in range(4):
        a = i * math.tau / 4.0
        nx, ny = c + math.cos(a) * 21.2, c + math.sin(a) * 21.2
        for py in range(int(ny - 2), int(ny + 3)):
            for px in range(int(nx - 2), int(nx + 3)):
                d = abs(px - nx) + abs(py - ny)
                if d <= 2.1:
                    blend_pixel(img, px, py, (255, 255, 255, 255))
    return img


def sprite_armed_medallion():
    """U+E203: Ornate dark-fantasy pixel-art medallion plate for the off-crosshair armed dock."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            # Octagonal-blended distance for a crisp chamfered fantasy silhouette
            oct_r = max(abs(dx), abs(dy), (abs(dx) + abs(dy)) * 0.72)
            d = r * 0.65 + oct_r * 0.35
            if d > 21.2:
                continue
            if d > 19.7:
                img.putpixel((x, y), WALNUT_DARK)
            elif d > 18.2:
                # Top-left bright gold highlight, bottom-right warm bronze bevel
                img.putpixel((x, y), GOLD_BRIGHT if (dx + dy) < -2.0 else GOLD)
            elif d > 16.8:
                img.putpixel((x, y), BRONZE if (dx + dy) > 2.0 else GOLD)
            elif d > 15.6:
                img.putpixel((x, y), BURGUNDY_MID)
            elif d > 14.6:
                img.putpixel((x, y), (218, 174, 88, 175))
            else:
                img.putpixel((x, y), BURGUNDY_BG)
    # 4 cardinal crystal diamond clasps (teal top/bottom, bright gold left/right)
    for i in range(4):
        a = i * math.tau / 4.0
        nx, ny = c + math.cos(a) * 19.4, c + math.sin(a) * 19.4
        gem = TEAL_GEM if i % 2 == 1 else GOLD
        glint = TEAL_GLINT if i % 2 == 1 else GOLD_BRIGHT
        for py in range(int(ny - 3), int(ny + 4)):
            for px in range(int(nx - 3), int(nx + 4)):
                d = abs(px - nx) + abs(py - ny)
                if d <= 1.2:
                    blend_pixel(img, px, py, glint)
                elif d <= 2.3:
                    blend_pixel(img, px, py, gem)
                elif d <= 3.1:
                    blend_pixel(img, px, py, WALNUT_DARK)
    return img


def sprite_open_reticle():
    """U+E204: Open-center crosshair targeting reticle (inner 26x26 is 100% transparent)."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    # 4 crisp corner L-brackets at radius 15..20 with subtle dark outline for sky/snow contrast.
    for sx in (-1, 1):
        for sy in (-1, 1):
            for t in range(7):
                for ox, oy, col in (
                    (20 - t, 21, (24, 16, 12, 190)),
                    (21, 20 - t, (24, 16, 12, 190)),
                    (20 - t, 20, (255, 238, 175, 250)),
                    (20, 20 - t, (255, 238, 175, 250)),
                    (19 - t, 19, (255, 255, 240, 225)),
                    (19, 19 - t, (255, 255, 240, 225)),
                ):
                    if t == 6 and ox < 14 and oy < 14:
                        continue
                    px = int(round(c + sx * ox))
                    py = int(round(c + sy * oy))
                    blend_pixel(img, px, py, col)
            # Crisp teal-white diamond glint at each outer corner
            for dx in range(-1, 2):
                for dy in range(-1, 2):
                    if abs(dx) + abs(dy) <= 1:
                        px = int(round(c + sx * (21 + dx)))
                        py = int(round(c + sy * (21 + dy)))
                        col = (255, 255, 255, 255) if dx == 0 and dy == 0 else (140, 245, 250, 235)
                        blend_pixel(img, px, py, col)
    # 4 delicate cardinal sight ticks (r = 18..21) guiding the eye to the open crosshair center
    for i in range(4):
        a = i * math.tau / 4.0
        for step in (18, 19, 20, 21):
            px = int(round(c + math.cos(a) * step))
            py = int(round(c + math.sin(a) * step))
            alpha = 235 if step in (19, 20) else 145
            blend_pixel(img, px, py, (255, 250, 220, alpha))
    # Safety guarantee: inner 26x26 box around center MUST be completely empty!
    for y in range(11, 37):
        for x in range(11, 37):
            assert img.getpixel((x, y))[3] == 0, f"Reticle leaked into crosshair center at ({x},{y})"
    return img


def sprite_orbit_sparkles():
    """U+E205: Counter-rotating 4-point pixel stars and sparkle dust."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for i in range(4):
        a = i * math.tau / 4.0 + math.pi / 4.0
        nx, ny = c + math.cos(a) * 20.5, c + math.sin(a) * 20.5
        # Crisp 4-point star
        for d in range(-2, 3):
            alpha = 255 if d == 0 else (210 if abs(d) == 1 else 120)
            blend_pixel(img, int(round(nx + d)), int(round(ny)), (255, 255, 255, alpha))
            blend_pixel(img, int(round(nx)), int(round(ny + d)), (255, 255, 255, alpha))
        # Trailing dust dots behind each star
        for step, a_off, alpha in ((1, -0.22, 185), (2, -0.42, 115)):
            tx, ty = c + math.cos(a + a_off) * 19.5, c + math.sin(a + a_off) * 19.5
            blend_pixel(img, int(round(tx)), int(round(ty)), (255, 255, 255, alpha))
    return img


def sprite_selection_aura():
    """U+E206: Crisp octagonal glow halo framing the hovered slot."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = abs(x - c), abs(y - c)
            oct_r = max(dx, dy, (dx + dy) * 0.72)
            if 18.2 <= oct_r <= 20.4:
                img.putpixel((x, y), (255, 255, 255, 225))
            elif 16.4 <= oct_r < 18.2:
                img.putpixel((x, y), (255, 255, 255, 110))
            elif 20.4 < oct_r <= 22.0:
                img.putpixel((x, y), (255, 255, 255, 80))
    # Bright corner diamond accents
    for sx in (-1, 1):
        for sy in (-1, 1):
            nx, ny = c + sx * 16.0, c + sy * 16.0
            for py in range(int(ny - 2), int(ny + 3)):
                for px in range(int(nx - 2), int(nx + 3)):
                    if abs(px - nx) + abs(py - ny) <= 2.0:
                        blend_pixel(img, px, py, (255, 255, 255, 255))
    return img


def sprite_ring_shimmer():
    """U+E207: Dual crescent energy sweep gliding around the outer ring rim."""
    img = Image.new("RGBA", (VFX_SIZE, VFX_SIZE))
    c = (VFX_SIZE - 1) / 2.0
    for y in range(VFX_SIZE):
        for x in range(VFX_SIZE):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy)
            if not (20.2 <= r <= 22.6):
                continue
            ang = math.atan2(dy, dx) % math.pi  # dual opposite arcs
            if ang < 1.15:
                # Bright leading head tapering softly along the trail
                tail = 1.0 - ang / 1.15
                radial = 1.0 - abs(r - 21.4) / 1.3
                alpha = int(round(235 * (tail ** 1.4) * max(0.0, radial)))
                if alpha > 24:
                    img.putpixel((x, y), (255, 255, 255, min(255, alpha)))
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
    # Strip the 1-alpha advance sentinel pixel (discarded by GPU alpha test < 0.1)
    if clean.getpixel((clean.width - 1, clean.height - 1))[3] <= 2:
        clean.putpixel((clean.width - 1, clean.height - 1), (0, 0, 0, 0))
    px_size = max(1, int(round(size * scale)))
    scaled = clean.resize((px_size, px_size), Image.Resampling.NEAREST)
    if abs(rot_rad) > 1e-4:
        # PIL rotates CCW for positive degrees; screen-space CW matches negative degrees.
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
    """Render a 2x3 storyboard verifying sprite sheet + hover + flight + armed off-crosshair state."""
    tiles = json.loads((PACK / "bedrock/action-ring-icon-tiles.json").read_bytes())
    icon = Image.open(BytesIO(base64.b64decode(tiles["6"]))).convert("RGBA")
    ring_img = Image.open(PACK / "sources/action-ring-hud/opening_7.png").convert("RGBA")
    sel_img = Image.open(PACK / "sources/action-ring-hud/selected_1.png").convert("RGBA")
    sprites = [vfx_atlas.crop((i * VFX_SIZE, 0, (i + 1) * VFX_SIZE, VFX_SIZE)) for i in range(8)]

    scale = 2
    panel_w, panel_h = 240, 240
    sheet = Image.new("RGBA", (panel_w * scale * 3, panel_h * scale * 2), (24, 24, 30, 255))
    draw = ImageDraw.Draw(sheet)

    def draw_crosshair(panel, cx, cy):
        d = ImageDraw.Draw(panel)
        s = scale
        # Vanilla 15x15 white crosshair
        d.rectangle((cx * s - 7 * s, cy * s - s // 2, cx * s + 7 * s, cy * s + s // 2), fill=(255, 255, 255, 220))
        d.rectangle((cx * s - s // 2, cy * s - 7 * s, cx * s + s // 2, cy * s + 7 * s), fill=(255, 255, 255, 220))

    def flight_pos(slot, count, t):
        ang = math.tau * slot / count
        sx, sy = math.sin(ang) * 60.0, -12.0 - math.cos(ang) * 60.0
        ex, ey = 0.0, 52.0
        e = 1.0 - (1.0 - t) ** 3
        dx, dy = ex - sx, ey - sy
        length = math.hypot(dx, dy)
        if abs(sx) < 4.0 or length < 1e-3:
            px, py = 1.0, 0.0
        else:
            px, py = -dy / length, dx / length
            if px * sx < 0:
                px, py = -px, -py
        arc = math.sin(math.pi * t) * 22.0
        return sx + dx * e + px * arc, sy + dy * e + py * arc

    # Panel 0: Sprite sheet overview
    p0 = Image.new("RGBA", (panel_w * scale, panel_h * scale), (22, 22, 28, 255))
    d0 = ImageDraw.Draw(p0)
    names = ["Halo", "Star", "Wave", "Medal", "Reticle", "Spark", "Aura", "Sweep"]
    for i, sp in enumerate(sprites):
        gx, gy = (i % 4) * 114 + 18, (i // 4) * 180 + 42
        big = sp.resize((96, 96), Image.Resampling.NEAREST)
        p0.alpha_composite(big, (gx, gy))
        d0.text((gx + 16, gy + 102), names[i], fill=(235, 220, 175))
    d0.text((12, 10), "1. VFX Atlas (8 pixel sprites)", fill=(250, 228, 162))
    sheet.alpha_composite(p0, (0, 0))

    # Panel 1..5: Animation storyboard
    stages = [
        ("2. Ring Open + Hover VFX", "hover", 0.0),
        ("3. Confirm t=0.20 (Slot Burst)", "flight", 0.20),
        ("4. Flight t=0.55 (Arc + Ghosts)", "flight", 0.55),
        ("5. Lock-In t=0.95 (Dock Burst)", "flight", 0.95),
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
            if t < 0.45:
                f_alpha = max(0.0, 1.0 - t / 0.45) * 0.6
                ring_scaled = ring_img.resize((192 * scale, 192 * scale), Image.Resampling.NEAREST)
                r_ch, g_ch, b_ch, a_ch = ring_scaled.split()
                ring_scaled = Image.merge("RGBA", (r_ch, g_ch, b_ch, a_ch.point(lambda v: int(v * f_alpha))))
                panel.alpha_composite(ring_scaled, (int((rcx - 96) * scale), int((rcy - 96) * scale)))
            # Confirm slot burst
            if t < 0.8:
                bt = min(1.0, t / 0.8)
                composite_shader_quad(panel, sprites[2], sx, sy, 34 + 74 * (1 - (1 - bt) ** 3), bt * 0.5, gold, (1 - bt) ** 1.4, scale)
                composite_shader_quad(panel, sprites[1], sx, sy, 28 + 64 * bt, bt * 1.4, warm, (1 - bt) ** 1.7, scale)
            # Reticle lock-in around crosshair
            re = 1.0 - (1.0 - t) ** 3
            composite_shader_quad(panel, sprites[4], cx, cy, 78 - 34 * re, (1 - re) * 0.78, gold, 0.4 + 0.6 * re, scale)
            # Dock medallion pop-in
            if t > 0.25:
                mt = min(1.0, (t - 0.25) / 0.55)
                me = 1.0 - (1.0 - mt) ** 3
                composite_shader_quad(panel, sprites[0], dock_x, dock_y, 62 * me, mt * 1.2, teal, 0.72 * me, scale)
                composite_shader_quad(panel, sprites[3], dock_x, dock_y, 54 * (0.35 + 0.65 * me), 0.0, (1.0, 1.0, 1.0), me, scale)
            # Trailing ghosts + main flying icon
            for ghost, dt, tint, galpha in ((2, 0.28, teal, 0.36), (1, 0.14, gold, 0.62)):
                gt = max(0.0, t - dt)
                if gt > 0.0:
                    gx, gy = flight_pos(slot, count, gt)
                    composite_shader_quad(panel, icon, cx + gx, cy + gy, 34 * (1 - 0.1 * ghost), 0.0, tint, galpha * (1 - 0.5 * t), scale)
            fx, fy = flight_pos(slot, count, t)
            pop = 36 - 4 * (1 - (1 - t) ** 3) + 8 * math.sin(math.pi * t)
            composite_shader_quad(panel, icon, cx + fx, cy + fy, pop, 0.0, (1.0, 1.0, 1.0), 1.0, scale)
            if t > 0.85:
                lt = (t - 0.85) / 0.15
                composite_shader_quad(panel, sprites[2], dock_x, dock_y, 26 + 60 * lt, lt * 0.4, teal, 1.0 - lt * 0.6, scale)
                composite_shader_quad(panel, sprites[1], dock_x, dock_y, 24 + 52 * lt, lt * 1.2, warm, 1.0 - lt * 0.5, scale)
        else:
            # Armed idle: open-center crosshair reticle + glowing armed dock below crosshair
            composite_shader_quad(panel, sprites[4], cx, cy, 44, 0.0, gold, 0.95, scale)
            composite_shader_quad(panel, sprites[0], dock_x, dock_y, 62, 0.55, gold, 0.82, scale)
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
