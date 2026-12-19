"""スキル詠唱・発動サブタイトルHUD用のテクスチャとフォント定義を生成する。"""

from __future__ import annotations

import json
import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
FONT_PATH = ROOT / "assets" / "astralrecord" / "font" / "skill_cast.json"
TEXTURE_DIR = ROOT / "assets" / "astralrecord" / "textures" / "font" / "skill_cast"
VERSION_PATH = ROOT / "versions" / "skill-cast-hud-version.txt"

BAR_STEPS = 24
BAR_W = 168
BAR_H = 20


def clamp(v: float, lo: float = 0.0, hi: float = 1.0) -> float:
    return max(lo, min(hi, v))


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def lerp_rgb(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = clamp(t)
    return (
        int(round(lerp(c1[0], c2[0], t))),
        int(round(lerp(c1[1], c2[1], t))),
        int(round(lerp(c1[2], c2[2], t))),
    )


def blend_pixel(img: Image.Image, x: int, y: int, rgba: tuple[int, int, int, int]) -> None:
    if x < 0 or y < 0 or x >= img.width or y >= img.height:
        return
    sr, sg, sb, sa = rgba
    if sa <= 0:
        return
    dr, dg, db, da = img.getpixel((x, y))
    if sa >= 255 or da == 0:
        img.putpixel((x, y), (sr, sg, sb, sa))
        return
    a = sa / 255.0
    da_f = da / 255.0
    out_a = a + da_f * (1.0 - a)
    if out_a <= 0:
        return
    r = int(round((sr * a + dr * da_f * (1.0 - a)) / out_a))
    g = int(round((sg * a + dg * da_f * (1.0 - a)) / out_a))
    b = int(round((sb * a + db * da_f * (1.0 - a)) / out_a))
    img.putpixel((x, y), (r, g, b, int(round(out_a * 255))))


def draw_diamond(img: Image.Image, cx: float, cy: float, rx: float, ry: float,
                 core_rgb: tuple[int, int, int], edge_rgb: tuple[int, int, int], max_a: int = 255) -> None:
    x0 = max(0, int(math.floor(cx - rx - 1)))
    x1 = min(img.width - 1, int(math.ceil(cx + rx + 1)))
    y0 = max(0, int(math.floor(cy - ry - 1)))
    y1 = min(img.height - 1, int(math.ceil(cy + ry + 1)))
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            d = abs(x - cx) / max(rx, 0.01) + abs(y - cy) / max(ry, 0.01)
            if d <= 1.0:
                t = clamp(d)
                rgb = lerp_rgb(core_rgb, edge_rgb, t)
                alpha = int(round(max_a * clamp(1.0 - max(0.0, (d - 0.72) / 0.28))))
                blend_pixel(img, x, y, (*rgb, alpha))


def render_cast_bar(step: int) -> Image.Image:
    """進捗 0..BAR_STEPS の詠唱バー（168x20）を描画する。"""
    img = Image.new("RGBA", (BAR_W, BAR_H), (0, 0, 0, 0))
    ratio = step / BAR_STEPS

    # バー本体領域（両端に装飾キャップ用余白を確保）
    left_x = 12
    right_x = BAR_W - 13
    top_y = 5
    bot_y = 14
    mid_y = (top_y + bot_y) / 2.0

    # 外側の柔らかなドロップシャドウ
    for y in range(top_y - 2, bot_y + 3):
        for x in range(left_x - 3, right_x + 4):
            dx = max(left_x - x, 0, x - right_x)
            dy = max(top_y - y, 0, y - bot_y)
            dist = math.hypot(dx, dy)
            if dist <= 3.0:
                a = int(round(125 * (1.0 - dist / 3.2)))
                blend_pixel(img, x, y, (8, 12, 24, a))

    # 装飾フレーム背景（深い夜空色の半透明）
    for y in range(top_y, bot_y + 1):
        for x in range(left_x, right_x + 1):
            t_y = (y - top_y) / max(1, bot_y - top_y)
            bg = lerp_rgb((16, 22, 38), (10, 14, 26), t_y)
            blend_pixel(img, x, y, (*bg, 225))

    # 上下左右の枠線（アンティークゴールド＋内縁ハイライト）
    gold_top = (228, 198, 132)
    gold_bot = (146, 114, 64)
    inner_trim = (44, 62, 92)
    for x in range(left_x, right_x + 1):
        edge_t = abs((x - (left_x + right_x) / 2.0) / ((right_x - left_x) / 2.0))
        top_c = lerp_rgb((252, 228, 168), gold_top, edge_t * 0.7)
        bot_c = lerp_rgb((184, 148, 88), gold_bot, edge_t * 0.8)
        blend_pixel(img, x, top_y, (*top_c, 245))
        blend_pixel(img, x, bot_y, (*bot_c, 240))
        blend_pixel(img, x, top_y + 1, (*inner_trim, 190))
        blend_pixel(img, x, bot_y - 1, (22, 30, 48, 210))
    for y in range(top_y, bot_y + 1):
        t_y = (y - top_y) / max(1, bot_y - top_y)
        side_c = lerp_rgb(gold_top, gold_bot, t_y)
        blend_pixel(img, left_x, y, (*side_c, 240))
        blend_pixel(img, right_x, y, (*side_c, 240))

    # 内部バー塗りつぶし領域
    fill_x0 = left_x + 2
    fill_x1 = right_x - 2
    fill_y0 = top_y + 2
    fill_y1 = bot_y - 2
    inner_w = fill_x1 - fill_x0 + 1
    filled_px = int(round(inner_w * ratio))

    # 25% / 50% / 75% の控えめな目盛り
    for frac in (0.25, 0.50, 0.75):
        tx = fill_x0 + int(round(inner_w * frac))
        for y in range(fill_y0, fill_y1 + 1):
            blend_pixel(img, tx, y, (72, 96, 132, 110))

    if filled_px > 0:
        tip_x = fill_x0 + filled_px - 1
        for x in range(fill_x0, tip_x + 1):
            u = (x - fill_x0) / max(1, inner_w - 1)
            # 左（深いアストラルシアン）→中央（鮮やかなアクア）→終端（金白）
            if u < 0.72:
                base = lerp_rgb((36, 148, 232), (88, 238, 255), u / 0.72)
            else:
                base = lerp_rgb((88, 238, 255), (255, 238, 178), (u - 0.72) / 0.28)
            for y in range(fill_y0, fill_y1 + 1):
                v = (y - fill_y0) / max(1, fill_y1 - fill_y0)
                # 上半分に光沢ハイライト、下端に深い陰影
                if v < 0.35:
                    col = lerp_rgb((235, 252, 255), base, v / 0.35 * 0.65)
                elif v > 0.75:
                    col = lerp_rgb(base, (18, 72, 136), (v - 0.75) / 0.25 * 0.6)
                else:
                    col = base
                blend_pixel(img, x, y, (*col, 250))

        # 先端のグロー演出（詠唱進行の勢いを強調）
        for dy in range(-4, 5):
            for dx in range(-5, 4):
                d = math.hypot(dx / 4.2, dy / 3.4)
                if d <= 1.0:
                    glow_a = int(round(190 * (1.0 - d) ** 1.6))
                    glow_c = lerp_rgb((255, 252, 230), (110, 238, 255), d)
                    blend_pixel(img, tip_x + dx, int(round(mid_y)) + dy, (*glow_c, glow_a))
        for y in range(fill_y0, fill_y1 + 1):
            blend_pixel(img, tip_x, y, (255, 252, 235, 255))

    # 両端のダイヤ装飾キャップ
    for cap_x, lit in ((left_x - 3, filled_px > 0), (right_x + 3, step == BAR_STEPS)):
        core = (255, 246, 196) if lit else (220, 192, 128)
        edge = (96, 224, 255) if lit else (128, 98, 52)
        draw_diamond(img, cap_x, mid_y, 5.2, 5.2, (20, 26, 42), (10, 14, 24), 210)
        draw_diamond(img, cap_x, mid_y, 4.0, 4.0, core, edge, 255)
        blend_pixel(img, cap_x, int(round(mid_y)), (255, 255, 248, 255))

    # 装飾エンドテール（両端に伸びる細い金線）
    for offset in range(1, 7):
        a = int(round(200 * (1.0 - offset / 7.0)))
        blend_pixel(img, left_x - 7 - offset, int(round(mid_y)), (214, 184, 118, a))
        blend_pixel(img, right_x + 7 + offset, int(round(mid_y)), (214, 184, 118, a))

    return img


def render_activation_banner() -> Image.Image:
    """スキル発動時の装飾ライン＋中央アストラル紋章（168x20）を描画する。"""
    img = Image.new("RGBA", (BAR_W, BAR_H), (0, 0, 0, 0))
    cx = (BAR_W - 1) / 2.0
    cy = 9.5

    # 柔らかな水平オーラグロー
    for y in range(2, BAR_H - 2):
        for x in range(8, BAR_W - 8):
            nx = abs(x - cx) / (BAR_W * 0.44)
            ny = abs(y - cy) / 5.5
            if nx < 1.0 and ny < 1.0:
                falloff = ((1.0 - nx) ** 1.3) * ((1.0 - ny) ** 2.2)
                rgb = lerp_rgb((255, 232, 150), (96, 224, 255), nx * 0.85)
                blend_pixel(img, x, y, (*rgb, int(round(135 * falloff))))

    # テーパーする二重の金線オーナメント
    for x in range(12, BAR_W - 12):
        nx = abs(x - cx) / (BAR_W * 0.43)
        if nx >= 1.0:
            continue
        a = int(round(245 * (1.0 - nx ** 1.8)))
        line_c = lerp_rgb((255, 246, 206), (222, 180, 96), nx)
        blend_pixel(img, x, 9, (*line_c, a))
        blend_pixel(img, x, 10, (*lerp_rgb((248, 220, 146), (168, 128, 62), nx), int(a * 0.85)))
        if nx < 0.62:
            sub_a = int(round(140 * (1.0 - nx / 0.62)))
            blend_pixel(img, x, 7, (124, 236, 255, sub_a))
            blend_pixel(img, x, 12, (124, 236, 255, sub_a))

    # 左右の小さな装飾菱形
    for dx in (-26, 26):
        draw_diamond(img, cx + dx, cy, 3.2, 3.2, (255, 246, 200), (112, 230, 255), 240)

    # 中央の輝星紋章
    draw_diamond(img, cx, cy, 8.5, 7.5, (255, 252, 232), (96, 228, 255), 140)
    draw_diamond(img, cx, cy, 5.5, 5.5, (255, 248, 214), (232, 186, 86), 255)
    draw_diamond(img, cx, cy, 2.5, 2.5, (255, 255, 255), (255, 248, 210), 255)
    return img


def render_cast_orb_icon() -> Image.Image:
    """詠唱中サブタイトル左端の魔導紋章アイコン（18x18）。"""
    img = Image.new("RGBA", (18, 18), (0, 0, 0, 0))
    cx, cy = 8.5, 8.5
    for y in range(18):
        for x in range(18):
            r = math.hypot(x - cx, y - cy)
            if 5.2 <= r <= 7.8:
                ring_t = abs(r - 6.5) / 1.3
                a = int(round(235 * (1.0 - ring_t)))
                col = lerp_rgb((250, 224, 148), (92, 224, 255), (x + y) / 34.0)
                blend_pixel(img, x, y, (*col, a))
            elif r < 5.2:
                a = int(round(115 * (1.0 - r / 5.2)))
                blend_pixel(img, x, y, (68, 210, 255, a))
    draw_diamond(img, cx, cy, 4.6, 4.6, (255, 252, 232), (82, 230, 255), 255)
    draw_diamond(img, cx, cy, 2.0, 2.0, (255, 255, 255), (255, 246, 198), 255)
    return img


def render_wing_icon(mirror: bool) -> Image.Image:
    """発動時サブタイトル両端の装飾ウィング（24x18）。"""
    img = Image.new("RGBA", (24, 18), (0, 0, 0, 0))
    cy = 8.5
    # 右側（スキル名の左に置く）にダイヤ、左側へ伸びる光の尾
    for x in range(2, 20):
        t = (x - 2) / 17.0
        a = int(round(235 * (t ** 0.9)))
        col = lerp_rgb((94, 224, 255), (255, 234, 162), t)
        blend_pixel(img, x, 8, (*col, a))
        blend_pixel(img, x, 9, (*lerp_rgb((66, 188, 235), (218, 176, 86), t), int(a * 0.85)))
        if t > 0.35:
            spread = int(round((t - 0.35) * 4.5))
            wing_a = int(round(170 * (t - 0.35) / 0.65))
            blend_pixel(img, x, 8 - spread, (244, 214, 134, wing_a))
            blend_pixel(img, x, 9 + spread, (244, 214, 134, wing_a))
    draw_diamond(img, 19.0, cy, 3.8, 3.8, (255, 252, 236), (242, 198, 96), 255)
    draw_diamond(img, 19.0, cy, 1.8, 1.8, (255, 255, 255), (255, 248, 216), 255)
    return img.transpose(Image.FLIP_LEFT_RIGHT) if mirror else img


def render_timer_icon() -> Image.Image:
    """残り時間横の小さなアストラル砂時計・ダイヤアクセント（14x18）。"""
    img = Image.new("RGBA", (14, 18), (0, 0, 0, 0))
    draw_diamond(img, 6.5, 8.5, 4.4, 5.4, (255, 242, 176), (214, 162, 68), 245)
    draw_diamond(img, 6.5, 8.5, 2.2, 2.8, (255, 255, 244), (255, 236, 160), 255)
    return img


def main() -> None:
    TEXTURE_DIR.mkdir(parents=True, exist_ok=True)
    FONT_PATH.parent.mkdir(parents=True, exist_ok=True)
    VERSION_PATH.parent.mkdir(parents=True, exist_ok=True)

    providers: list[dict] = [
        {
            "type": "space",
            "advances": {
                " ": 3,
                "\uE60F": 2,
            },
        }
    ]

    # インラインアイコン（サブタイトル内で使用: height=9, ascent=8）
    icons = [
        ("icon_cast_orb.png", 0xE600, render_cast_orb_icon()),
        ("icon_wing_left.png", 0xE601, render_wing_icon(False)),
        ("icon_wing_right.png", 0xE602, render_wing_icon(True)),
        ("icon_timer.png", 0xE603, render_timer_icon()),
    ]
    for filename, codepoint, image in icons:
        image.save(TEXTURE_DIR / filename, optimize=True)
        providers.append(
            {
                "type": "bitmap",
                "file": f"astralrecord:font/skill_cast/{filename}",
                "height": 9,
                "ascent": 8,
                "chars": [chr(codepoint)],
            }
        )

    # 詠唱バー 25フレーム（タイトル領域に描画し、負の ascent でサブタイトル直下へ配置）
    for step in range(BAR_STEPS + 1):
        filename = f"bar_{step:02d}.png"
        render_cast_bar(step).save(TEXTURE_DIR / filename, optimize=True)
        providers.append(
            {
                "type": "bitmap",
                "file": f"astralrecord:font/skill_cast/{filename}",
                "height": 5,
                "ascent": -11,
                "chars": [chr(0xE610 + step)],
            }
        )

    # スキル発動時の装飾ライン＋中央紋章（サブタイトル直下）
    banner_name = "activation_banner.png"
    render_activation_banner().save(TEXTURE_DIR / banner_name, optimize=True)
    providers.append(
        {
            "type": "bitmap",
            "file": f"astralrecord:font/skill_cast/{banner_name}",
            "height": 5,
            "ascent": -11,
            "chars": [chr(0xE629)],
        }
    )

    FONT_PATH.write_text(json.dumps({"providers": providers}, indent=2) + "\n", encoding="utf-8", newline="\n")
    VERSION_PATH.write_text("1", encoding="utf-8", newline="\n")
    print(f"Generated {len(icons) + BAR_STEPS + 2} textures and {FONT_PATH}")


if __name__ == "__main__":
    main()
