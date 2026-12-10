#!/usr/bin/env python3
"""Java版 TAB リストのダークファンタジー装飾・アニメーション・フォント定義を生成します。

Web サイトと同じ Cinzel Bold (cinzel_bold.ttf) とブランドアイコン (icon.png) を使い、
ヘッダーの上部エンブレム (8フレーム)、区切り線 (12フレーム)、フッターのフィニアル (8フレーム)、
ミニアイコン群とフォント定義 JSON を出力します。

再生成:
    python 50_resourcepack/scripts/generators/generate-tab-list.py
整合確認:
    python 50_resourcepack/scripts/generators/generate-tab-list.py --check
"""

import argparse
from io import BytesIO
import json
import math
from pathlib import Path
from PIL import Image, ImageDraw

PACK = Path(__file__).resolve().parents[2]
REPO = PACK.parent
ICON_SOURCE = REPO / "30_web/AstralRecordWeb/AstralRecordWeb/wwwroot/images/icon.png"
FONT_DIR = PACK / "assets/astralrecord/font"
TEXTURE_DIR = PACK / "assets/astralrecord/textures/font/tab_list"
VERSION_FILE = PACK / "versions/tab-list-version.txt"

HEADER_FRAMES = 8
DIVIDER_FRAMES = 12
FINIAL_FRAMES = 8

# AstralRecord ダークファンタジー・パレット (site.css / generate-menu-panel.py 準拠)
OBS = (13, 8, 4, 255)
IRON_DARK = (24, 22, 28, 255)
IRON = (42, 39, 48, 255)
GOLD_DEEP = (120, 83, 26, 255)
GOLD = (216, 178, 106, 255)
GOLD_BRIGHT = (242, 215, 150, 255)
GOLD_WHITE = (255, 246, 214, 255)
GEM_DARK = (26, 106, 120, 255)
GEM = (56, 180, 198, 255)
GEM_BRIGHT = (116, 220, 230, 255)
CRIMSON_DARK = (120, 32, 42, 255)
CRIMSON = (232, 92, 92, 255)
WHITE = (255, 255, 255, 255)


def lerp_rgba(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(4))


def load_notched_brand_icon(size=32):
    """Web サイトのブランドアイコンを角欠けの金枠付きで合成する。"""
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    if ICON_SOURCE.exists():
        src = Image.open(ICON_SOURCE).convert("RGBA")
        inner = src.resize((size - 4, size - 4), Image.Resampling.LANCZOS)
        canvas.paste(inner, (2, 2))
    else:
        draw = ImageDraw.Draw(canvas)
        draw.rectangle((2, 2, size - 3, size - 3), fill=(15, 24, 52, 255))

    # 角欠けマスク (Webサイトのノッチ枠と同じシルエット)
    notch = 3
    px = canvas.load()
    for y in range(size):
        for x in range(size):
            if (x < notch and y < notch) or (x >= size - notch and y < notch) or \
               (x < notch and y >= size - notch) or (x >= size - notch and y >= size - notch):
                px[x, y] = (0, 0, 0, 0)

    # 金枠アウトライン
    draw = ImageDraw.Draw(canvas)
    draw.line((notch, 0, size - notch - 1, 0), fill=GOLD_DEEP)
    draw.line((notch, size - 1, size - notch - 1, size - 1), fill=GOLD_DEEP)
    draw.line((0, notch, 0, size - notch - 1), fill=GOLD_DEEP)
    draw.line((size - 1, notch, size - 1, size - notch - 1), fill=GOLD_DEEP)

    draw.line((notch, 1, size - notch - 1, 1), fill=GOLD)
    draw.line((notch, size - 2, size - notch - 1, size - 2), fill=GOLD)
    draw.line((1, notch, 1, size - notch - 1), fill=GOLD)
    draw.line((size - 2, notch, size - 2, size - notch - 1), fill=GOLD)

    # 角欠け内側コーナーの金アクセント
    corners = [
        (notch, notch), (size - notch - 1, notch),
        (notch, size - notch - 1), (size - notch - 1, size - notch - 1),
    ]
    for cx, cy in corners:
        px[cx, cy] = GOLD_BRIGHT
    return canvas


def build_header_crest(frame_idx, brand_icon):
    """上部エンブレム (384x36, height=18 論理px で描画)。"""
    w, h = 384, 36
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(im)
    cx, cy = w // 2, h // 2
    phase = (frame_idx / HEADER_FRAMES) * math.tau
    pulse = 0.5 + 0.5 * math.sin(phase)

    # 中央背面の星蒼オーラ
    aura_r = 26
    for dy in range(-16, 17):
        for dx in range(-aura_r, aura_r + 1):
            dist = math.hypot(dx / 1.4, dy)
            if dist <= 16:
                alpha = int((1.0 - dist / 16.0) ** 2 * (46 + 34 * pulse))
                if alpha > 0:
                    im.putpixel((cx + dx, cy + dy), (116, 220, 230, alpha))

    # 左右のゴシック翼フィニアル
    for sign in (-1, 1):
        # ベース黒鉄ライン
        x0 = cx + sign * 22
        x1 = cx + sign * 168
        draw.rectangle((min(x0, x1), cy - 2, max(x0, x1), cy + 2), fill=IRON_DARK)
        # 燻し金メインレール
        x2 = cx + sign * 24
        x3 = cx + sign * 162
        draw.rectangle((min(x2, x3), cy - 1, max(x2, x3), cy + 1), fill=GOLD_DEEP)
        draw.line((x2, cy, x3, cy), fill=GOLD)

        # 上段・下段の翼ステップ
        for ox0, ox1, oy, col in (
            (26, 74, cy - 5, GOLD),
            (32, 66, cy - 6, GOLD_BRIGHT),
            (84, 126, cy - 3, GOLD_DEEP),
            (40, 96, cy + 4, GOLD_DEEP),
            (116, 148, cy + 3, GOLD),
        ):
            sx0, sx1 = cx + sign * ox0, cx + sign * ox1
            draw.rectangle((min(sx0, sx1), oy, max(sx0, sx1), oy + 1), fill=col)

        # 中間の蒼宝石ノット
        gx = cx + sign * 78
        draw.rectangle((gx - 3, cy - 3, gx + 3, cy + 3), fill=OBS)
        draw.rectangle((gx - 2, cy - 2, gx + 2, cy + 2), fill=GOLD)
        gem_col = lerp_rgba(GEM_DARK, GEM_BRIGHT, pulse)
        draw.rectangle((gx - 1, cy - 1, gx + 1, cy + 1), fill=gem_col)

        # 走査する金光ハイライト
        scan_dist = 28 + int(((frame_idx * 17) % 130))
        sx = cx + sign * scan_dist
        draw.rectangle((sx - 5, cy - 1, sx + 5, cy + 1), fill=GOLD_BRIGHT)
        draw.rectangle((sx - 2, cy, sx + 2, cy), fill=GOLD_WHITE)

        # 翼端の明滅する星粒
        star_x = cx + sign * 176
        st_pulse = 0.5 + 0.5 * math.sin(phase + (0.0 if sign < 0 else math.pi * 0.5))
        st_col = lerp_rgba(GOLD_DEEP, GOLD_WHITE, st_pulse)
        draw.line((star_x - 3, cy, star_x + 3, cy), fill=st_col)
        draw.line((star_x, cy - 3, star_x, cy + 3), fill=st_col)
        im.putpixel((star_x, cy), WHITE)

    # 中央に Web サイトと同じブランドアイコンを合成
    icon_x = cx - brand_icon.width // 2
    icon_y = cy - brand_icon.height // 2
    im.alpha_composite(brand_icon, (icon_x, icon_y))

    # アイコン上下端の明滅グリント
    glint_col = lerp_rgba(GOLD, GOLD_WHITE, pulse)
    draw.rectangle((cx - 2, icon_y - 1, cx + 1, icon_y), fill=glint_col)
    draw.rectangle((cx - 2, icon_y + brand_icon.height - 1, cx + 1, icon_y + brand_icon.height), fill=glint_col)
    return im


def build_divider(frame_idx):
    """ルーン光の走査アニメーション付き区切り線 (384x14, height=7 論理px)。"""
    w, h = 384, 14
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(im)
    cx, cy = w // 2, h // 2
    phase = (frame_idx / DIVIDER_FRAMES) * math.tau
    pulse = 0.5 + 0.5 * math.sin(phase)

    # 黒鉄ベースと燻し金レール
    draw.rectangle((10, cy - 2, w - 11, cy + 2), fill=IRON_DARK)
    draw.rectangle((16, cy - 1, w - 17, cy + 1), fill=GOLD_DEEP)
    draw.line((20, cy, w - 21, cy), fill=GOLD)

    # 中央から左右へ走る蒼光＋金光のパルス
    travel = int((frame_idx / DIVIDER_FRAMES) * (cx - 26))
    fade = max(0.15, 1.0 - travel / (cx - 20))
    for sign in (-1, 1):
        px = cx + sign * (12 + travel)
        cyan = (116, 220, 230, int(230 * fade))
        gold = (255, 244, 198, int(255 * fade))
        draw.rectangle((px - 10, cy - 1, px + 10, cy + 1), fill=cyan)
        draw.rectangle((px - 4, cy, px + 4, cy), fill=gold)

    # 両端のダイヤフィニアル
    for ex in (10, w - 11):
        draw.polygon([(ex - 4, cy), (ex, cy - 3), (ex + 4, cy), (ex, cy + 3)], fill=GOLD)
        draw.rectangle((ex - 1, cy - 1, ex + 1, cy + 1), fill=GOLD_BRIGHT)

    # 中央の蒼宝石クレスト
    draw.polygon([(cx - 8, cy), (cx, cy - 6), (cx + 8, cy), (cx, cy + 6)], fill=OBS)
    draw.polygon([(cx - 6, cy), (cx, cy - 5), (cx + 6, cy), (cx, cy + 5)], fill=GOLD)
    gem_col = lerp_rgba(GEM_DARK, GEM_BRIGHT, pulse)
    draw.polygon([(cx - 4, cy), (cx, cy - 3), (cx + 4, cy), (cx, cy + 3)], fill=gem_col)
    draw.rectangle((cx - 1, cy - 1, cx + 1, cy + 1), fill=WHITE)
    return im


def build_footer_finial(frame_idx):
    """フッター末尾の小型オーナメント (192x14, height=7 論理px)。"""
    w, h = 192, 14
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(im)
    cx, cy = w // 2, h // 2
    phase = (frame_idx / FINIAL_FRAMES) * math.tau
    pulse = 0.5 + 0.5 * math.sin(phase)

    draw.rectangle((18, cy - 1, w - 19, cy + 1), fill=GOLD_DEEP)
    draw.line((28, cy, w - 29, cy), fill=GOLD)

    for sign in (-1, 1):
        sx = cx + sign * 42
        draw.rectangle((sx - 2, cy - 2, sx + 2, cy + 2), fill=GOLD)
        draw.rectangle((sx - 1, cy - 1, sx + 1, cy + 1), fill=lerp_rgba(GOLD, GOLD_WHITE, pulse))

    draw.polygon([(cx - 6, cy), (cx, cy - 5), (cx + 6, cy), (cx, cy + 5)], fill=GOLD)
    draw.polygon([(cx - 3, cy), (cx, cy - 3), (cx + 3, cy), (cx, cy + 3)], fill=lerp_rgba(GEM, GEM_BRIGHT, pulse))
    im.putpixel((cx, cy), WHITE)
    return im


def build_icons_sheet():
    """4種ミニアイコン (4x1 グリッド、各 16x16 px)。
    \uE030: 蒼星紋, \uE031: 蒼宝石ダイヤ, \uE032: 金星アイコン, \uE033: 紅蓮ダイヤ
    """
    cell = 16
    im = Image.new("RGBA", (cell * 4, cell), (0, 0, 0, 0))
    draw = ImageDraw.Draw(im)

    # 0: 蒼星紋 (\uE030)
    cx, cy = 8, 8
    draw.line((cx - 5, cy, cx + 5, cy), fill=GEM)
    draw.line((cx, cy - 5, cx, cy + 5), fill=GEM)
    draw.polygon([(cx - 3, cy), (cx, cy - 3), (cx + 3, cy), (cx, cy + 3)], fill=GEM_BRIGHT)
    draw.rectangle((cx - 1, cy - 1, cx + 1, cy + 1), fill=WHITE)

    # 1: 蒼宝石ダイヤ (\uE031)
    cx = cell + 8
    draw.polygon([(cx - 4, cy), (cx, cy - 4), (cx + 4, cy), (cx, cy + 4)], fill=GOLD_DEEP)
    draw.polygon([(cx - 3, cy), (cx, cy - 3), (cx + 3, cy), (cx, cy + 3)], fill=GEM_BRIGHT)
    im.putpixel((cx, cy - 1), WHITE)

    # 2: 金星アイコン (\uE032)
    cx = cell * 2 + 8
    draw.line((cx - 5, cy, cx + 5, cy), fill=GOLD_DEEP)
    draw.line((cx, cy - 5, cx, cy + 5), fill=GOLD_DEEP)
    draw.polygon([(cx - 4, cy), (cx, cy - 4), (cx + 4, cy), (cx, cy + 4)], fill=GOLD)
    draw.polygon([(cx - 2, cy), (cx, cy - 2), (cx + 2, cy), (cx, cy + 2)], fill=GOLD_WHITE)

    # 3: 紅蓮ダイヤ (\uE033)
    cx = cell * 3 + 8
    draw.polygon([(cx - 4, cy), (cx, cy - 4), (cx + 4, cy), (cx, cy + 4)], fill=CRIMSON_DARK)
    draw.polygon([(cx - 3, cy), (cx, cy - 3), (cx + 3, cy), (cx, cy + 3)], fill=CRIMSON)
    im.putpixel((cx, cy - 1), WHITE)
    return im


def png_bytes(im):
    buf = BytesIO()
    im.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def json_bytes(obj):
    return (json.dumps(obj, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def build_all_outputs():
    brand_icon = load_notched_brand_icon(32)
    outputs = {}

    decor_providers = []
    for i in range(HEADER_FRAMES):
        name = f"header_crest_{i}.png"
        outputs[TEXTURE_DIR / name] = png_bytes(build_header_crest(i, brand_icon))
        decor_providers.append({
            "type": "bitmap",
            "file": f"astralrecord:font/tab_list/{name}",
            "ascent": 14,
            "height": 18,
            "chars": [chr(0xE000 + i)],
        })

    for i in range(DIVIDER_FRAMES):
        name = f"divider_{i}.png"
        outputs[TEXTURE_DIR / name] = png_bytes(build_divider(i))
        decor_providers.append({
            "type": "bitmap",
            "file": f"astralrecord:font/tab_list/{name}",
            "ascent": 6,
            "height": 7,
            "chars": [chr(0xE010 + i)],
        })

    for i in range(FINIAL_FRAMES):
        name = f"footer_finial_{i}.png"
        outputs[TEXTURE_DIR / name] = png_bytes(build_footer_finial(i))
        decor_providers.append({
            "type": "bitmap",
            "file": f"astralrecord:font/tab_list/{name}",
            "ascent": 6,
            "height": 7,
            "chars": [chr(0xE020 + i)],
        })

    outputs[TEXTURE_DIR / "icons.png"] = png_bytes(build_icons_sheet())
    decor_providers.append({
        "type": "bitmap",
        "file": "astralrecord:font/tab_list/icons.png",
        "ascent": 7,
        "height": 8,
        "chars": ["\uE030\uE031\uE032\uE033"],
    })

    outputs[FONT_DIR / "tab_decor.json"] = json_bytes({"providers": decor_providers})
    outputs[FONT_DIR / "tab_title.json"] = json_bytes({
        "providers": [
            {
                "type": "ttf",
                "file": "astralrecord:tab_list/cinzel_bold.ttf",
                "size": 13.0,
                "oversample": 8.0,
                "shift": [0.0, 1.5],
                "skip": "",
            },
            {
                "type": "reference",
                "id": "minecraft:default",
            },
        ]
    })
    outputs[FONT_DIR / "tab_text.json"] = json_bytes({
        "providers": [
            {
                "type": "ttf",
                "file": "astralrecord:tab_list/cinzel_bold.ttf",
                "size": 9.0,
                "oversample": 8.0,
                "shift": [0.0, 0.5],
                "skip": "",
            },
            {
                "type": "reference",
                "id": "minecraft:default",
            },
        ]
    })
    outputs[VERSION_FILE] = b"1"
    return outputs


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="既存ファイルと完全一致するか検証のみ行う")
    args = parser.parse_args()

    outputs = build_all_outputs()
    if args.check:
        mismatches = []
        for path, expected in outputs.items():
            if not path.exists():
                mismatches.append(str(path.relative_to(PACK)))
                continue
            actual = path.read_bytes()
            if path.suffix in (".json", ".txt"):
                actual = actual.replace(b"\r\n", b"\n")
            if actual != expected:
                mismatches.append(str(path.relative_to(PACK)))
        if mismatches:
            raise SystemExit("tab_list assets out of date:\n" + "\n".join(mismatches))
        print(f"OK: {len(outputs)} tab_list assets verified.")
        return

    for path, content in outputs.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)
    print(f"Generated {len(outputs)} tab_list assets.")


if __name__ == "__main__":
    main()
