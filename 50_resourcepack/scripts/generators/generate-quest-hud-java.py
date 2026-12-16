#!/usr/bin/env python3
"""Generate/check the Java quest and location HUDs from pinned vanilla shaders.

Generation: --clients-dir DIR containing SHA-1-verified 1.21.11/26.1/26.2/26.3.jar.
Checking and the static preview need the committed pack assets and Pillow.
This is a resource-pack preview, never a Minecraft client screenshot.
"""
import argparse
import hashlib
import io
import json
import math
import os
from pathlib import Path
import re
import struct
import sys
import zipfile

import dodge_charges_hud
import minecraft_pixel_font

PACK = Path(__file__).resolve().parents[2]
VARIANTS = [
    ('1.21.11', 'ba2df812c2d12e0219c489c4cd9a5e1f0760f5bd', '0d0fbb2b68614be09056a25cecfbf068ab05b947003c9efa3bb3ad813d544dbd', '', 'rendertype_text'),
    ('26.1', '191771837687b766537a8c4607cb6fad79c533a1', '668142b13a06c3c2f731b7083715c0d11f11e44083bea933c0937b70c2daf6ff', 'quest_hud_84/', 'rendertype_text'),
    ('26.2', '2dc72797acbc1b63fc16a11c4ac393605f453754', '4bae202567d0e3020ab948c24dcd8acffaa23460622dc01f8cbc929301e062e5', 'quest_hud_88/', 'text'),
    ('26.3', 'e877b6a07acd633fb3bb475002175cec036e7b87', 'c5aab3569c07200a3d24c40f6ed2a5716b6694acd015b81e763398b7ff3ddc1f', 'quest_hud_97/', 'text'),
]
START = '    // BEGIN ASTRALRECORD QUEST HUD\n'
END = '    // END ASTRALRECORD QUEST HUD\n'
LOCATION_START = '    // BEGIN ASTRALRECORD LOCATION HUD V7\n'
LOCATION_END = '    // END ASTRALRECORD LOCATION HUD V7\n'
RING_START = '    // BEGIN ASTRALRECORD ACTION RING COOLDOWN HUD\n'
RING_END = '    // END ASTRALRECORD ACTION RING COOLDOWN HUD\n'
RING_MARKER = 226
RING_RADIUS = 21
RING_SLOT = 14
RING_SIZE = RING_RADIUS * 2 + RING_SLOT
RING_HOTBAR_HALF = 91
RING_OFFHAND_WIDTH = 30
RING_HUD_GAP = 8
RING_COMPACT_SIZE = 32
RING_WIDE_CENTER_FROM_BOTTOM = 48
WIDTH = 172
ROW_HEIGHT = 13
PADDING = 3
MAX_ROWS = 10
LEFT = 8
TOP = 48
EDGE_MARGIN = 4
PROFILE_HALF_WIDTH = 154
PROFILE_BOTTOM_BAND = 134
GUI_SIZES = ((320, 180), (320, 240), (426, 240), (640, 360), (960, 540), (1920, 1080))
BAR_WIDTH = 18
BAR_LEFT = LEFT + 122
TEXT_COLORS = ((255, 218, 145), (249, 247, 239), (177, 235, 195), (203, 202, 195))
GUIDE_COLORS = ((139, 227, 208), (239, 254, 248), (177, 235, 195), (186, 216, 208))
INK_SHADOW = (28, 32, 33)
TRACK_COLOR = (111, 104, 91)
GROUP_RULE_COLOR = (169, 148, 105)
QUEST_OFFSET = 3
# Keep these indices aligned with LocationHudGlyphs.Palette.
LOCATION_TEXT_COLORS = ((242, 244, 246), (178, 183, 181), (246, 216, 160), (216, 219, 217),
                        (251, 174, 179), (215, 198, 248), (249, 230, 149), (255, 255, 255),
                        (120, 237, 172), (255, 117, 125), (255, 224, 107))
LOCATION_PIXEL_GRAY_COLOR = (213, 218, 216)
LOCATION_MAX_ROWS = 32
LOCATION_ROW_HEIGHT = 12
LOCATION_TEXT_WIDTH = 9
LOCATION_TEXT_HEIGHT = 11
LOCATION_BACKGROUND_MARKER = 128
LOCATION_BACKGROUND_COLOR = (10, 13, 16, 89)
HUD_GAP = 8
ASSETS = PACK / 'assets/astralrecord'
LOCATION_ICON_TEXTURE = ASSETS / 'textures/font/location_hud_adventure_icons.png'
LOCATION_ICON_HASH = PACK / 'versions/location-hud-adventure-icons.sha256'
LOCATION_ICON_PIXELS = (
    # U+EB00: compass with a gold bezel and a diagonal teal needle.
    (
        '...####...',
        '..#ggGg#..',
        '.#gdccgG#.',
        '#gdccTTgG#',
        '#gdcTttdg#',
        '#gcTttcdg#',
        '#gdFtccdg#',
        '.#gFGdgg#.',
        '..#gggg#..',
        '...####...',
    ),
    # U+EB01: right-pointing wooden sign on a post.
    (
        '......#...',
        '.....#H#..',
        '######ww#.',
        '#Hwwwwwwb#',
        '#wbbwHwwb#',
        '######wb#.',
        '...#w##...',
        '...#w#....',
        '...#b#....',
        '...###....',
    ),
    # U+EB02: steel blade with gold quillons and a dark leather grip.
    (
        '.......###',
        '......#SS#',
        '.....#SSs#',
        '....#SSs#.',
        '...#SSs#..',
        '.#G#Ss#...',
        '.#gGs#....',
        '..#gG#....',
        '.#w##.....',
        '###.......',
    ),
)
LOCATION_ICON_PALETTE = {
    '#': '#131820',
    'g': '#c68d36',
    'G': '#ffe094',
    'd': '#865a2c',
    'c': '#293b43',
    'T': '#9af6e0',
    't': '#39bcae',
    'F': '#e6cf9a',
    'H': '#e6ba77',
    'w': '#ac7848',
    'b': '#734c31',
    'S': '#e7f3fa',
    's': '#7d9ab1',
}
PIXEL_TEXTURE = ASSETS / 'textures/font/quest_hud_pixel.png'
HD_TEXTURE = ASSETS / 'textures/font/quest_hud_text_hd.png'
HD_FONT_SHA256 = 'faa5f3656a78b2e2d450d27fe8382c778bc2b6bb5ea29c986664a6a435056ceb'
HD_PIXEL_SHA256 = 'e0aac050153cc047448708e1999627c3299b8c1f8fbadcf6234c39b75cb01893'


def shader_color(color):
    return 'vec3(' + ', '.join(f'{component / 255:.8f}' for component in color) + ')'


def injection(version):
    guard = '#if defined(IS_GUI)' if version in ('26.2', '26.3') else '#if 1'
    vertex = 'gl_VertexIndex' if version == '26.3' else 'gl_VertexID'
    fog = '' if version in ('26.2', '26.3') else '        sphericalVertexDistance = 0.0;\n        cylindricalVertexDistance = 0.0;\n'
    title, objective, complete, overflow = map(shader_color, TEXT_COLORS)
    guide_title, guide_body, guide_complete, guide_overflow = map(shader_color, GUIDE_COLORS)
    return START + f'''{guard}
    // A negative-ascent provider puts only our glyphs below the ActionBar viewport.
    // Check orthographic projection as well: matching world/display colors stay vanilla.
    vec4 questScreen = ModelViewMat * vec4(Position, 1.0);
    float questHeight = 2.0 / abs(ProjMat[1][1]);
    ivec3 questCode = ivec3(round(Color.rgb * 255.0));
    int questType = questCode.r;
    // Text uses red for row count and palette, green for x, blue for row.
    // Shapes use red for kind, green for row count and row, blue for the shape variant.
    bool questText = questType >= 180 && questType < 220;
    bool questFrame = questType == 220;
    int questRows = questText ? (questType - 180) / 4 + 1
        : (questFrame ? questCode.g : questCode.g >> 4);
    int questRow = questText ? questCode.b & 15 : questCode.g & 15;
    bool guideText = (questCode.b & 16) != 0;
    bool textShadow = (questCode.b & 32) != 0;
    bool questTextMarker = questText && questCode.b < 64 && questRow < questRows
        && questCode.g >= {LEFT} && questCode.g < {LEFT + WIDTH};
    bool questShapeMarker = questFrame ? questCode.b < 8 : questRow < questRows
        && ((questType == 221 && questCode.b <= 1)
            || (questType >= 222 && questType <= 223 && (questCode.b & 31) <= {BAR_WIDTH})
            || (questType == 224 && questCode.b < 32 && (questCode.b & 15) < 3)
            || (questType == 225 && (questCode.b & 31) <= {BAR_WIDTH}));
    bool questProjection = abs(ProjMat[3][3] - 1.0) < 0.001 && abs(ProjMat[2][3]) < 0.001;
    // Pixel text uses its own negative ascent; legacy type and every other HUD keep their geometry.
    bool questPixelFont = questTextMarker && questScreen.y > questHeight + 3744.0
        && questScreen.y < questHeight + 3864.0;
    if (questProjection && questRows >= 1 && questRows <= {MAX_ROWS} && (questTextMarker || questShapeMarker)
            && (questPixelFont || (questScreen.y > questHeight + 4000.0
                && questScreen.y < questHeight + 4120.0))) {{
        int questCorner = {vertex} & 3; // TL, BL, BR, TR in the vanilla glyph quad.
        float questMidY = (questPixelFont ? 3779.0 : 4035.5) + (textShadow ? 1.0 : 0.0);
        if ((questScreen.y - questHeight > questMidY) != (questCorner == 1 || questCorner == 2)) {{
            questCorner ^= 2;
        }}
        vec2 questSize = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float panelHeight = float({PADDING * 2} + {ROW_HEIGHT} * questRows);
        float left = clamp(questSize.x - {WIDTH}.0, 0.0, {LEFT}.0);
        // The profile is centered on the combat ActionBar and may extend to center - 154.
        // Include its highest optional class-points row and a four-pixel gap.
        float profileLeft = questSize.x * 0.5 - {PROFILE_HALF_WIDTH}.0;
        float limit = questHeight - {EDGE_MARGIN}.0;
        if (profileLeft < left + {WIDTH}.0) {{
            limit = questHeight - {PROFILE_BOTTOM_BAND}.0;
        }}
        float scale = clamp(min((questSize.x - left) / {WIDTH}.0,
            (limit - {EDGE_MARGIN}.0) / panelHeight), 0.0, 1.0);
        float top = clamp(limit - panelHeight * scale, {EDGE_MARGIN}.0, {TOP}.0);
        float rowY = top + float({PADDING} + questRow * {ROW_HEIGHT});
        bool guideRow = (questText || questType == 224) && guideText;
        if (!guideRow) rowY += {QUEST_OFFSET}.0;
        vec2 origin;
        vec2 size;
        vec3 tint;
        if (questText) {{
            int palette = (questType - 180) & 3;
            origin = vec2(left + float(questCode.g - {LEFT}), rowY);
            // The dedicated 36x36 atlas retains the original 9x9 logical ink cell.
            size = vec2(questPixelFont ? 8.0 : 9.0);
            if (textShadow) {{
                origin += vec2(1.0);
                tint = questPixelFont ? vec3(0.0) : {shader_color(INK_SHADOW)};
            }} else if (guideText) {{
                tint = palette == 0 ? {guide_title} : palette == 1 ? {guide_body}
                    : palette == 2 ? {guide_complete} : {guide_overflow};
            }} else {{
                tint = palette == 0 ? {title} : palette == 1 ? {objective}
                    : palette == 2 ? {complete} : {overflow};
            }}
        }} else if (questFrame || (questType == 221 && questCode.b == 0)) {{
            // Older servers still send the former panel and heading quads. Emit no surface.
            origin = vec2(left, top);
            size = vec2(0.0);
            tint = vec3(1.0);
        }} else if (questType == 221) {{
            origin = vec2(left + 7.0, rowY - 3.0);
            size = vec2(26.0, 1.0);
            tint = {shader_color(GROUP_RULE_COLOR)};
        }} else if (questType == 224) {{
            bool heading = (questCode.b & 15) == 0;
            origin = vec2(left + (heading ? 6.0 : 11.0), rowY + (heading ? 1.0 : 2.0));
            size = heading ? vec2(6.0, 9.0) : vec2(5.0, 7.0);
            tint = (questCode.b & 15) == 2 ? {complete} : guideText ? {guide_title} : {title};
        }} else {{
            float filled = float(questCode.b & 31);
            float shift = float(questCode.b >> 5) * 2.0;
            bool remaining = questType == 222;
            origin = vec2(left + {BAR_LEFT - LEFT}.0 + shift + (remaining ? filled : 0.0), rowY + 6.0);
            size = vec2(remaining ? {BAR_WIDTH}.0 - filled : filled, 1.0);
            tint = remaining ? {shader_color(TRACK_COLOR)} : questType == 225 ? {complete} : {title};
        }}
        vec2 questPixel = origin + size * vec2(questCorner >= 2 ? 1.0 : 0.0,
            questCorner == 1 || questCorner == 2 ? 1.0 : 0.0);
        vec2 panelOrigin = vec2(left, top);
        if (!questFrame) {{
            questPixel = panelOrigin + (questPixel - panelOrigin) * scale;
        }}
        gl_Position.xy = (vec2(-1.0, 1.0) + questPixel / questSize * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(tint, Color.a);
{fog}    }}
#endif
''' + END


def location_injection(version):
    guard = '#if defined(IS_GUI)' if version in ('26.2', '26.3') else '#if 1'
    vertex = 'gl_VertexIndex' if version == '26.3' else 'gl_VertexID'
    fog = '' if version in ('26.2', '26.3') else '        sphericalVertexDistance = 0.0;\n        cylindricalVertexDistance = 0.0;\n'
    palette = ',\n            '.join(f'ivec3({r}, {g}, {b})' for r, g, b in LOCATION_TEXT_COLORS)
    pixel_gray = ', '.join(map(str, LOCATION_PIXEL_GRAY_COLOR))
    return LOCATION_START + f'''{guard}
    // Shares Quest's pixel and legacy negative-ascent windows with disjoint RGB markers.
    // Red encodes row-count pairs and palette, green is x.
    // Blue: row bits 0-4, shadow bit 5, performance palette bit 6, row-count parity bit 7.
    bool locationLegacyAscent = questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0;
    bool locationPixelAscent = questScreen.y > questHeight + 3744.0 && questScreen.y < questHeight + 3864.0;
    int locationStyle = (questType & 7) + ((questCode.b & 64) >> 3);
    int locationRow = questCode.b & 31;
    bool locationShadow = (questCode.b & 32) != 0;
    bool locationIcon = locationStyle == 7;
    // A SOLID_PIXEL background tile uses red for row count, green for x, blue for row and log2(width).
    bool locationBackground = questType >= {LOCATION_BACKGROUND_MARKER}
        && questType < {LOCATION_BACKGROUND_MARKER + LOCATION_MAX_ROWS};
    int locationRows = locationBackground ? questType - {LOCATION_BACKGROUND_MARKER} + 1
        : (questType / 8) * 2 + 1 + (questCode.b >> 7);
    int locationTileWidth = 1 << (questCode.b >> 5);
    bool locationTextMarker = questType < {LOCATION_BACKGROUND_MARKER} && locationStyle < {len(LOCATION_TEXT_COLORS)}
        && !(locationShadow && locationIcon) && (locationLegacyAscent || (locationPixelAscent && !locationIcon));
    bool locationBackgroundMarker = locationBackground && locationLegacyAscent
        && questCode.g + locationTileWidth <= {WIDTH};
    if (questProjection && questCode.g < {WIDTH} && locationRow < locationRows
            && (locationTextMarker || locationBackgroundMarker)) {{
        const ivec3 palette[{len(LOCATION_TEXT_COLORS)}] = ivec3[{len(LOCATION_TEXT_COLORS)}](
            {palette});
        vec2 screen = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float right = screen.x - {LEFT}.0;
        float height = float({LOCATION_ROW_HEIGHT} * locationRows);
        float limit = questHeight - {EDGE_MARGIN}.0;
        // Keep the unchanged Quest geometry and its gap available on narrower screens.
        float leftLimit = {LEFT + WIDTH + HUD_GAP}.0;
        if (max(leftLimit, right - {WIDTH}.0) < screen.x * 0.5 + {PROFILE_HALF_WIDTH}.0) {{
            limit = questHeight - {PROFILE_BOTTOM_BAND}.0;
        }}
        float scale = clamp(min((right - leftLimit) / {WIDTH}.0,
            (limit - {EDGE_MARGIN}.0) / height), 0.0, 1.0);
        vec2 windowOrigin = vec2(right - {WIDTH}.0 * scale,
            clamp(limit - height * scale, {EDGE_MARGIN}.0, {TOP}.0));
        vec2 origin = vec2(float(questCode.g), float({LOCATION_ROW_HEIGHT} * locationRow));
        vec2 size;
        vec4 tint;
        if (locationBackground) {{
            size = vec2(float(locationTileWidth), {LOCATION_ROW_HEIGHT}.0);
            tint = vec4({shader_color(LOCATION_BACKGROUND_COLOR[:3])}, {LOCATION_BACKGROUND_COLOR[3] / 255:.8f});
        }} else {{
            origin += locationShadow ? vec2(1.0) : vec2(0.0);
            origin.y += locationIcon || locationPixelAscent ? 1.0 : 0.0;
            // The buff bitmap has 10 ink pixels at the top of a 79-pixel cell.
            size = locationIcon ? vec2(10.0, 79.0)
                : locationPixelAscent ? vec2(8.0) : vec2({LOCATION_TEXT_WIDTH}.0, {LOCATION_TEXT_HEIGHT}.0);
            ivec3 ink = locationPixelAscent && locationStyle == 1
                ? ivec3({pixel_gray}) : palette[locationStyle];
            if (locationShadow) {{
                ink = locationPixelAscent ? ivec3(0) : ink / 4;
            }}
            tint = vec4(vec3(ink) / 255.0, 1.0);
        }}
        int corner = {vertex} & 3;
        float locationMidY = locationBackground ? 4035.5
            : locationIcon ? 4070.5
            : (locationPixelAscent ? 3779.0 : 4036.5) + (locationShadow ? 1.0 : 0.0);
        if ((questScreen.y - questHeight > locationMidY) != (corner == 1 || corner == 2)) {{
            corner ^= 2;
        }}
        vec2 pixel = windowOrigin + (origin + size * vec2(corner >= 2 ? 1.0 : 0.0,
            corner == 1 || corner == 2 ? 1.0 : 0.0)) * scale;
        gl_Position.xy = (vec2(-1.0, 1.0) + pixel / screen * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(tint.rgb, tint.a * Color.a);
{fog}    }}
#endif
''' + LOCATION_END


def ring_injection(version):
    guard = '#if defined(IS_GUI)' if version in ('26.2', '26.3') else '#if 1'
    vertex = 'gl_VertexIndex' if version == '26.3' else 'gl_VertexID'
    fog = '' if version in ('26.2', '26.3') else '        sphericalVertexDistance = 0.0;\n        cylindricalVertexDistance = 0.0;\n'
    return RING_START + f'''{guard}
    // Green packs the empty-slot count and the compacted ordinal. 8 is the hub.
    int ringCount = 8 - (questCode.g >> 4);
    int ringSlot = questCode.g & 15;
    int ringLayer = questCode.b & 7;
    int ringFlags = questCode.b >> 3;
    bool ringHub = questCode.g == 8;
    // Keep the marker separate from Quest, Location and ordinary text.
    if (questProjection && questType == {RING_MARKER}
            && (ringFlags == 0 || dodgeLayoutValid)
            && (ringHub ? ringLayer == 0 : ringSlot < ringCount && ringLayer <= 5)
            && questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0) {{
        vec2 viewportSize = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float hotbarRight = viewportSize.x * 0.5 + {RING_HOTBAR_HALF}.0;
        float profileRight = viewportSize.x * 0.5 + {PROFILE_HALF_WIDTH}.0;
        float combatRight = profileRight + {RING_HUD_GAP}.0;
        float screenRight = viewportSize.x - {EDGE_MARGIN}.0;
        // Bound the right-side Location HUD for any row count.
        float locationLeft = max({LEFT + WIDTH + HUD_GAP}.0, viewportSize.x - {LEFT + WIDTH}.0);
        float locationBottom = min({TOP + LOCATION_ROW_HEIGHT * LOCATION_MAX_ROWS}.0,
            questHeight - (locationLeft < profileRight ? {PROFILE_BOTTOM_BAND}.0 : {EDGE_MARGIN}.0));
        bool wide = combatRight + {RING_SIZE}.0 <= screenRight
            && (combatRight + {RING_SIZE}.0 <= locationLeft
                || questHeight - {RING_WIDE_CENTER_FROM_BOTTOM + RING_SIZE / 2:.1f} >= locationBottom + {EDGE_MARGIN}.0);
        // The compact ring sits below the combat row and clears either main-hand setting.
        float left = wide ? combatRight : hotbarRight + {RING_OFFHAND_WIDTH + 3}.0;
        float compactRightLimit = questHeight - {RING_COMPACT_SIZE + EDGE_MARGIN}.0 < locationBottom + {EDGE_MARGIN}.0
            ? min(screenRight, locationLeft) : screenRight;
        float width = wide ? {RING_SIZE}.0 : clamp(compactRightLimit - left, 0.0, {RING_COMPACT_SIZE}.0);
        float centerFromBottom = wide ? {RING_WIDE_CENTER_FROM_BOTTOM}.0 : width * 0.5 + {EDGE_MARGIN}.0;
        vec2 center = vec2(left + width * 0.5, questHeight - centerFromBottom);
        float top = center.y - width * 0.5;
        // Keep the original ring unless its rectangle intersects the actual charge grid.
        if (width >= 28.0 && top >= {EDGE_MARGIN}.0 && dodgeBounds.z > dodgeBounds.x
                && left < dodgeBounds.z && left + width > dodgeBounds.x
                && top < dodgeBounds.w && top + width > dodgeBounds.y) {{
            float rightLeft = dodgeBounds.z + 3.0;
            float right = rightLeft + width;
            if (right <= screenRight && (right <= locationLeft || top >= locationBottom + {EDGE_MARGIN}.0)) {{
                left = rightLeft;
            }} else {{
                float rightWidth = clamp(compactRightLimit - rightLeft, 0.0, {RING_COMPACT_SIZE}.0);
                if (rightWidth >= 28.0 && questHeight - rightWidth >= {EDGE_MARGIN * 2}.0) {{
                    left = rightLeft;
                    width = rightWidth;
                    top = questHeight - width - {EDGE_MARGIN}.0;
                }} else {{
                    float bottom = dodgeBounds.y - {EDGE_MARGIN}.0;
                    width = min(width, bottom - {EDGE_MARGIN}.0);
                    if (left + width > locationLeft && bottom - width < locationBottom + {EDGE_MARGIN}.0) {{
                        width = max(locationLeft - left, bottom - locationBottom - {EDGE_MARGIN}.0);
                    }}
                    width = max(0.0, width);
                    top = bottom - width;
                }}
            }}
            center = vec2(left, top) + width * 0.5;
        }}
        float scale = width / {RING_SIZE}.0;
        bool fits = width >= 28.0 && top >= {EDGE_MARGIN}.0;
        float size = (ringHub ? {RING_SIZE}.0 : {RING_SLOT}.0) * scale;
        if (!ringHub) {{
            float angle = 6.28318530718 * float(ringSlot) / float(ringCount);
            center += vec2(sin(angle), -cos(angle)) * {RING_RADIUS}.0 * scale;
            float column = ringLayer == 2 ? -2.5 : ringLayer == 3 ? 2.5
                : ringLayer == 4 ? -4.0 : ringLayer == 5 ? 4.0 : 0.0;
            center.x += column * scale;
        }}
        if (!fits) {{
            size = 0.0; // Preserve the zero-advance protocol but never obscure existing HUDs.
        }}
        int corner = {vertex} & 3;
        if ((questScreen.y - questHeight > 4038.0) != (corner == 1 || corner == 2)) {{
            corner ^= 2;
        }}
        vec2 position = center + size * vec2(corner >= 2 ? 0.5 : -0.5,
            corner == 1 || corner == 2 ? 0.5 : -0.5);
        gl_Position.xy = (vec2(-1.0, 1.0) + position / viewportSize * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(1.0, 1.0, 1.0, Color.a);
{fog}    }}
#endif
''' + RING_END


def ring_geometry(marker, width, height):
    red, encoded_slot, layer = marker
    count = 8 - (encoded_slot >> 4)
    slot = encoded_slot & 15
    hub = encoded_slot == 8
    layout, layer = divmod(layer, 8)
    if (red != RING_MARKER or (layout and not dodge_charges_hud.valid_layout(layout))
            or not (layer == 0 if hub else 0 <= slot < count and layer <= 5)):
        return None
    profile_right = width * .5 + PROFILE_HALF_WIDTH
    combat_right = profile_right + RING_HUD_GAP
    screen_right = width - EDGE_MARGIN
    location_left = max(LEFT + WIDTH + HUD_GAP, width - LEFT - WIDTH)
    location_bottom = min(TOP + LOCATION_ROW_HEIGHT * LOCATION_MAX_ROWS,
        height - (PROFILE_BOTTOM_BAND if location_left < profile_right else EDGE_MARGIN))
    wide_right = combat_right + RING_SIZE
    wide_top = height - RING_WIDE_CENTER_FROM_BOTTOM - RING_SIZE * .5
    wide = wide_right <= screen_right and (wide_right <= location_left or wide_top >= location_bottom + EDGE_MARGIN)
    left = combat_right if wide else width * .5 + RING_HOTBAR_HALF + RING_OFFHAND_WIDTH + 3
    compact_limit = (min(screen_right, location_left)
        if height - RING_COMPACT_SIZE - EDGE_MARGIN < location_bottom + EDGE_MARGIN else screen_right)
    size = RING_SIZE if wide else max(0, min(compact_limit - left, RING_COMPACT_SIZE))
    center_from_bottom = RING_WIDE_CENTER_FROM_BOTTOM if wide else size * .5 + EDGE_MARGIN
    cx, cy = left + size * .5, height - center_from_bottom
    top = cy - size * .5
    if layout and size >= 28 and top >= EDGE_MARGIN:
        x, y, _, _, _, dodge_width, dodge_height = dodge_charges_hud.placement(width, height, layout)
        if rectangles_intersect((left, top, size, size), (x, y, dodge_width, dodge_height)):
            right_left = x + dodge_width + 3
            right = right_left + size
            if right <= screen_right and (right <= location_left or top >= location_bottom + EDGE_MARGIN):
                left = right_left
            else:
                right_size = max(0, min(compact_limit - right_left, RING_COMPACT_SIZE))
                if right_size >= 28 and height - right_size >= 2 * EDGE_MARGIN:
                    left, size, top = right_left, right_size, height - right_size - EDGE_MARGIN
                else:
                    bottom = y - EDGE_MARGIN
                    size = min(size, bottom - EDGE_MARGIN)
                    if left + size > location_left and bottom - size < location_bottom + EDGE_MARGIN:
                        size = max(location_left - left, bottom - location_bottom - EDGE_MARGIN)
                    size = max(0, size)
                    top = bottom - size
            cx, cy = left + size * .5, top + size * .5
    scale = size / RING_SIZE
    fits = size >= 28 and top >= EDGE_MARGIN
    if not hub:
        angle = math.tau * slot / count
        dx, dy = math.sin(angle), -math.cos(angle)
        cx += (dx * RING_RADIUS + (0, 0, -2.5, 2.5, -4, 4)[layer]) * scale
        cy += dy * RING_RADIUS * scale
        size = RING_SLOT * scale
    if not fits:
        size = 0
    return (cx - size * .5, cy - size * .5, size, size), (255, 255, 255, 255)


def rectangles_intersect(first, second):
    x, y, w, h = first
    xx, yy, ww, hh = second
    return (min(w, h, ww, hh) > 0 and x < xx + ww and x + w > xx
            and y < yy + hh and y + h > yy)


def verify_ring_geometry():
    for width, height in GUI_SIZES + ((312, 180), (443, 250), (444, 250), (667, 180),
                                     (668, 180), (720, 180), (720, 540), (796, 180)):
        ring, _ = ring_geometry((RING_MARKER, 8, 0), width, height)
        left, top, size, _ = ring
        assert size >= 28 and top >= EDGE_MARGIN and left + size <= width - EDGE_MARGIN
        assert left >= width * .5 + RING_HOTBAR_HALF + RING_OFFHAND_WIDTH
        if math.isclose(size, RING_SIZE):
            assert left == width * .5 + PROFILE_HALF_WIDTH + RING_HUD_GAP
        else:
            assert size <= RING_COMPACT_SIZE and math.isclose(top + size, height - EDGE_MARGIN)
        for rows in range(1, LOCATION_MAX_ROWS + 1):
            lx, ly, lscale = location_placement(width, height, rows)
            assert left + size <= lx + 1e-8 or top >= ly + LOCATION_ROW_HEIGHT * rows * lscale
        for count in range(1, 9):
            for ordinal in range(count):
                slot = ((8 - count) << 4) | ordinal
                rect, _ = ring_geometry((RING_MARKER, slot, 0), width, height)
                dx = rect[0] + rect[2] / 2 - (left + size / 2)
                dy = rect[1] + rect[3] / 2 - (top + size / 2)
                angle = math.atan2(dx, -dy)
                assert abs(math.remainder(angle - math.tau * ordinal / count, math.tau)) < 1e-8
        for slot in range(8):
            base, _ = ring_geometry((RING_MARKER, slot, 0), width, height)
            digit_l, _ = ring_geometry((RING_MARKER, slot, 2), width, height)
            digit_r, _ = ring_geometry((RING_MARKER, slot, 3), width, height)
            triple_l, _ = ring_geometry((RING_MARKER, slot, 4), width, height)
            triple_r, _ = ring_geometry((RING_MARKER, slot, 5), width, height)
            assert triple_l[0] < digit_l[0] < base[0] < digit_r[0] < triple_r[0]
            assert triple_l[1] == digit_l[1] == base[1] == digit_r[1] == triple_r[1]
            # Three 3px digit faces occupy 11px of a 14px plate before scaling.
            scale = base[2] / RING_SLOT
            assert math.isclose(triple_r[0] - triple_l[0], 8 * scale)
            assert 8 + 3 < RING_SLOT
    for width, height in ((300, 180), (311, 180), (640, 60)):
        assert ring_geometry((RING_MARKER, 8, 0), width, height)[0][2] == 0
    assert ring_geometry((RING_MARKER, 8, 1), 640, 360) is None
    assert ring_geometry((RING_MARKER, 9, 0), 640, 360) is None
    print('Action ring: right-side placement, offhand clearance, text offsets and Location separation passed.')


def verify_dodge_geometry():
    edge_cases = ((271, 54), (271, 55), (271, 180), (276, 180), (281, 180), (312, 180),
                  (320, 60), (340, 180), (404, 180), (444, 250), (668, 180), (720, 180), (796, 180))
    attack_right = dodge_charges_hud.ATTACK_RIGHT
    open_right = dodge_charges_hud.OPEN_RIGHT
    offhand_right = dodge_charges_hud.OFFHAND_RIGHT
    assert dodge_charges_hud.attack_indicator_rect(640, 360) == (417, 340, 18, 18)
    for width, height in GUI_SIZES + edge_cases:
        legacy_ring, _ = ring_geometry((RING_MARKER, 8, 0), width, height)
        for mode in (attack_right, open_right, offhand_right):
            for maximum in range(1, 7):
                layout = dodge_charges_hud.layout_code(maximum, mode)
                left, top, size, stride, columns, grid_width, grid_height = (
                    dodge_charges_hud.placement(width, height, layout))
                bounds = left, top, grid_width, grid_height
                ring, _ = ring_geometry((RING_MARKER, 8, layout << 3), width, height)
                assert not rectangles_intersect(bounds, ring)
                if not rectangles_intersect(bounds, legacy_ring):
                    assert ring == legacy_ring
                elif height >= 60:
                    assert ring[2] >= 28, (width, height, mode, maximum, ring)
                if not size:
                    continue
                assert left >= width // 2 + 94 + 30 * (mode == offhand_right)
                assert top >= EDGE_MARGIN and left + grid_width <= width - EDGE_MARGIN
                assert top + grid_height == height - EDGE_MARGIN
                assert stride > size and (maximum - 1) // columns * stride + size == grid_height
                if mode == attack_right:
                    attack = dodge_charges_hud.attack_indicator_rect(width, height)
                    assert not rectangles_intersect(bounds, attack) and not rectangles_intersect(ring, attack)
                for rows in range(1, LOCATION_MAX_ROWS + 1):
                    lx, ly, scale = location_placement(width, height, rows)
                    bottom = ly + LOCATION_ROW_HEIGHT * rows * scale
                    assert left + grid_width <= lx + 1e-8 or top >= bottom
                    assert not ring[2] or ring[0] + ring[2] <= lx + 1e-8 or ring[1] >= bottom

    one_charge = dodge_charges_hud.layout_code(1, attack_right)
    assert ring_geometry((RING_MARKER, 8, one_charge << 3), 444, 250)[0] == (384, 174, 56, 56)
    three_charges = dodge_charges_hud.layout_code(3, attack_right)
    assert ring_geometry((RING_MARKER, 8, three_charges << 3), 404, 180)[0] == (363, 144, 32, 32)
    six_charges = dodge_charges_hud.layout_code(6, offhand_right)
    assert dodge_charges_hud.placement(271, 180, six_charges) == (259, 129, 7, 8, 1, 7, 47)
    assert dodge_charges_hud.placement(271, 55, six_charges)[1:3] == (4, 7)
    assert dodge_charges_hud.placement(271, 54, six_charges)[2] == 0
    assert dodge_charges_hud.placement(271, 54, dodge_charges_hud.layout_code(1, offhand_right))[2] == 7
    assert dodge_charges_hud.placement(320, 180, six_charges)[4] == 3
    assert ring_geometry((RING_MARKER, 8, six_charges << 3), 320, 180)[0] == (284, 125, 32, 32)
    assert dodge_charges_hud.geometry((227, 1, one_charge), 640, 360) is None
    assert dodge_charges_hud.geometry((227, 0, 1), 640, 360) is None
    assert ring_geometry((RING_MARKER, 8, 16), 640, 360) is None
    assert ring_geometry((RING_MARKER, 8, 32), 640, 360) is None
    print('Dodge charges: actual-size bounds, attack indicator clearance, one-column fallback and ring intersection passed.')


def generated_fonts():
    font = json.loads((PACK / 'assets/astralrecord/font/profile_hud_class_name_compact.json').read_text())
    for provider in font['providers']:
        if provider['type'] == 'bitmap':
            provider.update(file='astralrecord:font/quest_hud_text_hd.png', height=9, ascent=-4096)
    solid = {'type': 'bitmap', 'file': 'astralrecord:font/quest_hud_pixel.png',
             'height': 9, 'ascent': -4096, 'chars': ['\ue010\ue011\ue012\ue013\ue014']}
    font['providers'].append(solid)
    spacing = {'providers': [{'type': 'space', 'advances': {chr(0xE000 + n): -n for n in range(1, 12)}}]}
    buff = json.loads((PACK / 'assets/astralrecord/font/buff_hud.json').read_text())
    icons = next(provider for provider in buff['providers'] if provider['type'] == 'bitmap')
    icons['ascent'] = -4096
    adventure = {'type': 'bitmap', 'file': 'astralrecord:font/location_hud_adventure_icons.png',
                 'height': 79, 'ascent': -4096, 'chars': ['\ueb00\ueb01\ueb02']}
    return {'quest_hud': font, 'quest_hud_space': spacing,
            'location_hud_icons': {'providers': [icons, adventure]}}


def location_icon_texture():
    from PIL import Image, ImageColor

    ink_size = 10
    cell_height = 79
    atlas = Image.new('RGBA', (ink_size * len(LOCATION_ICON_PIXELS), cell_height))
    palette = {key: ImageColor.getcolor(color, 'RGBA') for key, color in LOCATION_ICON_PALETTE.items()}
    for index, rows in enumerate(LOCATION_ICON_PIXELS):
        assert len(rows) == ink_size and all(len(row) == ink_size for row in rows)
        for y, row in enumerate(rows):
            for x, pixel in enumerate(row):
                if pixel != '.':
                    atlas.putpixel((index * ink_size + x, y), palette[pixel])
        ink = atlas.crop((index * ink_size, 0, (index + 1) * ink_size, cell_height)).getbbox()
        # The rightmost ink column plus vanilla's spacing pixel gives an advance of 11.
        assert ink and ink[2] == ink_size and ink[3] <= ink_size
    output = io.BytesIO()
    atlas.save(output, format='PNG', optimize=True)
    return output.getvalue()


def pixel_texture():
    from PIL import Image, ImageDraw
    retina = Image.new('RGBA', (60, 18))
    retina.paste('white', (0, 0, 12, 18))
    for index in range(1, 5):
        # Neutral luminance lets the shader tint the same glyph for guide or quest.
        tile = Image.new('RGBA', (12, 18))
        ink = ImageDraw.Draw(tile)
        dark, light = '#3d4345', '#ffffff'
        if index == 1:
            ink.polygon([(5, 0), (11, 8), (6, 16), (0, 8)], fill=dark)
            ink.line([(5, 1), (10, 8), (5, 15), (0, 8), (5, 1)], fill=light, width=1)
            ink.polygon([(5, 5), (8, 8), (5, 11), (3, 8)], fill=light)
        elif index == 2:
            ink.polygon([(5, 3), (11, 9), (5, 15), (0, 9)], fill=dark)
            ink.line([(5, 4), (10, 9), (5, 14), (1, 9), (5, 4)], fill=light, width=1)
        elif index == 3:
            ink.line([(0, 9), (4, 13), (11, 5)], fill=dark, width=4)
            ink.line([(0, 8), (4, 12), (11, 4)], fill=light, width=2)
        else:
            ink.line([(2, 4), (9, 9), (2, 14)], fill=dark, width=4)
            ink.line([(2, 3), (9, 8), (2, 13)], fill=light, width=2)
            ink.line([(0, 8), (11, 8)], fill=light)
        assert tile.getbbox()[2] == 12  # Plugin sends the same negative advance for all icons.
        retina.paste(tile, (index * 12, 0))
    output = io.BytesIO()
    retina.save(output, format='PNG', optimize=True)
    return output.getvalue()


def rasterize_hd(font_path):
    """Reproduce the quest-only bitmap from the pinned upstream JP bold font."""
    from PIL import Image, ImageDraw, ImageFont
    assert hashlib.sha256(font_path.read_bytes()).hexdigest() == HD_FONT_SHA256, 'Unexpected font source'
    data = json.loads((ASSETS / 'font/profile_hud_class_name_compact.json').read_text())
    g = next(provider for provider in data['providers'] if provider['type'] == 'bitmap')
    fn=font_path
    font=ImageFont.truetype(str(fn),52,index=0)
    src=Image.open(ASSETS/'textures/font/profile_hud_class_name_compact.png').convert('RGBA')
    out=Image.new('RGBA',(src.width*2,len(g['chars'])*36))
    n=0; fallback=0
    for row,line in enumerate(g['chars']):
     for col,c in enumerate(line):
      if c=='\0': continue
      old=src.crop((col*18,row*74,(col+1)*18,row*74+18)).getchannel('A')
      b=old.getbbox()
      if not b:continue
      x0,y0,x1,y1=b
      w=(x1-x0)*2;h=(y1-y0)*2
      if c not in ['…','・','。','、','.','/','-','−','—','＿','_']:
       raw=Image.new('L',(100,100))
       ImageDraw.Draw(raw).text((14,0),c,font=font,fill=255)
       bb=raw.getbbox()
       if bb:
        cv=raw.crop(bb).resize((w,h),Image.Resampling.LANCZOS)
        # Preserve the legacy bitmap provider's rounding and measured right edge.
        if cv.getbbox()[2]!=w:cv.putpixel((w-1,h//2),1)
        n+=1
       else:cv=old.crop(b).resize((w,h),Image.Resampling.NEAREST);fallback+=1
      else:
       cv=old.crop(b).resize((w,h),Image.Resampling.NEAREST);fallback+=1
      assert cv.getbbox()[2]==w
      tile=Image.new('RGBA',(w,h),'white');tile.putalpha(cv)
      out.paste(tile,(col*36+x0*2,row*36+y0*2))
    tex=ASSETS/'textures/font/quest_hud_text_hd.png';out.save(tex,optimize=True)
    assert hashlib.sha256(out.tobytes()).hexdigest() == HD_PIXEL_SHA256, 'Use Pillow 13.0.0 / FreeType 2.14.3'


def verify_font_geometry():
    from PIL import Image
    old = Image.open(ASSETS / 'textures/font/profile_hud_class_name_compact.png').convert('RGBA').getchannel('A')
    new = Image.open(HD_TEXTURE).convert('RGBA')
    assert new.size == (2304, 1872)
    assert hashlib.sha256(new.tobytes()).hexdigest() == HD_PIXEL_SHA256
    new = new.getchannel('A')
    provider = next(p for p in generated_fonts()['quest_hud']['providers'] if p['type'] == 'bitmap')
    for row, chars in enumerate(provider['chars']):
        for col, char in enumerate(chars):
            if char == '\0':
                continue
            before = old.crop((col * 18, row * 74, col * 18 + 18, row * 74 + 74)).getbbox()
            after = new.crop((col * 36, row * 36, col * 36 + 36, row * 36 + 36)).getbbox()
            assert (after[2] if after else 0) == 2 * (before[2] if before else 0), char
    print('Quest font asset pixels and legacy glyph advances verified.')


def assets(clients, check):
    for name, data in generated_fonts().items():
        path = PACK / f'assets/astralrecord/font/{name}.json'
        output = json.dumps(data, ensure_ascii=True, indent=2) + '\n'
        if check:
            assert path.read_text(encoding='utf-8') == output, f'Stale {path}'
        else:
            path.write_text(output, encoding='utf-8')
    location_icons = location_icon_texture()
    for path, output in ((PIXEL_TEXTURE, pixel_texture()), (LOCATION_ICON_TEXTURE, location_icons),
                         (LOCATION_ICON_HASH, hashlib.sha256(location_icons).hexdigest().encode('ascii'))):
        if check:
            assert path.read_bytes() == output, f'Stale {path}'
        else:
            path.write_bytes(output)
    for version, jar_sha, shader_sha, directory, stem in VARIANTS:
        relative = f'assets/minecraft/shaders/core/{stem}.vsh'
        path = (PACK / 'overlays' / directory if directory else PACK) / relative
        block = (injection(version) + location_injection(version)
                 + dodge_charges_hud.injection(version) + ring_injection(version))
        if clients:
            data = (clients / (version + '.jar')).read_bytes()
            assert hashlib.sha1(data).hexdigest() == jar_sha, version + ' client SHA-1 mismatch'
            with zipfile.ZipFile(clients / (version + '.jar')) as z:
                source = z.read(relative).decode()
        else:
            assert check, 'Generation requires --clients-dir'
            source = path.read_text()
            assert source.count(block) == 1, version + ' HUD branch modified'
            source = source.replace(block, '')
        assert hashlib.sha256(source.encode()).hexdigest() == shader_sha, version + ' vanilla shader changed'
        output = source.rsplit('}', 1)[0] + block + '}' + source.rsplit('}', 1)[1]
        if check:
            assert path.read_text() == output, f'Stale {path}'
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(output)


def panel_placement(width, height, rows):
    panel_height = PADDING * 2 + ROW_HEIGHT * rows
    x = min(LEFT, max(0, width - WIDTH))
    limit = height - (PROFILE_BOTTOM_BAND if width * 0.5 - PROFILE_HALF_WIDTH < x + WIDTH else EDGE_MARGIN)
    scale = max(0, min(1, (width - x) / WIDTH, (limit - EDGE_MARGIN) / panel_height))
    y = min(TOP, max(EDGE_MARGIN, limit - panel_height * scale))
    return x, y, scale


def marker_geometry(marker, width, height, pixel_font=False):
    red, green, blue = marker
    text = 180 <= red < 220
    rows = (red - 180) // 4 + 1 if text else green if red == 220 else green >> 4
    row = blue & 15 if text else green & 15
    if pixel_font and not (text and blue < 64 and row < rows and LEFT <= green < LEFT + WIDTH):
        return None
    if not 1 <= rows <= MAX_ROWS:
        return None
    panel_height = PADDING * 2 + ROW_HEIGHT * rows
    x, y, scale = panel_placement(width, height, rows)
    is_guide = (text or red == 224) and bool(blue & 16)
    row_y = PADDING + row * ROW_HEIGHT + (0 if is_guide else QUEST_OFFSET)

    def quad(left, top, width, height, tint):
        return (x + left * scale, y + top * scale, width * scale, height * scale), tint

    if text and blue < 64 and row < rows and LEFT <= green < LEFT + WIDTH:
        shadow = bool(blue & 32)
        palette = GUIDE_COLORS if blue & 16 else TEXT_COLORS
        color = ((0, 0, 0) if pixel_font else INK_SHADOW) if shadow else palette[(red - 180) % 4]
        cell = 8 if pixel_font else 9
        return quad(green - LEFT + int(shadow), row_y + int(shadow), cell, cell, color)
    if red == 220 and blue < 8:
        return quad(0, 0, 0, 0, (255, 255, 255))
    if row >= rows:
        return None
    if red == 221 and blue == 0:
        return quad(0, 0, 0, 0, (255, 255, 255))
    if red == 221 and blue == 1:
        return quad(7, row_y - 3, 26, 1, GROUP_RULE_COLOR)
    if red == 224 and blue < 32 and (blue & 15) < 3:
        color = TEXT_COLORS[2] if (blue & 15) == 2 else (GUIDE_COLORS if blue & 16 else TEXT_COLORS)[0]
        return quad(6, row_y + 1, 6, 9, color) if (blue & 15) == 0 else quad(11, row_y + 2, 5, 7, color)
    fill, shift = blue % 32, blue // 32 * 2
    if red in (222, 223, 225) and fill <= BAR_WIDTH:
        bar_x = BAR_LEFT - LEFT + shift
        if red == 222:
            return quad(bar_x + fill, row_y + 6, BAR_WIDTH - fill, 1, TRACK_COLOR)
        return quad(bar_x, row_y + 6, fill, 1, TEXT_COLORS[0 if red == 223 else 2])
    return None


def location_placement(width, height, rows):
    right = width - LEFT
    left_limit = LEFT + WIDTH + HUD_GAP
    limit = height - (PROFILE_BOTTOM_BAND if max(left_limit, right - WIDTH) < width / 2 + PROFILE_HALF_WIDTH
                      else EDGE_MARGIN)
    window_height = LOCATION_ROW_HEIGHT * rows
    scale = max(0, min(1, (right - left_limit) / WIDTH, (limit - EDGE_MARGIN) / window_height))
    return right - WIDTH * scale, min(TOP, max(EDGE_MARGIN, limit - window_height * scale)), scale


def location_geometry(marker, width, height, pixel_font=False):
    red, green, blue = marker
    if not (0 <= red < LOCATION_BACKGROUND_MARKER + LOCATION_MAX_ROWS
            and 0 <= green < WIDTH and 0 <= blue < 256):
        return None
    row = blue & 31
    x = green
    y = row * LOCATION_ROW_HEIGHT
    if red >= LOCATION_BACKGROUND_MARKER:
        rows = red - LOCATION_BACKGROUND_MARKER + 1
        w, h = 1 << (blue >> 5), LOCATION_ROW_HEIGHT
        if pixel_font or x + w > WIDTH or row >= rows:
            return None
        tint = LOCATION_BACKGROUND_COLOR
    else:
        rows = (red // 8) * 2 + 1 + (blue >> 7)
        style = (red & 7) + (8 if blue & 64 else 0)
        shadow = bool(blue & 32)
        icon = style == 7
        if style >= len(LOCATION_TEXT_COLORS) or row >= rows or (icon and (pixel_font or shadow)):
            return None
        x += int(shadow)
        y += int(shadow) + int(icon or pixel_font)
        w, h = (10, 79) if icon else (8, 8) if pixel_font else (LOCATION_TEXT_WIDTH, LOCATION_TEXT_HEIGHT)
        color = LOCATION_PIXEL_GRAY_COLOR if pixel_font and style == 1 else LOCATION_TEXT_COLORS[style]
        if shadow:
            color = (0, 0, 0) if pixel_font else tuple(channel // 4 for channel in color)
        tint = (*color, 255)
    left, top, scale = location_placement(width, height, rows)
    return (left + x * scale, top + y * scale, w * scale, h * scale), tint


def verify_location_geometry():
    # Include both vanilla overlay positions and the taller buff glyph quad.
    for height in (180, 240, 540):
        for offset in (68, 72):
            y = height - offset + 7 + 4096
            assert height + 4000 < y and y + 79 < height + 4120
            y = height - offset + 7 + 3840
            assert height + 3744 < y and y + 9 < height + 3864
    for width, height in GUI_SIZES:
        for rows in range(1, LOCATION_MAX_ROWS + 1):
            left, top, scale = location_placement(width, height, rows)
            right = left + WIDTH * scale
            bottom = top + rows * LOCATION_ROW_HEIGHT * scale
            assert math.isclose(right, width - LEFT) and EDGE_MARGIN <= top <= TOP and 0 < scale <= 1
            for quest_rows in range(1, MAX_ROWS + 1):
                quest_left, _, quest_scale = panel_placement(width, height, quest_rows)
                assert quest_left + WIDTH * quest_scale + HUD_GAP <= left + 1e-8
            if left < width / 2 + PROFILE_HALF_WIDTH:
                assert bottom <= height - PROFILE_BOTTOM_BAND + 1e-8
            for row in range(rows):
                row_top = top + row * LOCATION_ROW_HEIGHT * scale
                row_bottom = row_top + LOCATION_ROW_HEIGHT * scale
                for style, color in enumerate(LOCATION_TEXT_COLORS):
                    red = ((rows - 1) // 2) * 8 + (style & 7)
                    blue = ((rows - 1) % 2) * 128 + row + (64 if style >= 8 else 0)
                    (x, y, w, h), tint = location_geometry((red, 10, blue), width, height)
                    assert math.isclose(x, left + 10 * scale) and tint == (*color, 255)
                    shadow = location_geometry((red, 10, blue + 32), width, height)
                    if style == 7:
                        assert shadow is None and math.isclose(y, row_top + scale)
                        assert math.isclose(w, 10 * scale) and math.isclose(h, 79 * scale)
                        assert y + 10 * scale <= row_bottom
                        assert location_geometry((red, 10, blue), width, height, pixel_font=True) is None
                    else:
                        assert math.isclose(y, row_top) and math.isclose(h, LOCATION_TEXT_HEIGHT * scale)
                        assert math.isclose(w, LOCATION_TEXT_WIDTH * scale)
                        (sx, sy, sw, sh), shade = shadow
                        assert math.isclose(sx, x + scale) and math.isclose(sy, y + scale)
                        assert (sw, sh) == (w, h) and math.isclose(sy + sh, row_bottom)
                        assert shade == (*(channel // 4 for channel in color), 255)
                        (px, py, pw, ph), pixel_tint = location_geometry(
                            (red, 10, blue), width, height, pixel_font=True)
                        (psx, psy, psw, psh), pixel_shadow = location_geometry(
                            (red, 10, blue + 32), width, height, pixel_font=True)
                        assert math.isclose(px, x) and math.isclose(py, row_top + scale)
                        pixel_color = LOCATION_PIXEL_GRAY_COLOR if style == 1 else color
                        assert pw == ph == 8 * scale and pixel_tint == (*pixel_color, 255)
                        assert math.isclose(psx, px + scale) and math.isclose(psy, py + scale)
                        assert psw == psh == ph and pixel_shadow == (0, 0, 0, 255)
                        assert math.isclose(psy + psh, row_bottom - 2 * scale)
                # A right-aligned row of mixed tile sizes has contiguous edges at every viewport scale.
                tile_widths = (128, 32, 8, 2, 1)
                start = WIDTH - sum(tile_widths)
                right_edge = left + start * scale
                for tile_width in tile_widths:
                    marker = (LOCATION_BACKGROUND_MARKER + rows - 1, start,
                              row + ((tile_width.bit_length() - 1) << 5))
                    (x, y, w, h), tint = location_geometry(marker, width, height)
                    assert math.isclose(x, right_edge) and math.isclose(y, row_top)
                    assert w == tile_width * scale and h == LOCATION_ROW_HEIGHT * scale
                    assert tint == LOCATION_BACKGROUND_COLOR
                    assert location_geometry(marker, width, height, pixel_font=True) is None
                    right_edge = x + w
                    start += tile_width
                assert math.isclose(right_edge, right)
    assert location_placement(640, 360, 9) == (460, 48, 1)
    for marker in ((0, 172, 0), (0, 10, 1), (0, 10, 33), (123, 10, 64), (120, 10, 256), (127, 10, 32),
                   (128, 15, 2), (128, 171, 32), (158, 0, 255), (160, 10, 15), (180, 10, 0)):
        assert location_geometry(marker, 640, 360) is None
    print('Location HUD marker bounds, legacy and pixel shadows, background tiles and HUD separation passed.')


def verify_geometry():
    # World text cannot meet the negative-ascent window, regardless of color.
    count = 0
    for width, height in GUI_SIZES:
        for actionbar_y in (height - 68, height - 72):
            assert actionbar_y + 7 + 4096 > height + 4000
            assert actionbar_y + 7 + 4096 + 9 < height + 4120
        for rows in range(1, MAX_ROWS + 1):
            height_px = PADDING * 2 + ROW_HEIGHT * rows
            left, top, scale = panel_placement(width, height, rows)
            right, bottom = left + WIDTH * scale, top + height_px * scale
            assert EDGE_MARGIN <= top <= TOP and 0 < scale <= 1 and right <= width and bottom <= height
            # Optional points use ascent 65 on the ActionBar at H-72 with a +7 glyph offset.
            if right > width * 0.5 - 154:
                assert bottom + 4 <= height - 72 + 7 - 65 + 1e-8
            for edge in range(8):
                (x, y, w, h), _ = marker_geometry((220, rows, edge), width, height)
                assert (x, y, w, h) == (left, top, 0, 0)
                count += 4
            for row in range(rows):
                for style in range(4):
                    for glyph_x in (LEFT, 27, LEFT + WIDTH - 1):
                        red = 180 + (rows - 1) * 4 + style
                        (x, y, w, _), tint = marker_geometry((red, glyph_x, row), width, height)
                        assert (x, y, w) == (left + (glyph_x - LEFT) * scale,
                                             top + (PADDING + row * ROW_HEIGHT + QUEST_OFFSET) * scale, 9 * scale)
                        assert y + 9 * scale <= bottom + 1e-8  # Actual text ink height, excluding transparent UVs.
                        assert tint == TEXT_COLORS[style]
                        count += 4
                for flags in (16, 32, 48):
                    (x, y, w, h), tint = marker_geometry((180 + (rows - 1) * 4, LEFT + 18, row | flags), width, height)
                    shift = int(bool(flags & 32))
                    assert math.isclose(x, left + (18 + shift) * scale)
                    assert math.isclose(y, top + (PADDING + row * ROW_HEIGHT + shift + (0 if flags & 16 else QUEST_OFFSET)) * scale)
                    assert tint == (INK_SHADOW if shift else GUIDE_COLORS[0])
                assert marker_geometry((221, rows * 16 + row, 0), width, height)[0][2:] == (0, 0)
                shape_row = rows * 16 + row
                for shift in (0, 3, 7):
                    for fill in range(1, BAR_WIDTH):
                        variant = shift * 32 + fill
                        (x, y, w, h), _ = marker_geometry((223, shape_row, variant), width, height)
                        (tx, ty, tw, th), _ = marker_geometry((222, shape_row, variant), width, height)
                        assert (x, y, w, h) == (left + (BAR_LEFT - LEFT + shift * 2) * scale,
                                                top + (PADDING + row * ROW_HEIGHT + 6 + QUEST_OFFSET) * scale,
                                                fill * scale, scale)
                        assert math.isclose(tx, x + w) and (ty, tw, th) == (y, (BAR_WIDTH - fill) * scale, h)
                        count += 8
    assert panel_placement(640, 360, 10) == (LEFT, TOP, 1)
    assert panel_placement(720, 240, 10) == (LEFT, TOP, 1)  # No horizontal overlap.
    assert panel_placement(320, 240, 10) == panel_placement(426, 240, 10) == (LEFT, 4, 0.75)
    assert marker_geometry((220, 11, 0), 640, 360) is None
    assert marker_geometry((219, 25, 160), 640, 360) is None
    assert marker_geometry((221, 16, 2), 640, 360) is None
    print(f'Quest glyph geometry: {count} vertex cases passed; non-marker vanilla source hashes preserved.')


def preview(path, packed=None, backdrop=None, row_file=None, client_jar=None):
    """Rasterize the viewport crop of the left HUD at GUI scale 4; backdrop is optional."""
    from PIL import Image, ImageChops, ImageOps
    from contextlib import nullcontext

    with zipfile.ZipFile(packed) if packed else nullcontext() as archive:
        def asset(name):
            if archive:
                return archive.read(name)
            for base in (PACK, PACK / 'overlays', PACK / 'versions'):
                candidate = base / name
                if candidate.exists():
                    return candidate.read_bytes()
            return (PACK / name).read_bytes()

        font = json.loads(asset('assets/astralrecord/font/quest_hud_pixel_text.json'))
        def texture(identifier):
            namespace, name = identifier.split(':')
            return Image.open(io.BytesIO(asset(f'assets/{namespace}/textures/{name}'))).convert('RGBA')
        glyphs = {}
        for provider in font['providers']:
            if provider['type'] != 'bitmap':
                continue
            if provider['file'] == minecraft_pixel_font.ASCII_FILE:
                rows, alpha = minecraft_pixel_font.ascii_source(client_jar)
                assert len(rows) == len(provider['chars'])
                atlas = Image.new('RGBA', alpha.size, 'white')
                atlas.putalpha(alpha)
            else:
                atlas = texture(provider['file'])
            rows = provider['chars']
            cw, ch = atlas.width // len(rows[0]), atlas.height // len(rows)
            assert cw <= 256 and ch <= 256 and provider['height'] == 8
            for ry, line in enumerate(rows):
                for cx, c in enumerate(line):
                    if c != '\0':
                        glyphs[c] = atlas.crop((cx * cw, ry * ch, (cx + 1) * cw, (ry + 1) * ch))
        icons = texture('astralrecord:font/quest_hud_pixel.png')
        for version, _, _, directory, stem in VARIANTS:
            assert injection(version) in asset(directory + f'assets/minecraft/shaders/core/{stem}.vsh').decode()
        assert asset('quest-tracking-hud-version.txt') == b'4'

    metrics = PACK / 'hud-metadata/quest-hud-pixel-advances.txt'
    recorded = {int(key, 16): int(value) for key, value in map(str.split, metrics.read_text().splitlines())}
    def advance(c):
        return recorded.get(ord(c), recorded[ord('?')])
    def width(text):
        return sum(map(advance, text))
    def fit(text, maximum):
        if width(text) <= maximum:
            return text
        while text and width(text + '…') > maximum:
            text = text[:-1]
        return text + '…'

    # (guide, palette, label, value, percentage); negative percentage means no progress rule.
    sample = json.loads(row_file.read_text(encoding='utf-8-sig')) if row_file else [
        [True, 0, '第1章 グラスボアを1体倒そう', '2/6', -1],
        [True, 1, '次のステップ 3', '', -1],
        [True, 'continuation', 'バンドルをホットバーへ', '', -1],
        [False, 0, 'グラスボア討伐依頼', '', -1],
        [False, 1, 'ミズガルズ・グラスボア', '0/10', 0],
    ]
    assert 0 < len(sample) <= MAX_ROWS
    scale, viewport = 4, (640, 360)
    layer = Image.new('RGBA', (viewport[0] * scale, viewport[1] * scale))
    solid = icons.crop((0, 0, 12, 18))
    def paint(marker, tile):
        (x, y, w, h), tint = marker_geometry(marker, *viewport, pixel_font=180 <= marker[0] < 220)
        if w == 0 or h == 0:
            return
        ink = ImageChops.multiply(tile.convert('RGB'), Image.new('RGB', tile.size, tint))
        ink.putalpha(tile.getchannel('A').point(lambda a: a if a >= 26 else 0))
        layer.alpha_composite(ink.resize((round(w * scale), round(h * scale)), Image.Resampling.NEAREST),
                              (round(x * scale), round(y * scale)))
    def text(string, x, marker, row):
        for c in string:
            if c not in (' ', '\u3000'):
                tile = glyphs.get(c, glyphs['?'])
                paint((marker, x, row | 32), tile)
                paint((marker, x, row), tile)
            x += advance(c)

    count = len(sample)
    for row, (guide, kind, label, value, progress) in enumerate(sample):
        continuation = guide and kind == 'continuation'
        if continuation:
            kind = 1
        assert kind in range(4)
        marker, shape_row, group = 180 + (count - 1) * 4 + kind, count * 16 + row, 16 if guide else 0
        if not guide and kind == 0 and row and sample[row-1][0]:
            paint((221, shape_row, 1), solid)
        if kind < 3 and not continuation:
            icon = 4 if guide and kind == 1 else kind + 1
            start = icon * 12
            paint((224, shape_row, kind | group), icons.crop((start, 0, start + 12, 18)))
        elif kind == 3:
            text('…', LEFT + 5, marker, row | group)
        right = LEFT + WIDTH - 5
        label_x = LEFT + 18 + (8 if continuation else 5 if kind in (1, 2) else 0)
        value = fit(value, right - label_x - 22)
        value_x = right - width(value)
        gap = 3 if guide else 5
        label = fit(label, (value_x - gap if value else right) - label_x)
        space = value_x - 3 - BAR_WIDTH - BAR_LEFT
        shift = max(0, min(space // 2, 7))
        if progress >= 0 and value and space >= 0 and width(label) <= BAR_LEFT + shift * 2 - 3 - label_x:
            filled = max(0, min(BAR_WIDTH, (progress * BAR_WIDTH + 50) // 100))
            variant = shift * 32 + filled
            if filled < BAR_WIDTH:
                paint((222, shape_row, variant), solid)
            if filled:
                paint((225 if kind == 2 else 223, shape_row, variant), solid)
        text(label, label_x, marker, row | group)
        text(value, value_x, marker, row | group)

    x, y, _ = panel_placement(*viewport, count)
    bounds = (round((x - 4) * scale), round((y - 4) * scale),
              round((x + WIDTH + 4) * scale), round((y + count * ROW_HEIGHT + PADDING * 2 + 4) * scale))
    layer = layer.crop(bounds)
    alpha = layer.getchannel('A')
    assert not alpha.crop((0, 0, 4 * scale, layer.height)).getbbox()
    assert not alpha.crop((0, 0, layer.width, 4 * scale)).getbbox()
    if backdrop:
        with Image.open(backdrop) as source:
            ground = ImageOps.fit(source.convert('RGBA'), layer.size, method=Image.Resampling.LANCZOS)
        layer = Image.alpha_composite(ground, layer)
    path.parent.mkdir(parents=True, exist_ok=True)
    layer.save(path)
    print(f'Java pack HUD crop: {path} ({layer.width}x{layer.height}, GUI 4)')


def expanded_shader(version, directory, stem, clients):
    jar = clients / (version + '.jar')
    with zipfile.ZipFile(jar) as archive:
        def expand(source):
            def include(match):
                namespace, name = match.group(1).split(':')
                text = archive.read(f'assets/{namespace}/shaders/include/{name}').decode()
                return expand(re.sub(r'^#version.*$', '', text, flags=re.M))
            return re.sub(r'#(?:moj_import|include) <([^>]+)>', include, source)
        return expand((PACK / directory / f'assets/minecraft/shaders/core/{stem}.vsh').read_text())


def compile_shaders(clients, compiler):
    import subprocess
    import tempfile
    assert clients, '--compile-with requires --clients-dir'
    with tempfile.TemporaryDirectory(prefix='astral-quest-glsl-') as work:
        work = Path(work)
        for version, _, _, directory, stem in VARIANTS:
            source = expanded_shader(version, directory, stem, clients)
            modes = ('GUI', 'WORLD', 'SEE_THROUGH') if version in ('26.2', '26.3') else ('WORLD',)
            for mode in modes:
                define = '' if mode == 'WORLD' else f'\n#define IS_{mode}\n'
                path = work / f'{version}-{mode}.vert'
                path.write_text(source.replace('#version 330', '#version 330' + define))
                command = [str(compiler), '-S', 'vert']
                if version == '26.3':
                    command += ['-V', '--auto-map-bindings', '-o', str(work / 'verify.spv')]
                result = subprocess.run(command + [str(path)], capture_output=True, text=True)
                print(f'{version} {mode}: {result.stdout.strip()} {result.stderr.strip()}')
                assert result.returncode == 0 and 'WARNING' not in result.stdout + result.stderr, command
    print('All 8 vanilla/HUD vertex shader variants compiled without warnings.')


def gpu_check(clients):
    # Optional independent off-screen OpenGL check. 26.3's ShaderC/Vulkan spelling is
    # aliased only in this OpenGL harness; --compile-with compiles its untouched source.
    import moderngl
    assert clients, '--gpu-check requires --clients-dir'
    context = (moderngl.create_standalone_context() if sys.platform == 'win32'
               else moderngl.create_standalone_context(backend='egl'))
    context.simple_framebuffer((1, 1)).use()
    identity = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]
    checked = 0
    for version, _, _, directory, stem in VARIANTS:
        source = expanded_shader(version, directory, stem, clients)
        defines = '\n#define IS_GUI\n' if version in ('26.2', '26.3') else ''
        if version == '26.3':
            defines += '#define gl_VertexIndex gl_VertexID\n'
        source = source.replace('#version 330', '#version 330' + defines)
        source = source.replace('void main() {', 'out vec4 questTestPosition;\nvoid main() {')
        index = source.rfind('}')
        source = source[:index] + '    questTestPosition = gl_Position;\n' + source[index:]
        program = context.program(vertex_shader=source, varyings=['questTestPosition', 'vertexColor'])
        data = identity + identity + [1, 1, 1, 1] + [0, 0, 0, 0] if version == '26.3' else identity + [1, 1, 1, 1] + [0, 0, 0, 0] + identity
        transforms = context.buffer(struct.pack('40f', *data))
        transforms.bind_to_uniform_block(0)
        program['DynamicTransforms'].binding = 0
        lightmap = context.texture((16, 16), 4, bytes([255] * (16 * 16 * 4)))
        lightmap.use(0)
        if 'Sampler2' in program:
            program['Sampler2'].value = 0
        for width, height in GUI_SIZES + ((271, 54), (271, 55), (271, 180), (404, 180), (444, 250)):
            projection_data = [2 / width, 0, 0, 0, 0, -2 / height, 0, 0, 0, 0, -.001, 0, -1, 1, 0, 1]
            projection = context.buffer(struct.pack('16f', *projection_data))
            projection.bind_to_uniform_block(1)
            program['Projection'].binding = 1
            for old_x in (-400, 0, 900):
                markers = [(180, 25, 0), (180, 25, 16), (180, 25, 32), (180, 25, 48), (224, 16, 16), (224, 16, 17), (218, 168, 9), (220, 10, 0), (220, 10, 1),
                           (220, 10, 3), (220, 10, 7), (221, 165, 0), (221, 165, 1), (222, 168, 11),
                           (223, 168, 107), (224, 168, 2), (225, 169, 242),
                           (255, 255, 255), (220, 11, 0), (219, 25, 10),
                           (0, 10, 0), (0, 10, 16), (0, 10, 17), (0, 172, 0),
                           (65, 84, 24), (66, 10, 24), (67, 150, 24), (68, 84, 24), (69, 25, 24),
                           (126, 156, 159), (126, 156, 191), (120, 156, 223), (120, 156, 255), (127, 10, 159), (127, 10, 191),
                           (RING_MARKER, 0, 0), (RING_MARKER, 1, 1), (RING_MARKER, 2, 2),
                           (RING_MARKER, 3, 3), (RING_MARKER, 4, 4), (RING_MARKER, 5, 5),
                           (RING_MARKER, 8, 0), (RING_MARKER, 8, 1), (RING_MARKER, 9, 0),
                           (RING_MARKER, 97, 2), (RING_MARKER, 81, 0), (RING_MARKER, 82, 5),
                           (RING_MARKER, 8, 16), (RING_MARKER, 8, 32), (RING_MARKER, 1, 36),
                           (RING_MARKER, 8, 72), (RING_MARKER, 8, 88), (RING_MARKER, 8, 136),
                           (RING_MARKER, 8, 240), (RING_MARKER, 1, 244),
                           (227, 0, 9), (227, 0, 17), (227, 0, 25), (227, 5, 30),
                           (227, 1, 9), (227, 0, 1), (227, 6, 30),
                           (64, 150, 32), (65, 150, 40), (66, 150, 56), (122, 156, 63),
                           (123, 10, 32), (120, 10, 64),
                           (128, 3, 9), (143, 3, 9), (145, 30, 9), (146, 10, 0), (161, 156, 15),
                           (159, 44, 255), (159, 45, 255), (159, 171, 31), (159, 171, 63), (159, 0, 223)]
                alpha = 204 / 255
                for marker in markers:
                    for mode in ('quest', 'pixel', 'normal_y', 'wrong_ascent'):
                        geometry = None
                        if mode == 'quest':
                            quest = marker_geometry(marker, width, height)
                            geometry = ((quest[0], (*quest[1], 255)) if quest
                                else location_geometry(marker, width, height) or ring_geometry(marker, width, height)
                                or dodge_charges_hud.geometry(marker, width, height))
                        elif mode == 'pixel':
                            pixel = marker_geometry(marker, width, height, pixel_font=True)
                            geometry = ((pixel[0], (*pixel[1], 255)) if pixel
                                else location_geometry(marker, width, height, pixel_font=True))
                        if marker[0] < 128 and marker[0] % 8 == 7:
                            quad_width, quad_height = 10, 79
                        elif marker[0] < 128:
                            quad_width, quad_height = LOCATION_TEXT_WIDTH, LOCATION_TEXT_HEIGHT
                        elif 180 <= marker[0] < 220:
                            quad_width, quad_height = 9, 9
                        elif marker[0] == RING_MARKER:
                            quad_width = quad_height = RING_SLOT
                        else:
                            quad_width, quad_height = 6, 9
                        y = 40 if mode == 'normal_y' else height + {'quest': 4031, 'wrong_ascent': 5000, 'pixel': 3775}[mode]
                        positions, colors = [], []
                        for corner in range(4):
                            positions += [old_x + (quad_width if corner >= 2 else 0),
                                          y + (quad_height if corner in (1, 2) else 0), 0]
                            colors += [c / 255 for c in marker] + [alpha]
                        buffers = [context.buffer(struct.pack('12f', *positions)), context.buffer(struct.pack('16f', *colors))]
                        content = [(buffers[0], '3f', 'Position'), (buffers[1], '4f', 'Color')]
                        if 'UV2' in program:
                            uv = context.buffer(struct.pack('8i', *([240, 240] * 4)))
                            buffers.append(uv)
                            content.append((uv, '2i', 'UV2'))
                        vao = context.vertex_array(program, content)
                        output = context.buffer(reserve=128)
                        vao.transform(output, vertices=4)
                        values = struct.unpack('32f', output.read())
                        for corner in range(4):
                            actual = values[corner * 8:corner * 8 + 4]
                            if geometry:
                                (x, y, w, h), tint = geometry
                                xx = x + (w if corner >= 2 else 0)
                                yy = y + (h if corner in (1, 2) else 0)
                                actual_tint = values[corner * 8 + 4:corner * 8 + 8]
                                assert all(abs(a - b / 255) < 1e-5 for a, b in zip(actual_tint[:3], tint[:3]))
                                assert abs(actual_tint[3] - alpha * tint[3] / 255) < 1e-5
                            else:
                                xx, yy = positions[corner * 3:corner * 3 + 2]
                            expected = [-1 + 2 * xx / width, 1 - 2 * yy / height, 0, 1]
                            assert all(abs(a - b) < 1e-5 for a, b in zip(actual, expected)), (version, mode, actual, expected)
                            checked += 1
                        vao.release()
                        output.release()
                        for buffer in buffers:
                            buffer.release()
            projection.release()
        program.release()
        transforms.release()
        lightmap.release()
    print(f'OpenGL transform feedback: {checked} vertices passed on {context.info["GL_RENDERER"]}; not a client capture.')
    context.release()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--clients-dir', type=Path)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', type=Path)
    parser.add_argument('--preview-pack', type=Path, help='Render the published ZIP assets instead of the source pack')
    parser.add_argument('--preview-background', type=Path, help='Optional scene for the preview only')
    parser.add_argument('--preview-rows', type=Path, help='JSON rows [guide, palette, label, value, percentage]')
    parser.add_argument('--compile-with', type=Path, help='Optional glslangValidator executable')
    parser.add_argument('--vanilla-assets', type=Path, help='Java 1.21.11 asset directory with the official Unifont objects')
    parser.add_argument('--raster-font', type=Path, help='Rerasterize the quest-only atlas from the pinned Noto Sans CJK JP Bold font')
    parser.add_argument('--gpu-check', action='store_true', help='Optional moderngl OpenGL transform feedback')
    args = parser.parse_args()
    if args.raster_font:
        if args.check:
            parser.error('--raster-font cannot be used with --check')
        rasterize_hd(args.raster_font)
    assets(args.clients_dir, args.check)
    if args.vanilla_assets:
        if not args.clients_dir:
            parser.error('--vanilla-assets requires --clients-dir')
        minecraft_pixel_font.generate(PACK, args.clients_dir / '1.21.11.jar', args.vanilla_assets, verify=args.check)
    minecraft_pixel_font.check_assets(PACK, args.clients_dir / '1.21.11.jar' if args.clients_dir else None)
    verify_font_geometry()
    verify_geometry()
    verify_location_geometry()
    verify_ring_geometry()
    verify_dodge_geometry()
    if args.compile_with:
        compile_shaders(args.clients_dir, args.compile_with)
    if args.gpu_check:
        gpu_check(args.clients_dir)
    if args.preview:
        if args.clients_dir:
            client = args.clients_dir / '1.21.11.jar'
        else:
            # The Latin atlas is supplied by the game, and is intentionally absent from our ZIP.
            game_dirs = [Path.home() / '.minecraft', Path(os.environ.get('APPDATA', Path.home())) / '.minecraft']
            candidates = [d / 'versions/1.21.11/1.21.11.jar' for d in game_dirs]
            candidates.append(Path(os.environ.get('APPDATA', Path.home())) /
                              'gdlauncher_carbon/data/libraries/net/minecraft/client/1.21.11/1.21.11.jar')
            client = next((jar for jar in candidates if jar.is_file()), None)
            if not client:
                parser.error('公式ASCII字形の確認に1.21.11.jarが必要です。--clients-dir を指定してください。')
        preview(args.preview, args.preview_pack, args.preview_background, args.preview_rows, client)


if __name__ == '__main__':
    main()
