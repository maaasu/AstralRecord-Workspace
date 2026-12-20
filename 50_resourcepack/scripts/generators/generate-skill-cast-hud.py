"""スキル詠唱・発動サブタイトルHUD用のピクセルアートテクスチャとフォント定義を生成する。"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
FONT_PATH = ROOT / "assets" / "astralrecord" / "font" / "skill_cast.json"
TEXTURE_DIR = ROOT / "assets" / "astralrecord" / "textures" / "font" / "skill_cast"
VERSION_PATH = ROOT / "versions" / "skill-cast-hud-version.txt"

BAR_STEPS = 24
# Title(4x)で height=5 描画すると 20 論理px高。高さ10px・幅84pxにすることで
# 1原画px = 2論理px となり、Subtitle(2x)の文字・9x9アイコンと完全に同じドット密度になる。
BAR_W = 84
BAR_H = 10

# Minecraft バニラ / AstralRecord HUD 準拠のパキッとしたピクセルアート用パレット（ぼかし・AAなし）
TRANSPARENT = (0, 0, 0, 0)
OUTLINE = (16, 16, 16, 255)

# スレート＋控えめなアンティーク金枠
GOLD_HI = (238, 206, 118, 255)
GOLD_MID = (196, 152, 68, 255)
GOLD_LO = (132, 96, 40, 255)

FRAME_LO = (60, 68, 84, 255)

# 空スロット（インセット影付き）
EMPTY_TOP = (22, 26, 36, 235)
EMPTY_MID = (32, 38, 52, 235)
EMPTY_BOT = (40, 48, 64, 235)
NOTCH_EMPTY = (18, 22, 30, 245)

# 詠唱ゲージ（アストラルシアン 3段フラット配色）
FILL_HI = (146, 244, 255, 255)
FILL_MID = (52, 198, 228, 255)
FILL_LO = (28, 128, 168, 255)
FILL_TIP = (232, 252, 255, 255)
NOTCH_FILL = (24, 96, 132, 255)

# 満タン時アクセント（金白）
FULL_HI = (255, 248, 204, 255)
FULL_MID = (242, 204, 96, 255)
FULL_LO = (184, 134, 48, 255)
NOTCH_FULL = (146, 102, 34, 255)

# アイコン共通色
CYAN_WHITE = (234, 252, 255, 255)
CYAN_HI = (128, 238, 255, 255)
CYAN_MID = (46, 190, 224, 255)
CYAN_LO = (24, 114, 154, 255)
SAND_HI = (255, 236, 160, 255)
GLASS_HI = (196, 228, 244, 255)


def draw_pixel_art(rows: tuple[str, ...], palette: dict[str, tuple[int, int, int, int]]) -> Image.Image:
    height = len(rows)
    width = len(rows[0])
    img = Image.new("RGBA", (width, height), TRANSPARENT)
    px = img.load()
    for y, row in enumerate(rows):
        if len(row) != width:
            raise ValueError(f"Row {y} width mismatch: {len(row)} != {width}")
        for x, ch in enumerate(row):
            px[x, y] = palette[ch]
    return img


def render_cast_bar(step: int) -> Image.Image:
    """進捗 0..BAR_STEPS のドット絵詠唱バー（84x10）を描画する。"""
    img = Image.new("RGBA", (BAR_W, BAR_H), TRANSPARENT)
    px = img.load()

    # 本体バー枠: x=4..79 (幅76px), y=2..7 (高さ6px)
    # 内部バー領域: x=6..77 (幅72px = 24ステップ * 3px), y=3..6 (高さ4px)
    left_x = 4
    right_x = BAR_W - 5  # 79
    top_y = 2
    bot_y = 7
    fill_x0 = 6
    fill_x1 = 77
    fill_y0 = 3
    fill_y1 = 6

    # 外周 1px 黒アウトライン（角を1px欠けさせてMinecraft HUD風の端正な輪郭に）
    for x in range(left_x, right_x + 1):
        px[x, top_y - 1] = OUTLINE
        px[x, bot_y + 1] = OUTLINE
    for y in range(top_y, bot_y + 1):
        px[left_x - 1, y] = OUTLINE
        px[right_x + 1, y] = OUTLINE

    # 上下ベベル枠（控えめなアンティーク金）
    for x in range(left_x, right_x + 1):
        px[x, top_y] = GOLD_HI if (left_x + 2 <= x <= right_x - 2) else GOLD_MID
        px[x, bot_y] = GOLD_LO

    # 左右端の金具キャップ（x=1..5, x=78..82 のドット絵エンドキャップ）
    # 内側枠線
    for y in range(top_y + 1, bot_y):
        px[left_x, y] = GOLD_MID
        px[left_x + 1, y] = FRAME_LO
        px[right_x, y] = GOLD_MID
        px[right_x - 1, y] = FRAME_LO

    # 左端装飾キャップ（小さな3x4の金ドット＋黒縁）
    cap_lit_l = step > 0
    cap_lit_r = step == BAR_STEPS
    for side, cx, lit in (("L", 2, cap_lit_l), ("R", BAR_W - 3, cap_lit_r)):
        px[cx, 2] = OUTLINE
        px[cx, 7] = OUTLINE
        px[cx - 1 if side == "L" else cx + 1, 3] = OUTLINE
        px[cx - 1 if side == "L" else cx + 1, 4] = OUTLINE
        px[cx - 1 if side == "L" else cx + 1, 5] = OUTLINE
        px[cx - 1 if side == "L" else cx + 1, 6] = OUTLINE
        # 外側の先端 1px
        tip_x = cx - 2 if side == "L" else cx + 2
        px[tip_x, 4] = OUTLINE
        px[tip_x, 5] = OUTLINE

        core_hi = FULL_HI if (step == BAR_STEPS) else (CYAN_HI if lit else GOLD_HI)
        core_mid = FULL_MID if (step == BAR_STEPS) else (CYAN_MID if lit else GOLD_MID)
        core_lo = FULL_LO if (step == BAR_STEPS) else (CYAN_LO if lit else GOLD_LO)

        px[cx, 3] = core_hi
        px[cx, 4] = FULL_HI if (step == BAR_STEPS) else (CYAN_WHITE if lit else GOLD_HI)
        px[cx, 5] = core_mid
        px[cx, 6] = core_lo
        inner_cap_x = cx + 1 if side == "L" else cx - 1
        px[inner_cap_x, 3] = GOLD_HI
        px[inner_cap_x, 4] = GOLD_MID
        px[inner_cap_x, 5] = GOLD_MID
        px[inner_cap_x, 6] = GOLD_LO

    # 内部スロット背景（インセット表現）
    for x in range(fill_x0, fill_x1 + 1):
        px[x, fill_y0] = EMPTY_TOP
        px[x, fill_y0 + 1] = EMPTY_MID
        px[x, fill_y0 + 2] = EMPTY_MID
        px[x, fill_y1] = EMPTY_BOT

    # 塗りつぶし（1ステップ = 3px、合計 72px）
    filled_px = step * 3
    is_full = step == BAR_STEPS
    hi_col = FULL_HI if is_full else FILL_HI
    mid_col = FULL_MID if is_full else FILL_MID
    lo_col = FULL_LO if is_full else FILL_LO
    notch_filled_col = NOTCH_FULL if is_full else NOTCH_FILL

    if filled_px > 0:
        end_x = fill_x0 + filled_px - 1
        for x in range(fill_x0, end_x + 1):
            px[x, fill_y0] = hi_col
            px[x, fill_y0 + 1] = mid_col
            px[x, fill_y0 + 2] = mid_col
            px[x, fill_y1] = lo_col
        # 進行中のみ先端1pxをパキッと明るく（ぼかしなし）
        if not is_full:
            px[end_x, fill_y0] = FILL_TIP
            px[end_x, fill_y0 + 1] = FILL_HI
            px[end_x, fill_y0 + 2] = FILL_HI

    # 4等分（25% / 50% / 75%）の 1px 目盛りノッチ（バニラ BossBar 風）
    for notch_idx in (1, 2, 3):
        nx = fill_x0 + notch_idx * 18 - 1
        is_in_fill = (nx - fill_x0) < filled_px
        ncol = notch_filled_col if is_in_fill else NOTCH_EMPTY
        px[nx, fill_y0] = ncol
        px[nx, fill_y1] = ncol
        if not is_in_fill:
            px[nx, fill_y0 + 1] = ncol
            px[nx, fill_y0 + 2] = ncol

    return img


def render_activation_banner() -> Image.Image:
    """スキル発動時のドット絵装飾ライン＋中央星紋章（84x10）を描画する。"""
    img = Image.new("RGBA", (BAR_W, BAR_H), TRANSPARENT)
    px = img.load()
    cx = (BAR_W - 1) / 2.0  # 41.5

    # 左右に伸びる 1px 黒縁付きドット絵ゴールドライン
    for x in range(14, BAR_W - 14):
        dist = abs(x - cx)
        if dist <= 3.5:
            continue
        px[x, 3] = OUTLINE
        px[x, 6] = OUTLINE
        if dist <= 18.5:
            px[x, 4] = FULL_HI if dist <= 10.5 else GOLD_HI
            px[x, 5] = GOLD_MID if dist <= 10.5 else GOLD_LO
        else:
            px[x, 4] = GOLD_MID
            px[x, 5] = GOLD_LO
    # ライン両端の黒縁閉じ
    px[13, 4] = OUTLINE
    px[13, 5] = OUTLINE
    px[BAR_W - 14, 4] = OUTLINE
    px[BAR_W - 14, 5] = OUTLINE

    # 左右の小さなドット菱形（中心 41.5 に対して完全対称: x=25, x=58）
    for mx in (25, 58):
        px[mx, 2] = OUTLINE
        px[mx, 7] = OUTLINE
        px[mx - 1, 3] = OUTLINE
        px[mx + 1, 3] = OUTLINE
        px[mx - 1, 6] = OUTLINE
        px[mx + 1, 6] = OUTLINE
        px[mx, 3] = CYAN_HI
        px[mx - 1, 4] = CYAN_MID
        px[mx, 4] = CYAN_WHITE
        px[mx + 1, 4] = CYAN_MID
        px[mx - 1, 5] = CYAN_LO
        px[mx, 5] = CYAN_HI
        px[mx + 1, 5] = CYAN_LO
        px[mx, 6] = CYAN_LO

    # 中央のドット絵星紋章（10x10 内に綺麗に収める）
    emblem = (
        "....oo....",
        "...oHMo...",
        "..oHWWHo..",
        ".oHWWWWMo.",
        "oMWWCCWWMo",
        "oMWWCCWWMo",
        ".oLWWWWLo.",
        "..oLHHLo..",
        "...oLLo...",
        "....oo....",
    )
    pal = {
        ".": TRANSPARENT,
        "o": OUTLINE,
        "W": FULL_HI,
        "H": GOLD_HI,
        "M": GOLD_MID,
        "L": GOLD_LO,
        "C": CYAN_HI,
    }
    emblem_img = draw_pixel_art(emblem, pal)
    ex0 = (BAR_W - emblem_img.width) // 2
    for y in range(emblem_img.height):
        for x in range(emblem_img.width):
            col = emblem_img.getpixel((x, y))
            if col[3] > 0:
                px[ex0 + x, y] = col

    return img


def render_cast_orb_icon() -> Image.Image:
    """詠唱中サブタイトル左端のドット絵クリスタル星アイコン（9x9）。"""
    art = (
        "...ooo...",
        "..oHHMo..",
        ".oHWWCHo.",
        "oHWCCCHMo",
        "oHWCWCMLo",
        "oHMCCCMLo",
        ".oLMMMLo.",
        "..oLLLo..",
        "...ooo...",
    )
    palette = {
        ".": TRANSPARENT,
        "o": OUTLINE,
        "W": CYAN_WHITE,
        "C": CYAN_HI,
        "H": GOLD_HI,
        "M": CYAN_MID,
        "L": CYAN_LO,
    }
    return draw_pixel_art(art, palette)


def render_wing_icon(mirror: bool) -> Image.Image:
    """発動時サブタイトル両端のドット絵ウィング装飾（11x9）。"""
    art = (
        "...........",
        "......ooo..",
        "...oooHHMo.",
        ".ooHHMMWMLo",
        "oHHWWWWWMLo",
        ".ooLLMMLLo.",
        "...oooLLo..",
        "......ooo..",
        "...........",
    )
    palette = {
        ".": TRANSPARENT,
        "o": OUTLINE,
        "W": FULL_HI,
        "H": GOLD_HI,
        "M": GOLD_MID,
        "L": GOLD_LO,
    }
    img = draw_pixel_art(art, palette)
    return img.transpose(Image.FLIP_LEFT_RIGHT) if mirror else img


def render_timer_icon() -> Image.Image:
    """残り時間横のドット絵砂時計アイコン（9x9）。"""
    art = (
        ".ooooooo.",
        "oHHHHHHMo",
        ".oGSSSSo.",
        "..oGMSo..",
        "...oSo...",
        "..oGGSo..",
        ".oGSSSMo.",
        "oMMMMMMLo",
        ".ooooooo.",
    )
    palette = {
        ".": TRANSPARENT,
        "o": OUTLINE,
        "H": GOLD_HI,
        "M": GOLD_MID,
        "L": GOLD_LO,
        "S": SAND_HI,
        "G": GLASS_HI,
    }
    return draw_pixel_art(art, palette)


def build_outputs() -> dict[Path, Image.Image | str]:
    outputs: dict[Path, Image.Image | str] = {}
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
        outputs[TEXTURE_DIR / filename] = image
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
        outputs[TEXTURE_DIR / filename] = render_cast_bar(step)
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
    outputs[TEXTURE_DIR / banner_name] = render_activation_banner()
    providers.append(
        {
            "type": "bitmap",
            "file": f"astralrecord:font/skill_cast/{banner_name}",
            "height": 5,
            "ascent": -11,
            "chars": [chr(0xE629)],
        }
    )

    outputs[FONT_PATH] = json.dumps({"providers": providers}, indent=2) + "\n"
    outputs[VERSION_PATH] = "1"
    return outputs


def is_same(path: Path, expected: Image.Image | str) -> bool:
    if not path.exists():
        return False
    if isinstance(expected, Image.Image):
        with Image.open(path) as actual:
            actual_rgba = actual.convert("RGBA")
            if actual_rgba.size != expected.size:
                return False
            return actual_rgba.tobytes() == expected.tobytes()
    return path.read_text(encoding="utf-8") == expected


def render_preview(outputs: dict[Path, Image.Image | str]) -> Image.Image:
    """暗い背景・明るい背景の両方に 4x ニアレストネイバー拡大で配置した確認用プレビューを生成する。"""
    scale = 4
    sample_steps = (0, 6, 12, 18, 24)
    panel_w = BAR_W * scale + 32
    panel_h = (len(sample_steps) + 2) * (BAR_H * scale + 12) + 24
    canvas = Image.new("RGBA", (panel_w * 2, panel_h), (0, 0, 0, 255))

    # 左: 夜空/ダンジョン暗背景、右: 昼間/空背景
    for x in range(panel_w):
        for y in range(panel_h):
            canvas.putpixel((x, y), (26, 30, 40, 255))
            canvas.putpixel((panel_w + x, y), (132, 168, 204, 255))

    for ox in (16, panel_w + 16):
        y = 14
        # アイコン行
        ix = ox
        for icon_name in ("icon_cast_orb.png", "icon_timer.png", "icon_wing_left.png", "icon_wing_right.png"):
            icon = outputs[TEXTURE_DIR / icon_name]
            assert isinstance(icon, Image.Image)
            zoomed = icon.resize((icon.width * scale, icon.height * scale), Image.Resampling.NEAREST)
            canvas.alpha_composite(zoomed, (ix, y))
            ix += zoomed.width + 16
        y += BAR_H * scale + 12

        # 詠唱バー 0/25/50/75/100%
        for step in sample_steps:
            bar = outputs[TEXTURE_DIR / f"bar_{step:02d}.png"]
            assert isinstance(bar, Image.Image)
            zoomed = bar.resize((bar.width * scale, bar.height * scale), Image.Resampling.NEAREST)
            canvas.alpha_composite(zoomed, (ox, y))
            y += BAR_H * scale + 12

        # 発動バナー
        banner = outputs[TEXTURE_DIR / "activation_banner.png"]
        assert isinstance(banner, Image.Image)
        zoomed = banner.resize((banner.width * scale, banner.height * scale), Image.Resampling.NEAREST)
        canvas.alpha_composite(zoomed, (ox, y))

    return canvas


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="生成結果と既存ファイルの一致を検証する")
    parser.add_argument("--preview", type=Path, help="確認用の静的プレビューPNGを書き出す")
    args = parser.parse_args()

    outputs = build_outputs()
    if args.check:
        stale = [path for path, data in outputs.items() if not is_same(path, data)]
        for path in stale:
            print(f"stale: {path.relative_to(ROOT).as_posix()}", file=sys.stderr)
        if stale:
            return 1
        print(f"skill cast HUD assets: {len(outputs)} files up to date")
    else:
        TEXTURE_DIR.mkdir(parents=True, exist_ok=True)
        FONT_PATH.parent.mkdir(parents=True, exist_ok=True)
        VERSION_PATH.parent.mkdir(parents=True, exist_ok=True)
        for path, data in outputs.items():
            if isinstance(data, Image.Image):
                data.save(path, optimize=True)
            else:
                path.write_text(data, encoding="utf-8", newline="\n")
        print(f"Generated {len(outputs) - 2} textures and {FONT_PATH}")

    if args.preview:
        args.preview.parent.mkdir(parents=True, exist_ok=True)
        render_preview(outputs).save(args.preview)
        print(f"preview: {args.preview}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
