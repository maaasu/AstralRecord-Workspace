#version 330
#extension GL_ARB_separate_shader_objects : require

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#include <minecraft:fog.glsl>
#include <minecraft:sample_lightmap.glsl>
#endif

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
layout(location = 3) in ivec2 UV2;
#endif

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
uniform sampler2D Sampler2;
layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
#endif

layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    vertexColor = Color * sample_lightmap(Sampler2, UV2);
#else
    vertexColor = Color;
#endif
    texCoord0 = UV0;
    // BEGIN ASTRALRECORD QUEST HUD
#if defined(IS_GUI)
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
        && questCode.g >= 8 && questCode.g < 180;
    bool questShapeMarker = questFrame ? questCode.b < 8 : questRow < questRows
        && ((questType == 221 && questCode.b <= 1)
            || (questType >= 222 && questType <= 223 && (questCode.b & 31) <= 18)
            || (questType == 224 && questCode.b < 32 && (questCode.b & 15) < 3)
            || (questType == 225 && (questCode.b & 31) <= 18));
    bool questProjection = abs(ProjMat[3][3] - 1.0) < 0.001 && abs(ProjMat[2][3]) < 0.001;
    // Pixel text uses its own negative ascent; legacy type and every other HUD keep their geometry.
    bool questPixelFont = questTextMarker && questScreen.y > questHeight + 3744.0
        && questScreen.y < questHeight + 3864.0;
    if (questProjection && questRows >= 1 && questRows <= 10 && (questTextMarker || questShapeMarker)
            && (questPixelFont || (questScreen.y > questHeight + 4000.0
                && questScreen.y < questHeight + 4120.0))) {
        int questCorner = gl_VertexIndex & 3; // TL, BL, BR, TR in the vanilla glyph quad.
        vec2 questSize = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float panelHeight = float(6 + 13 * questRows);
        float left = clamp(questSize.x - 172.0, 0.0, 8.0);
        // The profile is centered on the combat ActionBar and may extend to center - 154.
        // Include its highest optional class-points row and a four-pixel gap.
        float profileLeft = questSize.x * 0.5 - 154.0;
        float limit = questHeight - 4.0;
        if (profileLeft < left + 172.0) {
            limit = questHeight - 134.0;
        }
        float scale = clamp(min((questSize.x - left) / 172.0,
            (limit - 4.0) / panelHeight), 0.0, 1.0);
        float top = clamp(limit - panelHeight * scale, 4.0, 48.0);
        float rowY = top + float(3 + questRow * 13);
        bool guideRow = (questText || questType == 224) && guideText;
        if (!guideRow) rowY += 3.0;
        vec2 origin;
        vec2 size;
        vec3 tint;
        if (questText) {
            int palette = (questType - 180) & 3;
            origin = vec2(left + float(questCode.g - 8), rowY);
            // The dedicated 36x36 atlas retains the original 9x9 logical ink cell.
            size = vec2(questPixelFont ? 8.0 : 9.0);
            if (textShadow) {
                origin += vec2(1.0);
                tint = questPixelFont ? vec3(0.0) : vec3(0.10980392, 0.12549020, 0.12941176);
            } else if (guideText) {
                tint = palette == 0 ? vec3(0.54509804, 0.89019608, 0.81568627) : palette == 1 ? vec3(0.93725490, 0.99607843, 0.97254902)
                    : palette == 2 ? vec3(0.69411765, 0.92156863, 0.76470588) : vec3(0.72941176, 0.84705882, 0.81568627);
            } else {
                tint = palette == 0 ? vec3(1.00000000, 0.85490196, 0.56862745) : palette == 1 ? vec3(0.97647059, 0.96862745, 0.93725490)
                    : palette == 2 ? vec3(0.69411765, 0.92156863, 0.76470588) : vec3(0.79607843, 0.79215686, 0.76470588);
            }
        } else if (questFrame || (questType == 221 && questCode.b == 0)) {
            // Older servers still send the former panel and heading quads. Emit no surface.
            origin = vec2(left, top);
            size = vec2(0.0);
            tint = vec3(1.0);
        } else if (questType == 221) {
            origin = vec2(left + 7.0, rowY - 3.0);
            size = vec2(26.0, 1.0);
            tint = vec3(0.66274510, 0.58039216, 0.41176471);
        } else if (questType == 224) {
            bool heading = (questCode.b & 15) == 0;
            origin = vec2(left + (heading ? 6.0 : 11.0), rowY + (heading ? 1.0 : 2.0));
            size = heading ? vec2(6.0, 9.0) : vec2(5.0, 7.0);
            tint = (questCode.b & 15) == 2 ? vec3(0.69411765, 0.92156863, 0.76470588) : guideText ? vec3(0.54509804, 0.89019608, 0.81568627) : vec3(1.00000000, 0.85490196, 0.56862745);
        } else {
            float filled = float(questCode.b & 31);
            float shift = float(questCode.b >> 5) * 2.0;
            bool remaining = questType == 222;
            origin = vec2(left + 122.0 + shift + (remaining ? filled : 0.0), rowY + 6.0);
            size = vec2(remaining ? 18.0 - filled : filled, 1.0);
            tint = remaining ? vec3(0.43529412, 0.40784314, 0.35686275) : questType == 225 ? vec3(0.69411765, 0.92156863, 0.76470588) : vec3(1.00000000, 0.85490196, 0.56862745);
        }
        vec2 questPixel = origin + size * vec2(questCorner >= 2 ? 1.0 : 0.0,
            questCorner == 1 || questCorner == 2 ? 1.0 : 0.0);
        vec2 panelOrigin = vec2(left, top);
        if (!questFrame) {
            questPixel = panelOrigin + (questPixel - panelOrigin) * scale;
        }
        gl_Position.xy = (vec2(-1.0, 1.0) + questPixel / questSize * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(tint, Color.a);
    }
#endif
    // END ASTRALRECORD QUEST HUD
    // BEGIN ASTRALRECORD LOCATION HUD V7
#if defined(IS_GUI)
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
    bool locationBackground = questType >= 128
        && questType < 160;
    int locationRows = locationBackground ? questType - 128 + 1
        : (questType / 8) * 2 + 1 + (questCode.b >> 7);
    int locationTileWidth = 1 << (questCode.b >> 5);
    bool locationTextMarker = questType < 128 && locationStyle < 11
        && !(locationShadow && locationIcon) && (locationLegacyAscent || (locationPixelAscent && !locationIcon));
    bool locationBackgroundMarker = locationBackground && locationLegacyAscent
        && questCode.g + locationTileWidth <= 172;
    if (questProjection && questCode.g < 172 && locationRow < locationRows
            && (locationTextMarker || locationBackgroundMarker)) {
        const ivec3 palette[11] = ivec3[11](
            ivec3(242, 244, 246),
            ivec3(178, 183, 181),
            ivec3(246, 216, 160),
            ivec3(216, 219, 217),
            ivec3(251, 174, 179),
            ivec3(215, 198, 248),
            ivec3(249, 230, 149),
            ivec3(255, 255, 255),
            ivec3(120, 237, 172),
            ivec3(255, 117, 125),
            ivec3(255, 224, 107));
        vec2 screen = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float right = screen.x - 8.0;
        float height = float(12 * locationRows);
        float limit = questHeight - 4.0;
        // Keep the unchanged Quest geometry and its gap available on narrower screens.
        float leftLimit = 188.0;
        if (max(leftLimit, right - 172.0) < screen.x * 0.5 + 154.0) {
            limit = questHeight - 134.0;
        }
        float scale = clamp(min((right - leftLimit) / 172.0,
            (limit - 4.0) / height), 0.0, 1.0);
        vec2 windowOrigin = vec2(right - 172.0 * scale,
            clamp(limit - height * scale, 4.0, 48.0));
        vec2 origin = vec2(float(questCode.g), float(12 * locationRow));
        vec2 size;
        vec4 tint;
        if (locationBackground) {
            size = vec2(float(locationTileWidth), 12.0);
            tint = vec4(vec3(0.03921569, 0.05098039, 0.06274510), 0.34901961);
        } else {
            origin += locationShadow ? vec2(1.0) : vec2(0.0);
            origin.y += locationIcon || locationPixelAscent ? 1.0 : 0.0;
            // The buff bitmap has 10 ink pixels at the top of a 79-pixel cell.
            size = locationIcon ? vec2(10.0, 79.0)
                : locationPixelAscent ? vec2(8.0) : vec2(9.0, 11.0);
            ivec3 ink = locationPixelAscent && locationStyle == 1
                ? ivec3(213, 218, 216) : palette[locationStyle];
            if (locationShadow) {
                ink = locationPixelAscent ? ivec3(0) : ink / 4;
            }
            tint = vec4(vec3(ink) / 255.0, 1.0);
        }
        int corner = gl_VertexIndex & 3;
        vec2 pixel = windowOrigin + (origin + size * vec2(corner >= 2 ? 1.0 : 0.0,
            corner == 1 || corner == 2 ? 1.0 : 0.0)) * scale;
        gl_Position.xy = (vec2(-1.0, 1.0) + pixel / screen * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(tint.rgb, tint.a * Color.a);
    }
#endif
    // END ASTRALRECORD LOCATION HUD V7
    // BEGIN ASTRALRECORD DODGE CHARGES HUD V2
#if defined(IS_GUI)
    // R=227: green is the charge slot. R=226: blue's low 3 bits are the ring layer.
    // Layout: three bits for maximum charges, then the right-side vanilla HUD mode.
    int dodgeLayout = questType == 226 ? questCode.b >> 3 : questCode.b;
    int dodgeMaximum = dodgeLayout & 7;
    int dodgeHotbarMode = dodgeLayout >> 3;
    bool dodgeLayoutValid = dodgeMaximum >= 1 && dodgeMaximum <= 6
        && dodgeHotbarMode >= 1 && dodgeHotbarMode <= 3;
    bool dodgeGlyph = questType == 227 && dodgeLayoutValid && questCode.g < dodgeMaximum;
    bool dodgeRing = questType == 226 && dodgeLayoutValid;
    vec4 dodgeBounds = vec4(0.0);
    if (questProjection && (dodgeGlyph || dodgeRing)
            && questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0) {
        vec2 viewport = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float screenWidth = floor(viewport.x + 0.5);
        float screenHeight = floor(questHeight + 0.5);
        float hotbarCenter = floor(screenWidth * 0.5);
        // Vanilla places a hotbar attack indicator opposite the main hand, even with an empty offhand.
        float left = hotbarCenter + (dodgeHotbarMode == 3 ? 124.0
            : dodgeHotbarMode == 1 ? 118.0 : 94.0);
        float locationLeft = max(188.0, screenWidth - 180.0);
        float locationBottom = min(432.0,
            screenHeight - (locationLeft < screenWidth * 0.5 + 154.0 ? 134.0 : 4.0));
        float limit = screenWidth - 4.0;
        float top = screenHeight - 16.0;
        float rowRight = left + float(14 * dodgeMaximum - 2);
        bool row = top >= 4.0 && rowRight <= limit && (rowRight <= locationLeft || top >= locationBottom + 4.0);
        int columns = dodgeMaximum;
        float stride = 14.0;
        float size = 12.0;
        float gridWidth = rowRight - left;
        float gridHeight = size;
        if (!row) {
            columns = min(min(3, dodgeMaximum), int(floor((limit - left + 1.0) / 8.0)));
            if (columns > 0) {
                int rows = (dodgeMaximum + columns - 1) / columns;
                if (left + float(8 * columns - 1) > locationLeft
                        && screenHeight - 4.0 - float(8 * rows - 1) < locationBottom + 4.0) {
                    columns = min(columns, int(floor((locationLeft - left + 1.0) / 8.0)));
                }
            }
            columns = max(0, columns);
            int rows = (dodgeMaximum + columns - 1) / max(1, columns);
            gridWidth = float(8 * columns - 1);
            gridHeight = float(8 * rows - 1);
            top = screenHeight - 4.0 - gridHeight;
            stride = 8.0;
            size = columns > 0 && top >= 4.0 ? 7.0 : 0.0;
        }
        if (size > 0.0) {
            dodgeBounds = vec4(left, top, left + gridWidth, top + gridHeight);
        } else {
            columns = 1;
            stride = 0.0;
            top = screenHeight - 4.0;
        }
        if (dodgeGlyph) {
            vec2 origin = vec2(left, top);
            origin += stride * vec2(questCode.g % columns, questCode.g / columns);
            int corner = gl_VertexIndex & 3;
            vec2 pixel = origin + size * vec2(corner >= 2 ? 1.0 : 0.0,
                corner == 1 || corner == 2 ? 1.0 : 0.0);
            gl_Position.xy = (vec2(-1.0, 1.0) + pixel / viewport * vec2(2.0, -2.0)) * gl_Position.w;
            vertexColor = vec4(1.0, 1.0, 1.0, Color.a);
        }
    }
#endif
    // END ASTRALRECORD DODGE CHARGES HUD V2
    // BEGIN ASTRALRECORD ACTION RING COOLDOWN HUD
#if defined(IS_GUI)
    // Green packs the empty-slot count and the compacted ordinal. 8 is the hub.
    int ringCount = 8 - (questCode.g >> 4);
    int ringSlot = questCode.g & 15;
    int ringLayer = questCode.b & 7;
    int ringFlags = questCode.b >> 3;
    bool ringHub = questCode.g == 8;
    // Keep the marker separate from Quest, Location and ordinary text.
    if (questProjection && questType == 226
            && (ringFlags == 0 || dodgeLayoutValid)
            && (ringHub ? ringLayer == 0 : ringSlot < ringCount && ringLayer <= 5)
            && questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0) {
        vec2 viewportSize = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        float hotbarRight = viewportSize.x * 0.5 + 91.0;
        float profileRight = viewportSize.x * 0.5 + 154.0;
        float combatRight = profileRight + 8.0;
        float screenRight = viewportSize.x - 4.0;
        // Bound the right-side Location HUD for any row count.
        float locationLeft = max(188.0, viewportSize.x - 180.0);
        float locationBottom = min(432.0,
            questHeight - (locationLeft < profileRight ? 134.0 : 4.0));
        bool wide = combatRight + 56.0 <= screenRight
            && (combatRight + 56.0 <= locationLeft
                || questHeight - 76.0 >= locationBottom + 4.0);
        // The compact ring sits below the combat row and clears either main-hand setting.
        float left = wide ? combatRight : hotbarRight + 33.0;
        float compactRightLimit = questHeight - 36.0 < locationBottom + 4.0
            ? min(screenRight, locationLeft) : screenRight;
        float width = wide ? 56.0 : clamp(compactRightLimit - left, 0.0, 32.0);
        float centerFromBottom = wide ? 48.0 : width * 0.5 + 4.0;
        vec2 center = vec2(left + width * 0.5, questHeight - centerFromBottom);
        float top = center.y - width * 0.5;
        // Keep the original ring unless its rectangle intersects the actual charge grid.
        if (width >= 28.0 && top >= 4.0 && dodgeBounds.z > dodgeBounds.x
                && left < dodgeBounds.z && left + width > dodgeBounds.x
                && top < dodgeBounds.w && top + width > dodgeBounds.y) {
            float rightLeft = dodgeBounds.z + 3.0;
            float right = rightLeft + width;
            if (right <= screenRight && (right <= locationLeft || top >= locationBottom + 4.0)) {
                left = rightLeft;
            } else {
                float rightWidth = clamp(compactRightLimit - rightLeft, 0.0, 32.0);
                if (rightWidth >= 28.0 && questHeight - rightWidth >= 8.0) {
                    left = rightLeft;
                    width = rightWidth;
                    top = questHeight - width - 4.0;
                } else {
                    float bottom = dodgeBounds.y - 4.0;
                    width = min(width, bottom - 4.0);
                    if (left + width > locationLeft && bottom - width < locationBottom + 4.0) {
                        width = max(locationLeft - left, bottom - locationBottom - 4.0);
                    }
                    width = max(0.0, width);
                    top = bottom - width;
                }
            }
            center = vec2(left, top) + width * 0.5;
        }
        float scale = width / 56.0;
        bool fits = width >= 28.0 && top >= 4.0;
        float size = (ringHub ? 56.0 : 14.0) * scale;
        if (!ringHub) {
            float angle = 6.28318530718 * float(ringSlot) / float(ringCount);
            center += vec2(sin(angle), -cos(angle)) * 21.0 * scale;
            float column = ringLayer == 2 ? -2.5 : ringLayer == 3 ? 2.5
                : ringLayer == 4 ? -4.0 : ringLayer == 5 ? 4.0 : 0.0;
            center.x += column * scale;
        }
        if (!fits) {
            size = 0.0; // Preserve the zero-advance protocol but never obscure existing HUDs.
        }
        int corner = gl_VertexIndex & 3;
        vec2 position = center + size * vec2(corner >= 2 ? 0.5 : -0.5,
            corner == 1 || corner == 2 ? 0.5 : -0.5);
        gl_Position.xy = (vec2(-1.0, 1.0) + position / viewportSize * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(1.0, 1.0, 1.0, Color.a);
    }
#endif
    // END ASTRALRECORD ACTION RING COOLDOWN HUD
}
