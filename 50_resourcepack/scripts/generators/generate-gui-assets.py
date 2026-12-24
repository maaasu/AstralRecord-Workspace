#!/usr/bin/env python3
"""Regenerate shared GUI control art with Python's standard library only.

The relief comes from the selected CC0 Kenney tile recorded in gui-source/.
The semantic glyphs are original pixel drawings. Generation never edits pack
registries or layout JSON. Use --check for byte comparison, --preview <png>
for a sheet containing native-16px, distributed-32px and magnified samples.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import struct
import zlib
from pathlib import Path

from gui_equipment_slot_icon_art import EQUIPMENT_SLOT_ROLES, equipment_slot_icon
from gui_equipment_state_icon_art import EQUIPMENT_STATE_ROLES, equipment_state_icon
from gui_menu_icon_art import MENU_ICON_DRAWINGS, menu_icon
from gui_weapon_category_icon_art import WEAPON_CATEGORY_DRAWINGS, weapon_category_icon


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "sources/gui-source/kenney-pixel-adventure/stone-tile-pixels.json"
JAVA = ROOT / "assets/astralrecord/textures/item/gui"
BEDROCK = ROOT / "bedrock/textures/ui/astralrecord/gui"

# Native design grid: 16px. Every pixel becomes 2x2 in the shipped 32px PNG.
# Dark fantasy walnut, antique bronze/gold, weathered stone, crimson and crystal teal.
COLORS = {
    ".": (0, 0, 0, 0),
    "K": (24, 15, 10, 255),
    "G": (201, 154, 54, 255),
    "H": (240, 207, 123, 255),
    "T": (40, 153, 168, 255),
    "L": (142, 234, 242, 255),
    "R": (184, 66, 76, 255),
    "r": (232, 122, 112, 255),
    "S": (162, 154, 144, 255),
    "s": (104, 97, 90, 255),
    "W": (236, 226, 204, 255),
    "B": (118, 168, 202, 255),
    "b": (58, 92, 128, 255),
    "P": (182, 142, 208, 255),
    "p": (108, 72, 138, 255),
    "O": (208, 134, 66, 255),
    "o": (124, 72, 38, 255),
    "M": (142, 186, 104, 255),
    "m": (72, 110, 62, 255),
    "g": (120, 83, 26, 255),
    "I": (238, 232, 218, 255),
    "i": (78, 70, 62, 255),
    "A": (64, 178, 186, 255),
    "a": (32, 108, 118, 255),
    "C": (152, 108, 182, 255),
    "c": (68, 46, 86, 255),
    "U": (176, 140, 98, 255),
    "u": (88, 56, 38, 255),
}
BUTTON_COLORS = {
    "0": (0, 0, 0, 0),
    "1": (27, 16, 8, 255),
    "2": (58, 36, 21, 255),
    "3": (201, 154, 54, 255),
    "4": (120, 83, 26, 255),
    "5": (72, 46, 27, 255),
}
BUTTON_EDGE_SHADE = (120, 83, 26, 255)
RECESSED_COLORS = {
    "0": (0, 0, 0, 0),
    "1": (36, 32, 29, 255),
    "2": (51, 46, 42, 255),
    "3": (64, 58, 53, 255),
    "4": (86, 81, 75, 255),
    "5": (45, 41, 37, 255),
}
RECESSED_ROLES = {"disabled", "processing", "unset"}
FILLER_ROLES = ("frame", "panel")

# Patterns are centered in the inner 10x10 design area. Shapes communicate the
# action independently of color; no text glyphs depend on client language.
PATTERNS: dict[str, tuple[str, ...]] = {
    "next": (
        "....H.....", "....HH....", "....GGH...", ".HHHGGGH..",
        ".HGGGGGGH.", ".GGGGGGG..", "....GGG...", "....GG....", "....G.....",
    ),
    "up": (
        "....H.....", "...HHH....", "..HGGGH...", ".HGGGGGH..", "HGGGGGGGH.",
        "...GGG....", "...GGG....", "...GGG....", "...GGG....",
    ),
    "close": (
        ".rr....rr.", ".rRR..RRr.", "..RRRRRR..", "...RRRR...",
        "...RRRR...", "..RRRRRR..", ".RRR..RRR.", ".RR....RR.",
    ),
    "back": (
        "..H.......", ".HH.......", "HGGHHHH...", ".HGGGGGH..", "..G...GGH.",
        "......GGG.", "......GGG.", "...gGGGG..", "...ggGG...",
    ),
    "confirm": (
        "........L.", ".......LL.", "......LT..", ".L...LT...", ".LL.LT....",
        "..LTT.....", "...T......",
    ),
    "cancel": (
        "..rrrrr...", ".rRRRrRR..", "rR...r.RR.", "rR..r..RR.", "rR.r...RR.",
        "rRr....RR.", ".RRRRRRR..", "..RRRRR...",
    ),
    "disabled": (
        "...SSS....", "..S...S...", "..s...s...", ".SSSSSSS..", ".SssWsss..",
        ".SssWsss..", ".SssWsss..", ".Sssssss..", ".sssssss..",
    ),
    "processing": (
        ".SSSSSSSS.", "..S....S..", "..Ss..sS..", "...SssS...", "....ss....",
        "...ssss...", "..s.ss.s..", "..ssssss..", ".ssssssss.",
    ),
    "unset": (
        "....S.....", "...S.S....", "..S...S...", ".S.....S..", "S.......S.",
        ".S.....S..", "..S...S...", "...S.S....", "....S.....",
    ),
    "increase": (
        "...LLL....", "...LLL....", "...LTT....", "LLLLTTTTT.", "LLTTTTTTT.",
        "LLTTTTTTT.", "...TTT....", "...TTT....", "...TTT....",
    ),
    "decrease": (
        "..........", "..........", "..........", ".rrrrrrrr.", ".rRRRRRRR.",
        ".RRRRRRRR.", "..........", "..........", "..........",
    ),
}


# Larger silhouettes and a role-specific palette distinguish menu and setting items.
PICTOGRAMS: dict[str, tuple[str, ...]] = {
    # ステラマップ。16px の表示でも地形ごとに輪郭が変わる小さな浮島。
    "stella_plains": (
        "....W.........", "...WIW....HH..", "........WHHHG.", "........HHHGG.",
        "...HMM...GGO..", "..HMMMm.....MM", ".MMMmHWM..MMmm", "MMmmMMHMMMMmmm",
        "mmMMMLLTTmmmmm", "uooMLLTaUoUouu", ".uOouTTouoouu.", "...ouuuouou...",
        ".....uuuu.....",
    ),
    "stella_forest": (
        "....M.........", "...MMm........", "...HMm...M....", "..MMmm..MMm...",
        "...Mmm..Hmm...", "..MMmamMMmmA..", ".MMmma..Mmaa..", "..Mmam.HMmmaa.",
        ".MMMMamMMmma..", "...UoHHoUoMmm.", ".HMmooMmooamm.", "mmMMLLAaaaammu",
        "..ououuauouu..", "....uuuouu....",
    ),
    "stella_desert": (
        "..........HH..", "....WH...WHHG.", "....HO....OG..", "...WHOo.......",
        "...HGOo..HG...", "..WHGOoo.HO...", "..HHGOooOHOo..", ".HHGGOooHGOo..",
        "HHHGOOOHGOOOo.", "GGGOHHHGGGGOoo", ".OoOoOGGGOoou.", "...ouoOooou...",
        ".....uuuu.....",
    ),
    "stella_snow": (
        "......I.......", ".....IIL......", ".....ILLB.....", "...IIILBB..I..",
        "...ILIIBB.IL..", "..ILIBLBBbILB.", "..BBISbBbbLBb.", ".BbBSsbiBBLBBb",
        "ILBBsSiibBBIIL", "IIILLBBBIIILBb", ".LBBbLLLBBbbi.", "...bbIBbibb...",
        ".....LBbb.....",
    ),
    "stella_ruins": (
        ".WHGG.........", ".WSSs....WHS..", "..Ssi....Sss..", "..HSiWSs.Ssi..",
        "..SsiWsssiSi..", "..SsiWS..ISi..", "..MmiSs.iSsi..", ".mMmiSi..Ssi..",
        ".UomSSS..Siim.", ".WHSSiiSSSSMM.", "SSsSiSSssmMmsi", ".iiSSiissiisi.",
        "...isiiisi....", ".....iiii.....",
    ),
    "stella_crystal_cave": (
        "......I.......", ".....ILP......", ".....LPCp.....", ".....LPCp..W..",
        ".WP..LPCp.WPp.", ".ILCcPCCp.PCp.", "..LPpPCCpIPpc.", "..LPpPCcpPCc..",
        "...PCpccCPp.W.", ".P..CpccppLP..", ".CPpbbBbLPpc..", "..ccippcpcc...",
        "...cicccic....", ".....cic......",
    ),
    "menu": (
        "Bbbb.TTTT", "Bbbb.TLLT", "Bbbb.TTTT", ".........",
        "GGGG.Pppp", "GHHG.Pppp", "GGGG.Pppp",
    ),
    "profile": (
        "....BBBB....", "...BBWWBb...", "...BWWBBb...", "...bBBBbb...",
        "....bbb.....", "..BBBBBBBB..", ".BBLLLLBBBB.", "BBLLLLTBBBBb",
        "BLLLLTTBBBbb", "bbbbbbbbbbbb",
    ),
    "inventory": (
        "....OOO....", "...Oo.oO...", "...OOOOO...", "..OoOOOoO..",
        ".OOoOOOoOO.", ".OoOOOOOoO.", ".OoGGGGGoO.", ".OoGHHHGoO.",
        ".OoGGGGGoO.", ".ooooooooo.",
    ),
    "storage": (
        "..OOOOOOOO..", ".OGGGGGGGGO.", "OGOOOOOOOOGO", "GGGGGGGGGGGG",
        "ooOOOHHOOOoo", "oOOOOHGOOOOo", "oOOOOOOOOOOo", "oOoOOOOOOoOo",
        "oooooooooooo",
    ),
    "setting_damage_log": (
        "..........Ir..",
        ".........IWrR.",
        "........IWrRR.",
        ".......IWrRR..",
        "......IWrRS...",
        ".....IWrRS....",
        "....IWrRS.....",
        ".H..WrRS......",
        ".HgWrRS.......",
        "..HGgS........",
        "..IggGO.......",
        ".IWs..gg......",
        "SWs...........",
        "Si............",
    ),
    "setting_damage_size": (
        ".........IIB..",
        "........IbbbB.",
        "...........Bb.",
        ".........IBb..",
        "........IBbbb.",
        ".IIBB....BBBB.",
        "IBbbbB........",
        "IB...Bb.......",
        "....IBb.......",
        "...IBb........",
        "..IBb.........",
        ".IBb..........",
        "IBBBBBb.......",
        "bbbbbbb.......",
    ),
    "setting_damage_message": (
        "..IIIIIIIIS...",
        ".IWWWWWWWWSs..",
        "IWWHHWWWHWSsi.",
        "IWHHUHHWWWSsi.",
        "IWWHHHWWUWSsi.",
        "IWHUWWWGOWSsi.",
        "IWWHWWUOgWSsi.",
        "IWWHWUOgHWSsi.",
        "IWWUWOgHWWSsi.",
        "ISSSGgSSSSssi.",
        ".ISSOssiSSsi..",
        "..SSI.........",
        "..Si..........",
        "..i...........",
    ),
    "setting_particles": (
        "..........H...",
        "....r....HIH..",
        "...rrR....H...",
        "....R.........",
        ".......H......",
        "......HHG..A..",
        ".....HHH..ALA.",
        "..I..HrRG..A..",
        "..IOHHrGO.....",
        ".IOHHROOOog...",
        ".OOOGgOoogu...",
        "..OgoGoguu....",
        "..uggGguu.....",
        "....uuu.......",
    ),
    "setting_drop_log": (
        "....IUHHg.....",
        "...IHGOOGg....",
        "..IHGOuOOGg...",
        ".IHGOOuOGg....",
        ".HGOOOGGgUu...",
        ".GGGGgGOUggu..",
        ".uuuuuguuUGgu.",
        ".IHUUOHGUUGgu.",
        ".IUGUOGUGUGgu.",
        ".SUGGIHWUUGgu.",
        ".SUGGiSUUUGgu.",
        ".SUUUGUGUUGgu.",
        "..gUgUUUgGgu..",
        "...uuuuuuuu...",
    ),
    "setting_performance": (
        ".....III......",
        "....ISSsi.....",
        "...IWSWSSsi...",
        "..ISBAAAAAasi.",
        ".ISALWWWSAAasi",
        ".ISALMWSRAAasi",
        ".ISALWSRRAAasi",
        ".ISALWRSWAAasi",
        ".ISAAaaaaAAasi",
        ".ISSSSSSSSSssi",
        "..iSBWSSWWssi.",
        "...iSSSSSSssi.",
        "....iiiiiiii..",
    ),
    "setting_auto_save": (
        "...IBBBBBBB...",
        "..IBiBiBiBbb..",
        ".IBBBBBBBBBbb.",
        ".IBPPPBBBBBbb.",
        ".IBPbPTTBBBBb.",
        ".IBPbTLATBBBb.",
        ".IBPaAILATBBb.",
        ".IBPaALaaTBBb.",
        ".IBPaAAaaTBBb.",
        ".IBPTAAAABBBb.",
        ".IBBBBBBBBBbb.",
        ".IBWWWWWWWibb.",
        "..BSSSSSSSib..",
        "...bbbbbbbb...",
    ),
    "setting_buff_sidebar": (
        ".....IWO......",
        ".....WHg......",
        ".....Iag......",
        "....ISWi......",
        "...ILWWAi.....",
        "..ILWWAASi....",
        "..ILWAAaSi....",
        "..ILAAAAai....",
        "..ISAAAAai.A..",
        "...SSaaaaiALA.",
        "....iiiii..A..",
        ".I............",
        "IAI...........",
        ".A............",
    ),
    "setting_action_ring": (
        ".........L....",
        ".........L.IA.",
        ".......LAaLAa.",
        "......LAaLAa..",
        ".....LAaIAa...",
        ".....LALAa....",
        "....LAaAa.....",
        ".....Asa......",
        "....IWsa......",
        "...IWssa......",
        "..IWssa.......",
        ".IWssa........",
        "IWssa.........",
        "Wssa..........",
    ),
    "setting_skill_tree": (
        ".....IPCC.....",
        ".....PCcC.....",
        ".....PCcc.....",
        ".....cCc......",
        ".....Ugu......",
        ".....Ugu......",
        ".....Ugu......",
        "...UUgUgUU....",
        "..UUggUGgUU...",
        "..Ug..U..gu...",
        ".LAa..U..IBb..",
        ".ATa..G..Bbb..",
        "..a..Ggu..b...",
        "....Uggu......",
    ),
    "setting_night_vision": (
        ".....CPC......",
        "....PCcCC.....",
        "....CCHgc.....",
        ".....HGO......",
        ".....Gi.......",
        "....ISWIi.....",
        "...ISPWSsi....",
        "..ISPCCCsii...",
        "..IPcCcCsii...",
        "..IPCIGCcsi...",
        "..IPIGOgcci...",
        "...PIHHgcc....",
        "....CPccc.....",
        ".....ccc......",
    ),
    "setting_status_range": (
        "..IIII........",
        ".IWWWS........",
        ".IWSSi........",
        ".IW..SSSSSS...",
        ".IW...WWSSi...",
        ".IW....Sssi...",
        ".IW..IISSSSi..",
        ".IW.IWWWWWSSi.",
        ".IWIWSiiiSSSi.",
        ".IWSi....SSSi.",
        ".IWgHHGGGOggi.",
        ".IWGoGoGoGooi.",
        "..Sgoooooooi..",
        "...iiiiiiiii..",
    ),
    "setting_dps": (
        "......HGG.....",
        "......GOg..R..",
        "....IHgggg.Rr.",
        "...IHGGGOggR..",
        "..IHGGGggggo..",
        ".IHGuuuuugGgu.",
        ".IHGurruugGgu.",
        ".IHGurRrRgGgu.",
        ".IHGuuRrrgGgu.",
        ".IHGuuuuuOgou.",
        "..HGOGOGGggu..",
        "...GOGggGGgu..",
        "....ggggggu...",
        ".....uuuuu....",
    ),
    "setting_save_guide": (
        "...IHGggggg...",
        "..IHGGGGGgGU..",
        ".IHGbBBBBHGgU.",
        ".HGIBbbbBHGgu.",
        ".HGPpCPPPHGgu.",
        ".HGPCCCCPHGgu.",
        ".HGPpCPPPHGgu.",
        ".HGbBBBBBHGgu.",
        ".HGHHHHHHGGgu.",
        ".HGHHHMGHHGgu.",
        ".HGHHMMmHHgou.",
        ".HGHHHMmHHgou.",
        "..GWWWWWWUuu..",
        "...UUUUUUu....",
    ),
    "setting_action_ring_cooldown": (
        "......HGG.....",
        "......Gog.....",
        "....LHGGG.....",
        "...LAAaaaa....",
        "..IAALAAAaa...",
        ".IAAaiAiaAaa..",
        ".ILAaIGiaAaai.",
        ".ILAaIGHiAaai.",
        ".ILAaIHHiaaai.",
        ".ILAaiiiiAaai.",
        "..IAAAAAaaai..",
        "...AAAAaaai...",
        "....aaaaii....",
        ".....iiii.....",
    ),
    "setting_equipped_skill_cooldown": (
        "..IPPPPCC.....",
        ".IPCCCCCcp....",
        ".IPICCCCCcp...",
        ".PCICCPCccp...",
        ".PCICCPPccp...",
        ".PCICCCCIGGgg.",
        ".PCCCCCIHWWSg.",
        ".PCCCCC.HWGg..",
        ".PCCCCC..Gg...",
        ".PCCCcc..Gg...",
        ".Cccccc.HGgg..",
        "..ccccc.HHOGg.",
        "...ccc.IHGGgg.",
        ".......ggggg..",
    ),
    "setting_world_name": (
        ".........IW...",
        "..II....IWHG..",
        ".IWHGUUIWHGGu.",
        ".IHAmGUHAmGGu.",
        ".IHAAMUHAmGGu.",
        ".IHAMMUHAAMGu.",
        ".IHMmmAHAAAGu.",
        ".IHAMAAHBBAGu.",
        ".IHBBAAHBBAGu.",
        ".IHBBAAUBABGu.",
        ".IHAAGGUUHHGu.",
        ".IHGGU..UgGgu.",
        "..Ggu....ugu..",
        "...u..........",
    ),
    "setting_area_name": (
        ".....IHGG.....",
        "....IHGGGg....",
        "....Goggog....",
        "...IHGGGGgg...",
        "..IHGuuuuGgg..",
        ".IHGUSiSUUGgu.",
        ".IHGSIRRiSGgu.",
        ".IHGUWRrSUGgu.",
        ".IHGSBSiUUGgu.",
        ".IHGSbUSUSGgu.",
        "..HGGuuuuGgu..",
        "...GGGGGGgu...",
        "....gggggu....",
        ".....uuuu.....",
    ),
    "setting_ping": (
        ".........r....",
        ".......r..R...",
        ".....r..R.....",
        "......R.......",
        "......r.......",
        ".....rRR......",
        ".....rRR......",
        "......Gg......",
        ".....IGg......",
        "....IGGg......",
        "...IGggo......",
        "..ISWSSsSi....",
        ".IWSSsSSssi...",
        ".iiiiiiiiii...",
    ),
    "setting_dodge_charge": (
        "..........GG..",
        ".........GWo..",
        "........GWGo..",
        ".......GWHo...",
        "......GWGoo...",
        ".....GWGoo....",
        "....GWHoo.....",
        "...GWGoo......",
        "..GWGoo.B.....",
        "..GGoo.Bb.B...",
        ".IGoo..BBBb.B.",
        ".Goo....BBb.Bb",
        ".oo.........BB",
        "..i...........",
    ),
    "setting_screen_hud": (
        "...IIIIIIIII..",
        "..IISSWSSSSSi.",
        ".IWLaAAaaAasi.",
        ".ISALAAaaAasi.",
        ".SSALAAagHasi.",
        ".SSAAAaagGasi.",
        ".SSAAAaaaaasi.",
        ".SSAAaaaaiaSi.",
        ".SSSSSSSSSsSi.",
        "..iiiiiiiiii..",
        ".....SSsi.....",
        "....ISSssi....",
        "...WWSSsssi...",
        "...iiiiiiii...",
    ),
    # スキル管理の空き枠。右下の個数表示を避け、芽と稲妻で種類を区別する。
    "skill_left": (
        "...HH.Sss...", "..HWH.SSss..", ".HWHH.SSSsi.", ".HHHG.SSSsi.",
        ".HHGG.SSSsi.", ".GGGG.SSssi.", ".iiiiiiiiii.", ".SSSSSSSSsi.",
        ".SSSSSSSssi.", ".sSSSSSsssi.", "..sSSSsssi..", "...sssssi...",
    ),
    "skill_passive": (
        ".......MMMM.", "......MWHMM.", "......MHMMm.", "......MMmm..",
        ".MMMM.mm....", ".MHMMmm.....", ".mMMMmm.....", "..mmmMm.....",
        ".....Mm.....", ".....Mm.....", "....mmm.....", "............",
    ),
    "skill_active": (
        ".....LLLBB..", "....LWLBB...", "...LWLBB....", "..LWLBB.....",
        ".LLWLLLLLBb.", ".BBBBBLLBb..", ".....LLBb...", "....LLBb....",
        "...LLBb.....", "...LBb......", "..Bb........", ".b..........",
    ),
    "skill_locked": (
        "....SSSS....", "...SWWWSs...", "..SWs..SSs..", "..SS....Ss..",
        "..SS....Ss..", ".SSSSSSSSSs.", ".Sssssssssi.", ".SsssKKsssi.",
        ".SsssKKsssi.", ".Sssssssssi.", ".iiiiiiiiii.", "............",
    ),
    "skill_preset_selected": (
        "..WHHHHHHHG.", ".HGGGGGGGGg.", ".HGguuuugGg.", ".HGguuuuIHg.",
        ".HGIHuuIHGg.", ".HGHIIIHgGg.", ".HGgHIHugGg.", ".HGGGGGGGGg.",
        ".Hggggggggg.", ".GIWWWWWWWg.", ".GSSSSSSSSg.", "..Ggggggggg.",
    ),
    "skill_preset": (
        "..SSSSSSSSs.", ".Sssssssssi.", ".Ssiuuuuisi.", ".Ssissssisi.",
        ".Ssiuuuuisi.", ".Ssissssisi.", ".Ssiuuuuisi.", ".Sssssssssi.",
        ".Siiiiiiiii.", ".sWSSSSSSSi.", ".sssssssssi.", "..iiiiiiiii.",
    ),
    # 冒険記録。集計・探索先・絞り込みの絵柄と未発見の石板。
    "bestiary_summary": (
        "..............", ".WWWWW..WWWWW.", "OWHHHHUUHHHHWo", "OWIIIHUUHIIIWo",
        "OWIIAHUUHuuuWo", "OWIIAHUUHIIIWo", "OWIMAHUUHuuuWo", "OWIMAHUUHIIIWo",
        "OWOMAHUUHuuIWo", "OWOMAHUUHIIIWo", "OHHHHHUUHHHHHo", "ooooooRRoooooo",
        "......Rr......", "......R.......",
    ),
    "bestiary_field": (
        ".....MMM....", "...MMMHMMM..", ".MMMHHMMMMm.", "MMMMMMMMmmmM",
        "mMMMMMmmmmmm", "umMMmmmmmumu", "Uomummuumuou", "oUUUomuoouoo",
        "UouUuUuouuou", ".UUoouuouuo.", "...UUUuou...", ".....Uu.....",
    ),
    "bestiary_dungeon": (
        "..MMSSSSSSSS..", ".MmmiSSSSiSSs.", "MmmmiSSSSiSSss", "miiiiiiiiiiiis",
        "sSSSSiWWiSSSSs", "sSSsiiiiiiSSss", "iiis......siii", "sSsi......iSSs",
        "sSsi......iSss", "iiii......imii", "sMsi......immM", "MmmSssssssSMmm",
    ),
    "bestiary_instance": (
        "H............H", "HG..........GH", "WHG.SSSSSS.GHW", ".GOiSssssSiOG.",
        "..gSssSSssSg..", "..ssiissiiis..", "..siRRiiRRis..", "..siiriiriis..",
        "...sssiisss...", "....SiSSiS....", "....siSSis....", ".....iiii.....",
    ),
    "bestiary_all": (
        "HHHHHHHHHHHH", "Uoooooooooou", "UKrKKBMKPPKu", "UrRHKBMKPpRu",
        "URRgGbmgppRu", "UOOOOOOOOOOu", "Uuuuuuuuuuuu", "UKKHBKKKrBKu",
        "UBMHBRHrrBMu", "UbmgbrgRRbmu", "UOOOOOOOOOOu", "oooooooooooo",
    ),
    "bestiary_filter": (
        "..............", ".WWSSSSSSSSSS.", "WSSssssssssssi", "Siiiiiiiiiiisi",
        "SSSSSSSSSSSSsi", ".ssSSSSSSsssi.", "..sSSssssssi..", "...sSSssssi...",
        "....sSSssi....", ".....SSsi.....", ".....SSsi.....", ".....issi.....",
    ),
    "bestiary_search": (
        "...HHHH.....", "..HGGGGG....", ".HGbLLabG...", "HGbLWLAabg..",
        "HGLLLAAaag..", "GGaAAAaaag..", ".Gbaaaabgg..", "..GgggggHg..",
        "...gggg.HGg..", ".........HOo.", "..........OOo", "...........ou",
    ),
    "bestiary_unknown": (
        ".ssssssssss.", "siiiiiiiiiis", "siisSSSSsiis", "siSSiiiiSSis",
        "sissiiiiSSis", "siiiiiSSSiis", "siiiiSSiiiis", "siiiiiiiiiis",
        "siiiiSSiiiis", "siiiiSSiiiis", "siiiiiiiiiis", ".ssssssssss.",
    ),
    "skill_unavailable": (
        "....rrr.....", "...rRRRr....", "..rR...Rr...", "..rR...Rr...",
        "..rR...Rr...", ".rrrrrrrrr..", "rRRRRRRRRRR.", "rRRRWWRRRRR.",
        "rRRRWWRRRRR.", "rRRRRWRRRRR.", ".RRRRRRRRR..", "..RRRRRRR...",
    ),
}


def mirror(pattern: tuple[str, ...]) -> tuple[str, ...]:
    return tuple(row[::-1] for row in pattern)


PATTERNS["previous"] = mirror(PATTERNS["next"])
PATTERNS["down"] = PATTERNS["up"][::-1]
ROLES = (
    *PATTERNS, *FILLER_ROLES, *PICTOGRAMS, *MENU_ICON_DRAWINGS,
    *WEAPON_CATEGORY_DRAWINGS, *EQUIPMENT_STATE_ROLES, *EQUIPMENT_SLOT_ROLES,
)


def chunk(kind: bytes, data: bytes) -> bytes:
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)


def png(pixels: list[list[tuple[int, int, int, int]]]) -> bytes:
    height, width = len(pixels), len(pixels[0])
    raw = b"".join(b"\0" + bytes(c for rgba in row for c in rgba) for row in pixels)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def scale(pixels: list[list[tuple[int, int, int, int]]], factor: int) -> list[list[tuple[int, int, int, int]]]:
    return [[color for color in row for _ in range(factor)] for row in pixels for _ in range(factor)]


def at_slot_size(pixels: list[list[tuple[int, int, int, int]]]) -> list[list[tuple[int, int, int, int]]]:
    return [row[1::2] for row in pixels[1::2]]


def legacy_design(role: str, source: dict) -> list[list[tuple[int, int, int, int]]]:
    if role in FILLER_ROLES:
        # The item still occupies the slot; only the underlying GUI should show.
        return [[COLORS["."]] * 16 for _ in range(16)]

    recessed = role in RECESSED_ROLES
    pictogram = role in PICTOGRAMS
    if pictogram and not recessed:
        pixels = [[COLORS["."]] * 16 for _ in range(16)]
    else:
        palette = RECESSED_COLORS if recessed else BUTTON_COLORS
        pixels = [[palette[c] for c in row] for row in source["rows"]]

    pattern = PICTOGRAMS[role] if pictogram else PATTERNS[role]
    max_size = 14 if pictogram else 10
    width = max(map(len, pattern))
    if len(pattern) > max_size or width > max_size:
        raise ValueError(f"Glyph outside inner {max_size}x{max_size} design area: {role}")
    left = (16 - width) // 2
    top = (16 - len(pattern)) // 2

    # A contour keeps free-standing symbols legible over both editions' slot colors.
    # Framed controls keep their smaller, offset shadow.
    outline = ((0, -1), (-1, 0), (1, 0), (0, 1), (1, 1)) if pictogram else ((1, 1),)
    for y, row in enumerate(pattern):
        for x, c in enumerate(row):
            if c != ".":
                for dx, dy in outline:
                    pixels[top + y + dy][left + x + dx] = COLORS["K"]
    for y, row in enumerate(pattern):
        for x, c in enumerate(row):
            if c != ".":
                pixels[top + y][left + x] = COLORS[c]
    if not pictogram and not recessed:
        # Highlight the upper and left rim of navigation and confirmation buttons.
        for i in range(3, 13):
            pixels[13][i] = BUTTON_EDGE_SHADE
            pixels[i][13] = BUTTON_EDGE_SHADE
    return pixels


def distributed_design(role: str, source: dict) -> list[list[tuple[int, int, int, int]]]:
    if role in MENU_ICON_DRAWINGS:
        return menu_icon(role)
    if role in WEAPON_CATEGORY_DRAWINGS:
        return weapon_category_icon(role)
    if role in EQUIPMENT_STATE_ROLES:
        return equipment_state_icon(role)
    if role in EQUIPMENT_SLOT_ROLES:
        return equipment_slot_icon(role)
    return scale(legacy_design(role, source), 2)


def design(role: str, source: dict) -> list[list[tuple[int, int, int, int]]]:
    """Return the native slot sample used by the GUI panel preview."""
    return at_slot_size(distributed_design(role, source))


def preview(path: Path, designs: dict[str, list]) -> None:
    # Each cell shows native16, distributed32 and magnified64. A light strip
    # also exposes transparency and contour quality against a bright surface.
    width, cell_w, cell_h = 980, 140, 108
    height = ((len(ROLES) + 6) // 7) * cell_h
    canvas = [[(32, 39, 46, 255)] * width for _ in range(height)]
    for i, role in enumerate(ROLES):
        cx, cy = (i % 7) * cell_w, (i // 7) * cell_h
        distributed = designs[role]
        native = at_slot_size(distributed)
        for art, ox, oy in ((native, 6, 8), (distributed, 27, 8), (scale(distributed, 2), 65, 8)):
            for y, row in enumerate(art):
                for x, color in enumerate(row):
                    if color[3]:
                        canvas[cy + oy + y][cx + ox + x] = color
        for y in range(80, 104):
            for x in range(4, 136):
                canvas[cy + y][cx + x] = (213, 216, 200, 255)
        for y, row in enumerate(native):
            for x, color in enumerate(row):
                if color[3]:
                    canvas[cy + 84 + y][cx + 9 + x] = color
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png(canvas))
    path.with_suffix(".json").write_text(json.dumps({"columns": 7, "cell_width": cell_w,
        "cell_height": cell_h, "roles": list(ROLES)}, indent=2) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Compare existing art without writing")
    parser.add_argument("--preview", type=Path, help="Optional untracked review sheet path")
    args = parser.parse_args()
    source = json.loads(SOURCE.read_text(encoding="utf-8-sig"))
    if source["width"] != 16 or source["height"] != 16 or len(source["rows"]) != 16:
        raise ValueError("Source relief must be 16x16")
    mismatches = []
    designs = {}
    for role in ROLES:
        art = distributed_design(role, source)
        designs[role] = art
        data = png(art)
        for directory in (JAVA, BEDROCK):
            path = directory / f"gui_{role}.png"
            if args.check:
                if not path.exists() or path.read_bytes() != data:
                    mismatches.append(str(path.relative_to(ROOT)))
            else:
                directory.mkdir(parents=True, exist_ok=True)
                path.write_bytes(data)
    if args.preview:
        preview(args.preview, designs)
    if mismatches:
        print("GUI regeneration differs:\n" + "\n".join(mismatches))
        return 1
    digest = hashlib.sha256(b"".join(png(designs[r]) for r in ROLES)).hexdigest()
    print(f"GUI art {'verified' if args.check else 'generated'}: {len(ROLES)} roles, both editions; SHA256 {digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
