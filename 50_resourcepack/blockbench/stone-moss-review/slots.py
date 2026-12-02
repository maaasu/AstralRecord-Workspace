"""配布ZIP・MCPACKと統合版クライアントの実素材からスロット表示を描画する。"""
import argparse
import io
import json
import struct
from pathlib import Path
from zipfile import ZipFile

from PIL import Image, ImageDraw, ImageFont


WEAPONS = {
    "sword": "ソード", "hammer": "ハンマー", "spear": "スピア", "bow": "ボウ",
    "shortbow": "ショートボウ", "longbow": "ロングボウ", "wand": "ワンド", "staff": "スタッフ",
}
NEAREST = Image.Resampling.NEAREST
HERE = Path(__file__).resolve().parent
PACK = HERE.parents[1]
BACKGROUND = "#1e292e"
PANEL = "#26343a"
INK = "#ebeee5"
MUTED = "#b0bbaf"
ACCENT = "#d1af86"


def png(data):
    with Image.open(io.BytesIO(data)) as source:
        return source.convert("RGBA")


def vanilla_cell(directory):
    """通常アイテム枠をローカルの統合版、または展開済みバニラパックから読む。"""
    names = {"cell_image.png", "cell_image.json"}
    texture_dir = directory / "textures/ui"
    if (texture_dir / "cell_image.png").is_file():
        return {name: (texture_dir / name).read_bytes() for name in names}
    blob = (directory / "__brarchive/textures/ui.brarchive").read_bytes()
    count, version = struct.unpack_from("<II", blob, 8)
    data_begin = 16 + count * 256
    if version != 1 or data_begin > len(blob):
        raise ValueError("バニラのUIアーカイブの形式を確認してください")
    data = {}
    for entry in range(count):
        start = 16 + entry * 256
        name = blob[start + 1:start + 1 + blob[start]].decode("utf8")
        if name in names:
            offset, size = struct.unpack_from("<II", blob, start + 248)
            data[name] = blob[data_begin + offset:data_begin + offset + size]
    if data.keys() != names:
        raise ValueError("バニラのUIアーカイブに通常の所持品枠がありません")
    return data


def nine_slice(source, definition, size, scale):
    """統合版のbase_size基準の枠幅を保ち、中央と辺を伸ばす。"""
    rim = definition["nineslice_size"]
    base_w, base_h = definition["base_size"]
    w, h = size
    sx = rim * source.width // base_w
    sy = rim * source.height // base_h
    x = [0, sx, source.width - sx, source.width]
    y = [0, sy, source.height - sy, source.height]
    u = [0, rim * scale, (w - rim) * scale, w * scale]
    v = [0, rim * scale, (h - rim) * scale, h * scale]
    image = Image.new("RGBA", (u[-1], v[-1]))
    for row in range(3):
        for col in range(3):
            part = source.crop((x[col], y[row], x[col + 1], y[row + 1]))
            dims = (u[col + 1] - u[col], v[row + 1] - v[row])
            image.paste(part.resize(dims, NEAREST), (u[col], v[row]))
    return image


def load_assets(java, bedrock, native):
    icons = {}
    atlas = json.loads(bedrock.read("textures/item_texture.json"))["texture_data"]
    for suffix in WEAPONS:
        name = "stone_moss_" + suffix
        java_model = json.loads(java.read(f"assets/astralrecord/models/item/custom/{name}_gui.json"))
        texture = java_model["textures"]["layer0"].split(":", 1)[1]
        je = java.read("assets/astralrecord/textures/" + texture + ".png")
        be = bedrock.read(atlas["astralrecord." + name]["textures"] + ".png")
        if je != be:
            raise ValueError(f"両版のアイコンの内容が異なります: {name}")
        icons[suffix] = png(je)
        if icons[suffix].size != (32, 32):
            raise ValueError(f"32px以外のアイコンです: {name}")
    container = "assets/minecraft/textures/gui/container/inventory.png"
    hud = "assets/minecraft/textures/gui/sprites/hud/"
    bar = png(java.read(hud + "hotbar.png"))
    frames = png(java.read(hud + "hotbar_selection.png"))
    meta = json.loads(java.read(hud + "hotbar_selection.png.mcmeta"))["animation"]
    java_slots = {
        "inventory": png(java.read(container)),
        "hotbar": [bar.crop((1 + i * 20, 0, 21 + i * 20, 22)) for i in range(8)],
        "selection": frames.crop((0, 0, meta["width"], meta["height"])),
    }
    ui = json.loads(bedrock.read("ui/inventory_screen.json"))
    panel = ui["inventory_screen@crafting.inventory_screen_base"]["$astralrecord_inventory_panel_texture"]
    selection = json.loads(bedrock.read("ui/hud_screen.json"))["hotbar_slot_selected_image"]
    w, h = selection["uv_size"]
    bedrock_slots = {
        "panel": png(bedrock.read(panel + ".png")),
        "panel_definition": json.loads(bedrock.read(panel + ".json")),
        "cell": png(native["cell_image.png"]),
        "cell_definition": json.loads(native["cell_image.json"]),
        "hotbar": [png(bedrock.read(f"textures/ui/hotbar_{i}.png")) for i in range(8)],
        "selection": png(bedrock.read(selection["texture"] + ".png")).crop((0, 0, w, h)),
    }
    return icons, java_slots, bedrock_slots


def slot(icon, source, index, state, scale):
    image = Image.new("RGBA", (26 * scale, 26 * scale))

    def put(part, x, y):
        tile = part.resize((part.width * scale, part.height * scale), NEAREST)
        image.alpha_composite(tile, (x * scale, y * scale))

    if state == "inventory":
        x, y = 7 + 18 * index, 83
        if "inventory" in source:
            put(source["inventory"].crop((x, y, x + 18, y + 18)), 4, 4)
        else:
            background = nine_slice(source["panel"], source["panel_definition"], (176, 166), scale)
            rect = (x * scale, y * scale, (x + 18) * scale, (y + 18) * scale)
            image.alpha_composite(background.crop(rect), (4 * scale, 4 * scale))
            cell = nine_slice(source["cell"], source["cell_definition"], (18, 18), scale)
            image.alpha_composite(cell, (4 * scale, 4 * scale))
    else:
        put(source["hotbar"][index], 3, 2)
        if state == "selected":
            put(source["selection"], 1, 1)
    item = icon.resize((16 * scale, 16 * scale), NEAREST)
    image.alpha_composite(item, (5 * scale, 5 * scale))
    return image


def logical_silhouettes(icons):
    """不透明画素だけで8種を区別し、3弓の幅・高さの序列を検査する。"""
    masks = {name: img.getchannel("A").resize((16, 16), NEAREST) for name, img in icons.items()}
    if len({mask.tobytes() for mask in masks.values()}) != len(icons):
        raise ValueError("論理16pxで重複した輪郭があります")
    sizes = {}
    for name in ("shortbow", "bow", "longbow"):
        left, top, right, bottom = masks[name].getbbox()
        sizes[name] = (right - left, bottom - top)
    (sw, sh), (bw, bh), (lw, lh) = sizes.values()
    if not (sw > bw > lw and sh < bh < lh):
        raise ValueError("弓3種の長さと反りを論理16pxで確認してください")
    return masks, sizes


def japanese_font(path):
    choices = [path] if path else [
        Path("C:/Windows/Fonts/YuGothM.ttc"),
        Path("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"),
        Path("/System/Library/Fonts/ヒラギノ角ゴシック W3.ttc"),
    ]
    for choice in choices:
        if choice.is_file():
            return lambda size: ImageFont.truetype(str(choice), size)
    raise FileNotFoundError("--font で日本語の字形を持つフォントを指定してください")


def make_sheet(icons, java, bedrock, font):
    width, left, column_width = 1080, 171, 112
    page = Image.new("RGBA", (width, 842), BACKGROUND)
    draw = ImageDraw.Draw(page)

    def label(at, message, size, color=INK, anchor="lm"):
        draw.text(at, message, font=font(size), fill=color, anchor=anchor)

    label((27, 37), "ストーンモス・スロットアイコン", 31)
    label((28, 74), "配布アイコンのピクセル原画", 15, ACCENT)
    for i, (suffix, name) in enumerate(WEAPONS.items()):
        center = left + (i * column_width) + column_width // 2
        page.alpha_composite(icons[suffix].resize((64, 64), NEAREST), (center - 32, 92))
        label((center, 168), name, 15, INK, "mm")
    draw.line((26, 194, width - 25, 194), fill="#475154")
    label((28, 219), "実寸比較", 21)
    label((169, 220), "各セルの左が論理16px（GUI倍率1）、右が32px（GUI倍率2）。選択枠はアニメーションの先頭フレーム。", 14, MUTED)
    states = [("inventory", "所持品"), ("hotbar", "ホットバー"), ("selected", "選択中")]
    for edition_index, (edition, src) in enumerate((("Java Edition", java), ("統合版 Classic", bedrock))):
        y = 248 + 181 * edition_index
        draw.rounded_rectangle((20, y, width - 20, y + 168), 6, fill=PANEL)
        label((31, y + 17), edition, 15, ACCENT)
        for j, (state, name) in enumerate(states):
            mid = y + 38 + j * 52
            label((44, mid), name, 14)
            for i, icon in enumerate(icons.values()):
                x = left + column_width * i
                page.alpha_composite(slot(icon, src, i, state, 1), (x + 9, mid - 13))
                page.alpha_composite(slot(icon, src, i, state, 2), (x + 48, mid - 26))
    draw.line((26, 620, width - 25, 620), fill="#475154")
    label((28, 643), "16px の画素", 19)
    label((28, 671), "最近傍 3 倍", 14, MUTED)
    for i, icon in enumerate(icons.values()):
        tile = slot(icon, java, i, "hotbar", 1)
        x = left + column_width * i + (column_width - 78) // 2
        page.alpha_composite(tile.resize((78, 78), NEAREST), (x, 633))
    draw.line((26, 717, width - 25, 717), fill="#475154")
    label((28, 743), "弓の輪郭", 19)
    label((28, 771), "色を除いた 16px", 14, MUTED)
    masks, sizes = logical_silhouettes(icons)
    for i, name in enumerate(("shortbow", "bow", "longbow")):
        x = left + 270 * i
        silhouette = Image.new("RGBA", (16, 16), INK)
        silhouette.putalpha(masks[name])
        page.alpha_composite(silhouette.resize((64, 64), NEAREST), (x, 727))
        label((x + 80, 752), WEAPONS[name], 15)
        w, h = sizes[name]
        label((x + 80, 776), f"幅 {w} × 高さ {h} px", 13, MUTED)
    label((27, 821), "所持品・通常枠・選択枠は配布パックの素材。統合版の所持品にはクライアント標準の cell_image を合成。", 13, MUTED)
    return page.convert("RGB")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, default=PACK / "dist/AstralRecordResourcePack.zip")
    parser.add_argument("--bedrock", type=Path, default=PACK / "dist/AstralRecordResourcePack.mcpack")
    parser.add_argument("--bedrock-vanilla", type=Path, required=True, help="統合版のバニラリソースパック")
    parser.add_argument("--font", type=Path, help="日本語フォント（OS標準を自動選択）")
    parser.add_argument("--output", type=Path, default=HERE / "slots.png")
    args = parser.parse_args()
    with ZipFile(args.java) as java, ZipFile(args.bedrock) as bedrock:
        icons, java_slots, bedrock_slots = load_assets(java, bedrock, vanilla_cell(args.bedrock_vanilla))
    make_sheet(icons, java_slots, bedrock_slots, japanese_font(args.font)).save(args.output)


if __name__ == "__main__":
    main()
