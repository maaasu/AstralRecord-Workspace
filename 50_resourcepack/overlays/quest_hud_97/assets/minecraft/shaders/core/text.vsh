#version 330
#extension GL_ARB_separate_shader_objects : require

#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#include <minecraft:fog.glsl>
#include <minecraft:sample_lightmap.glsl>
#endif

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#if defined(IS_GUI)
#include <minecraft:globals.glsl>
#endif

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
        float questMidY = (questPixelFont ? 3779.0 : 4035.5) + (textShadow ? 1.0 : 0.0);
        if ((questScreen.y - questHeight > questMidY) != (questCorner == 1 || questCorner == 2)) {
            questCorner ^= 2;
        }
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
        float locationMidY = locationBackground ? 4035.5
            : locationIcon ? 4070.5
            : (locationPixelAscent ? 3779.0 : 4036.5) + (locationShadow ? 1.0 : 0.0);
        if ((questScreen.y - questHeight > locationMidY) != (corner == 1 || corner == 2)) {
            corner ^= 2;
        }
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
        } else {
            columns = 1;
            stride = 0.0;
            top = screenHeight - 4.0;
        }
        if (dodgeGlyph) {
            vec2 origin = vec2(left, top);
            origin += stride * vec2(questCode.g % columns, questCode.g / columns);
            int corner = gl_VertexIndex & 3;
            if ((questScreen.y - questHeight > 4037.0) != (corner == 1 || corner == 2)) {
                corner ^= 2;
            }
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
        // Keep the ring left of the vanilla offhand and attack indicator in either hand mode.
        float hotbarCenter = floor(viewportSize.x * 0.5);
        float right = hotbarCenter - 124.0;
        // Quest HUD already stays above the bottom zone where it would overlap the profile.
        // Otherwise keep this ring to the right of the quest panel's widest possible edge.
        float questRight = clamp(viewportSize.x - 172.0, 0.0, 8.0) + 172.0;
        float leftLimit = viewportSize.x * 0.5 - 154.0 < questRight ? 4.0 : questRight + 2.0;
        float width = clamp(min(right - leftLimit, questHeight - 8.0), 0.0, 56.0);
        float top = questHeight - width - 4.0;
        vec2 center = vec2(right - width * 0.5, top + width * 0.5);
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
        if ((questScreen.y - questHeight > 4038.0) != (corner == 1 || corner == 2)) {
            corner ^= 2;
        }
        vec2 position = center + size * vec2(corner >= 2 ? 0.5 : -0.5,
            corner == 1 || corner == 2 ? 0.5 : -0.5);
        gl_Position.xy = (vec2(-1.0, 1.0) + position / viewportSize * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(1.0, 1.0, 1.0, Color.a);
    }
#endif
    // END ASTRALRECORD ACTION RING COOLDOWN HUD
    // BEGIN ASTRALRECORD ACTION RING COOLDOWN CENTER HUD
#if defined(IS_GUI)
    int ringCenterCount = 8 - (questCode.g >> 4);
    int ringCenterSlot = questCode.g & 15;
    int ringCenterLayer = questCode.b & 7;
    int ringCenterOpacityStep = questCode.b >> 3;
    bool ringCenterHub = questCode.g == 8;
    if (questProjection && questType == 232
            && ringCenterOpacityStep >= 1 && ringCenterOpacityStep <= 31
            && (ringCenterHub ? ringCenterLayer == 0 : ringCenterSlot < ringCenterCount && ringCenterLayer <= 5)
            && questScreen.y > questHeight + 4000.0 && questScreen.y < questHeight + 4120.0) {
        vec2 rcViewport = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        // Match the open Action Ring center (arViewport * 0.5 + (0, -12)) and orbit radius (60px).
        vec2 rcCenter = rcViewport * 0.5 + vec2(0.0, -12.0);
        float rcFitScale = clamp((min(rcViewport.x, questHeight) - 16.0) / 160.0, 0.0, 1.0);
        float rcOrbit = 60.0 * rcFitScale;
        float rcSize = (ringCenterHub ? 160.0 : 30.0) * rcFitScale;
        if (!ringCenterHub) {
            float rcAngle = 6.28318530718 * float(ringCenterSlot) / float(ringCenterCount);
            rcCenter += vec2(sin(rcAngle), -cos(rcAngle)) * rcOrbit;
            float rcColumn = ringCenterLayer == 2 ? -2.5 : ringCenterLayer == 3 ? 2.5
                : ringCenterLayer == 4 ? -4.0 : ringCenterLayer == 5 ? 4.0 : 0.0;
            rcCenter.x += rcColumn * (30.0 / 14.0) * rcFitScale;
        }
        if (rcFitScale < 0.45) {
            rcSize = 0.0;
        }
        int rcCorner = gl_VertexIndex & 3;
        if ((questScreen.y - questHeight > 4038.0) != (rcCorner == 1 || rcCorner == 2)) {
            rcCorner ^= 2;
        }
        vec2 rcPos = rcCenter + rcSize * vec2(rcCorner >= 2 ? 0.5 : -0.5,
            rcCorner == 1 || rcCorner == 2 ? 0.5 : -0.5);
        gl_Position.xy = (vec2(-1.0, 1.0) + rcPos / rcViewport * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(1.0, 1.0, 1.0, Color.a * (float(ringCenterOpacityStep) / 31.0));
    }
#endif
    // END ASTRALRECORD ACTION RING COOLDOWN CENTER HUD
    // BEGIN ASTRALRECORD ACTION RING VFX
#if defined(IS_GUI)
    float arVfxY = questScreen.y - questHeight * 0.5;
    bool arVfxLegacy = questType >= 228 && questType <= 230;
    bool arVfxScaled = questType >= 1 && questType <= 191 && (questType & 63) != 0;
    if (questProjection && (arVfxLegacy || arVfxScaled)
            && arVfxY > 12700.0 && arVfxY < 13100.0) {
        int arKind = arVfxLegacy ? questType : (228 + (questType >> 6));
        float arOpacity = arVfxLegacy ? 1.0 : float(questType & 63) / 63.0;
        int arCorner = gl_VertexIndex & 3;
        if ((arVfxY > 12884.0) != (arCorner == 1 || arCorner == 2)) {
            arCorner ^= 2;
        }
        vec2 arViewport = vec2(2.0 / abs(ProjMat[0][0]), questHeight);
        vec2 arCenter = arViewport * 0.5;
        vec2 arRingCenter = arCenter + vec2(0.0, -12.0);
        vec2 arDock = arCenter + vec2(0.0, 52.0);
        float arT = float(questCode.b) / 255.0;
        float arAnimT = clamp((Color.a - 0.035) / 0.965, 0.0, 1.0);
        float arTau = 6.28318530718;
        float arRingHaloPhase = fract(GameTime * 200.0) * arTau;
        float arDockHaloPhase = fract(GameTime * 300.0) * arTau;
        float arDockSparkPhase = fract(GameTime * 400.0) * arTau;
        float arSweepPhase = fract(GameTime * 400.0) * arTau;
        float arFocusHaloPhase = fract(GameTime * 480.0) * arTau;
        float arFocusAuraPhase = fract(GameTime * 600.0) * arTau;
        float arIdlePhase = fract(GameTime * 300.0) * arTau;
        vec3 arGold = vec3(1.0, 0.878, 0.541);
        vec3 arTeal = vec3(0.431, 0.933, 0.961);
        vec3 arWarm = vec3(1.0, 0.965, 0.843);
        float arCornerMix = 0.5 + 0.5 * sin(float(arCorner) * 1.57079632679 + arDockSparkPhase);
        vec3 arShimmer = mix(arGold, arTeal, arCornerMix);
        vec2 arPos = arCenter;
        float arSize = 0.0;
        float arRot = 0.0;
        vec3 arColor = vec3(1.0);
        float arAlpha = 0.0;
        bool arAlphaDriven = false;
        if (arKind == 228) {
            int arCount = ((questCode.g >> 3) & 7) + 1;
            int arSlot = questCode.g & 7;
            int arTrail = (questCode.g >> 6) & 3;
            arAlphaDriven = questCode.b == 0;
            if (!arAlphaDriven) {
                if (arTrail == 0) {
                    arPos = arDock + vec2(0.0, sin(arIdlePhase) * 1.5);
                    arSize = 32.0 + sin(arIdlePhase * 2.0) * 1.2;
                    arColor = mix(vec3(1.0), arWarm, 0.16 * (0.5 + 0.5 * sin(arIdlePhase)));
                    arAlpha = 1.0;
                }
            } else {
                float arFlyU = clamp(arAnimT / 0.62, 0.0, 1.0);
                float arAng = arTau * float(arSlot) / float(arCount);
                vec2 arStart = arRingCenter + vec2(sin(arAng), -cos(arAng)) * 60.0;
                vec2 arDelta = arDock - arStart;
                float arLen = length(arDelta);
                vec2 arPerp = abs(arStart.x - arCenter.x) < 4.0 || arLen < 0.001
                    ? vec2(1.0, 0.0) : vec2(-arDelta.y, arDelta.x) / arLen;
                if (arPerp.x * (arStart.x - arCenter.x) < 0.0) {
                    arPerp = -arPerp;
                }
                if (arTrail == 0) {
                    if (arAnimT < 0.62) {
                        float arInv = max(0.0, 1.0 - arFlyU);
                        float arEase = 1.0 - arInv * arInv * arInv;
                        float arArc = sin(3.14159265 * arFlyU) * 22.0;
                        arPos = arStart + arDelta * arEase + arPerp * arArc;
                        arSize = mix(36.0, 32.0, arEase) + 8.0 * sin(3.14159265 * arFlyU);
                        arColor = mix(vec3(1.0), arWarm, 0.25 * sin(3.14159265 * arFlyU));
                    } else {
                        float arSettle = clamp((arAnimT - 0.62) / 0.20, 0.0, 1.0);
                        arPos = arDock + vec2(0.0, sin(arIdlePhase) * 1.5 * arSettle);
                        arSize = 32.0 + sin(arIdlePhase * 2.0) * 1.2 * arSettle;
                        arColor = mix(vec3(1.0), arWarm, 0.16 * (0.5 + 0.5 * sin(arIdlePhase)) * arSettle);
                    }
                    arAlpha = 1.0;
                } else {
                    float arLag = arTrail == 1 ? 0.045 : (arTrail == 2 ? 0.10 : 0.165);
                    float arGu = arFlyU - arLag;
                    if (arGu > 0.0 && arAnimT < 0.74) {
                        float arGc = min(1.0, arGu);
                        float arInv = max(0.0, 1.0 - arGc);
                        float arEase = 1.0 - arInv * arInv * arInv;
                        float arArc = sin(3.14159265 * arGc) * 22.0;
                        arPos = arStart + arDelta * arEase + arPerp * arArc;
                        float arFade = clamp(1.0 - max(0.0, (arAnimT - 0.56) / 0.18), 0.0, 1.0);
                        arSize = 34.0 * (1.0 - 0.07 * float(arTrail));
                        arColor = arTrail == 1 ? mix(arWarm, arGold, arCornerMix * 0.4)
                            : (arTrail == 2 ? mix(arGold, arWarm, arCornerMix * 0.6) : mix(arTeal, arGold, arCornerMix * 0.5));
                        arAlpha = (arTrail == 1 ? 0.68 : (arTrail == 2 ? 0.48 : 0.32)) * arFade * (1.0 - 0.35 * arGc);
                    }
                }
            }
        } else if (arKind == 229) {
            int arCount = ((questCode.g >> 3) & 7) + 1;
            int arSlot = questCode.g & 7;
            int arStyle = (questCode.g >> 6) & 3;
            float arAng = arTau * float(arSlot) / float(arCount);
            arPos = arRingCenter + vec2(sin(arAng), -cos(arAng)) * 60.0;
            if (arStyle == 0) {
                arRot = arFocusHaloPhase;
                arSize = 62.0 + 3.5 * sin(arFocusHaloPhase * 2.0);
                arColor = arShimmer;
                arAlpha = 0.88;
            } else if (arStyle == 1) {
                arSize = 50.0 + 4.0 * sin(arFocusAuraPhase);
                arColor = mix(arGold, arWarm, arCornerMix);
                arAlpha = 0.78 + 0.15 * sin(arFocusAuraPhase);
            } else if (arStyle == 2) {
                arAlphaDriven = questCode.b == 0;
                float arU = arAlphaDriven ? clamp(arAnimT / 0.68, 0.0, 1.0) : arT;
                if (arU < 0.995) {
                    float arInv = max(0.0, 1.0 - arU);
                    float arEase = 1.0 - arInv * arInv * arInv;
                    arRot = arU * 0.6;
                    arSize = 34.0 + 78.0 * arEase;
                    arColor = mix(arWarm, arShimmer, arU);
                    arAlpha = arInv > 0.0 ? pow(arInv, 1.4) : 0.0;
                }
            } else {
                arAlphaDriven = questCode.b == 0;
                float arU = arAlphaDriven ? clamp(arAnimT / 0.68, 0.0, 1.0) : arT;
                if (arU < 0.995) {
                    float arInv = max(0.0, 1.0 - arU);
                    arRot = arU * 1.6;
                    arSize = 28.0 + 68.0 * arU;
                    arColor = mix(vec3(1.0), arGold, arU * 0.6 + arCornerMix * 0.3);
                    arAlpha = arInv > 0.0 ? pow(arInv, 1.7) : 0.0;
                }
            }
        } else {
            int arAnchor = (questCode.g >> 5) & 7;
            int arStyle = questCode.g & 31;
            arPos = arAnchor == 0 ? arRingCenter : (arAnchor == 1 ? arCenter : arDock);
            if (arStyle == 0) {
                float arInv = max(0.0, 1.0 - arT);
                float arEase = 1.0 - arInv * arInv * arInv;
                arRot = arT * 0.45;
                arSize = arAnchor == 0 ? (48.0 + 172.0 * arEase) : (26.0 + 64.0 * arEase);
                arColor = mix(arWarm, arShimmer, arT);
                arAlpha = (arInv > 0.0 ? pow(arInv, 1.4) : 0.0) * (arAnchor == 0 ? 0.75 : 0.95);
            } else if (arStyle == 1) {
                float arPhase = arAnchor == 0 ? arRingHaloPhase : arDockHaloPhase;
                arRot = arPhase;
                arSize = arAnchor == 0 ? (210.0 + 3.0 * sin(arPhase * 2.0)) : (62.0 + 3.0 * sin(arPhase * 2.0));
                arColor = arShimmer;
                arAlpha = arAnchor == 0 ? 0.42 : 0.85;
            } else if (arStyle == 2) {
                arRot = -arDockSparkPhase;
                arSize = arAnchor == 0 ? 216.0 : (68.0 + 3.5 * cos(arDockSparkPhase * 2.0));
                arColor = mix(arTeal, arWarm, arCornerMix);
                arAlpha = arAnchor == 0 ? 0.55 : 0.92;
            } else if (arStyle == 3) {
                arAlphaDriven = true;
                if (arAnimT > 0.24) {
                    float arU = clamp((arAnimT - 0.24) / 0.38, 0.0, 1.0);
                    float arInv = max(0.0, 1.0 - arU);
                    float arEase = 1.0 - arInv * arInv * arInv;
                    float arBounce = sin(3.14159265 * arU) * 3.5;
                    float arSettle = clamp((arAnimT - 0.62) / 0.20, 0.0, 1.0);
                    arPos += vec2(0.0, sin(arIdlePhase) * 1.5 * arSettle);
                    arSize = 54.0 * (0.35 + 0.65 * arEase) + arBounce + sin(arIdlePhase * 2.0) * 1.2 * arSettle;
                    arColor = mix(mix(arWarm, vec3(1.0), arEase),
                        mix(vec3(1.0), arWarm, 0.14 * (0.5 + 0.5 * sin(arIdlePhase + float(arCorner)))), arSettle);
                    arAlpha = arEase;
                }
            } else if (arStyle == 4) {
                arPos += vec2(0.0, sin(arIdlePhase) * 1.5);
                arSize = 54.0 + sin(arIdlePhase * 2.0) * 1.2;
                arColor = mix(vec3(1.0), arWarm, 0.14 * (0.5 + 0.5 * sin(arIdlePhase + float(arCorner))));
                arAlpha = 1.0;
            } else if (arStyle == 5) {
                arAlphaDriven = true;
                float arU = clamp(arAnimT / 0.62, 0.0, 1.0);
                float arInv = max(0.0, 1.0 - arU);
                float arEase = 1.0 - arInv * arInv * arInv;
                float arSettle = clamp((arAnimT - 0.62) / 0.20, 0.0, 1.0);
                arRot = (1.0 - arEase) * 0.78539816;
                arSize = (78.0 - 34.0 * arEase) + 2.5 * sin(arIdlePhase * 2.0) * arSettle;
                arColor = mix(mix(arWarm, arGold, arEase * 0.5), mix(vec3(1.0), arShimmer, 0.35), arSettle);
                arAlpha = mix(0.45 + 0.47 * arEase, 0.92, arSettle);
            } else if (arStyle == 6) {
                arSize = 44.0 + 2.5 * sin(arIdlePhase * 2.0);
                arColor = mix(vec3(1.0), arShimmer, 0.35);
                arAlpha = 0.92;
            } else if (arStyle == 7) {
                arRot = arSweepPhase;
                arSize = 198.0;
                arColor = mix(arTeal, arGold, arCornerMix);
                arAlpha = 0.72;
            } else if (arStyle == 8) {
                arAlphaDriven = true;
                if (arAnimT > 0.58 && arAnimT < 0.995) {
                    float arU = clamp((arAnimT - 0.58) / 0.415, 0.0, 1.0);
                    float arInv = max(0.0, 1.0 - arU);
                    arRot = arU * 1.4;
                    arSize = 24.0 + 60.0 * arU;
                    arColor = mix(vec3(1.0), arTeal, arU * 0.5 + arCornerMix * 0.3);
                    arAlpha = arInv > 0.0 ? pow(arInv, 1.6) : 0.0;
                }
            } else if (arStyle == 9) {
                arAlphaDriven = true;
                if (arAnimT < 0.38) {
                    float arU = arAnimT / 0.38;
                    arRot = arU * 0.28;
                    arSize = 196.0 - 116.0 * (arU * arU);
                    arColor = mix(arWarm, arGold, arU);
                    arAlpha = 0.82 * (1.0 - arU);
                }
            } else if (arStyle == 10) {
                arAlphaDriven = true;
                if (arAnimT > 0.30) {
                    float arU = clamp((arAnimT - 0.30) / 0.38, 0.0, 1.0);
                    float arInv = max(0.0, 1.0 - arU);
                    float arEase = 1.0 - arInv * arInv * arInv;
                    arRot = arDockHaloPhase;
                    arSize = (62.0 + 3.0 * sin(arDockHaloPhase * 2.0)) * (0.55 + 0.45 * arEase);
                    arColor = arShimmer;
                    arAlpha = 0.85 * arEase;
                }
            } else if (arStyle == 11) {
                arAlphaDriven = true;
                if (arAnimT > 0.34) {
                    float arU = clamp((arAnimT - 0.34) / 0.38, 0.0, 1.0);
                    float arInv = max(0.0, 1.0 - arU);
                    float arEase = 1.0 - arInv * arInv * arInv;
                    arRot = -arDockSparkPhase;
                    arSize = (68.0 + 3.5 * cos(arDockSparkPhase * 2.0)) * (0.60 + 0.40 * arEase);
                    arColor = mix(arTeal, arWarm, arCornerMix);
                    arAlpha = 0.92 * arEase;
                }
            } else if (arStyle == 12) {
                arAlphaDriven = true;
                if (arAnimT > 0.58 && arAnimT < 0.995) {
                    float arU = clamp((arAnimT - 0.58) / 0.415, 0.0, 1.0);
                    float arInv = max(0.0, 1.0 - arU);
                    float arEase = 1.0 - arInv * arInv * arInv;
                    arRot = arU * 0.45;
                    arSize = 26.0 + 66.0 * arEase;
                    arColor = mix(arWarm, arShimmer, arU);
                    arAlpha = (arInv > 0.0 ? pow(arInv, 1.4) : 0.0) * 0.95;
                }
            }
        }
        vec2 arLocal = vec2(arCorner >= 2 ? 0.5 : -0.5,
            arCorner == 1 || arCorner == 2 ? 0.5 : -0.5) * arSize;
        float arCos = cos(arRot);
        float arSin = sin(arRot);
        vec2 arPixel = arPos + vec2(arLocal.x * arCos - arLocal.y * arSin,
            arLocal.x * arSin + arLocal.y * arCos);
        gl_Position.xy = (vec2(-1.0, 1.0) + arPixel / arViewport * vec2(2.0, -2.0)) * gl_Position.w;
        vertexColor = vec4(arColor, (arAlphaDriven ? arAlpha : arAlpha * Color.a) * arOpacity);
    }
#endif
    // END ASTRALRECORD ACTION RING VFX
    // BEGIN ASTRALRECORD HUD OPACITY
#if defined(IS_GUI)
    if (questProjection && questType == 231) {
        if (questCode.b == 255 && questCode.g == 0) {
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            vertexColor = vec4(0.0);
        } else if (questCode.b == 253 || questCode.b == 254) {
            vec3 opTint = questCode.b == 254 ? vec3(0.6039, 0.6196, 0.6824) : vec3(1.0);
            vertexColor = vec4(opTint, Color.a * (float(questCode.g) / 255.0));
        }
    }
#endif
    // END ASTRALRECORD HUD OPACITY
    // BEGIN ASTRALRECORD SKILL VFX
#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
    ivec3 vfxCode = ivec3(round(Color.rgb * 255.0));
    bool vfxOrtho = abs(ProjMat[3][3] - 1.0) < 0.001 && abs(ProjMat[2][3]) < 0.001;
    // BEGIN ASTRALRECORD MOB TELEGRAPH
    // The warning glyph receives the same interpolated charge as the floor fill.
    if (!vfxOrtho && all(equal(vfxCode, ivec3(254, 80, 48)))) {
        float charge = clamp((Color.a * 255.0 - 144.0) / 111.0, 0.0, 1.0);
        float edge = float((gl_VertexIndex & 3) >= 2);
        float pulse = 0.5 + 0.5 * cos(charge * 12.566371 - edge * 1.6);
        vec3 ember = mix(vec3(1.0, 0.23, 0.07), vec3(1.0, 0.76, 0.25), pulse);
        vertexColor = vec4(mix(ember, vec3(1.0, 0.97, 0.84), smoothstep(0.7, 1.0, charge)),
                           0.80 + 0.20 * max(pulse, charge));
    }
    // END ASTRALRECORD MOB TELEGRAPH
    if (!vfxOrtho && vfxCode.r == 254 && vfxCode.g >= 249 && vfxCode.g <= 252 && vfxCode.b >= 1 && vfxCode.b <= 63) {
        int vfxPalette = 252 - vfxCode.g;
        int vfxKind = vfxCode.b >> 4;
        float vfxPhase = float(vfxCode.b & 15) / 15.0;
        int vfxCorner = gl_VertexIndex & 3;
        float vfxAngle = float(vfxCorner) * 1.57079632679 + vfxPhase * 6.28318530718;
        float vfxWave = sin(vfxAngle) * (0.85 + 0.75 * sin(vfxPhase * 3.14159265));
        float vfxRipple = cos(vfxAngle * 2.0) * 0.55 * (1.0 - vfxPhase * 0.5);
        vec3 vfxPos = Position + vec3(vfxRipple, vfxWave, vfxRipple);
        gl_Position = ProjMat * ModelViewMat * vec4(vfxPos, 1.0);
        float vfxBlend = 0.5 + 0.5 * sin(vfxAngle + float(vfxKind) * 1.4);
        vec3 vfxC1 = vfxPalette == 1 ? vec3(1.0, 0.52, 0.16) : vfxPalette == 2 ? vec3(0.24, 0.84, 0.56) : vfxPalette == 3 ? vec3(0.32, 0.62, 1.0) : vec3(0.34, 0.61, 1.0);
        vec3 vfxC2 = vfxPalette == 1 ? vec3(1.0, 0.88, 0.42) : vfxPalette == 2 ? vec3(0.76, 1.0, 0.68) : vfxPalette == 3 ? vec3(0.92, 1.0, 0.45) : vec3(0.47, 0.94, 1.0);
        vec3 vfxC3 = vfxPalette == 1 ? vec3(0.92, 0.25, 0.14) : vfxPalette == 2 ? vec3(0.98, 0.90, 0.46) : vfxPalette == 3 ? vec3(0.68, 0.86, 1.0) : vec3(0.78, 0.52, 1.0);
        vec3 vfxRgb = mix(mix(vfxC1, vfxC2, vfxBlend), vfxC3, 0.35 * (1.0 - vfxBlend) + 0.25 * vfxPhase);
        vfxRgb = mix(vfxRgb, vec3(1.0), 0.38 * (1.0 - vfxPhase));
        float vfxAlpha = Color.a * clamp(1.0 - 0.72 * vfxPhase * vfxPhase, 0.0, 1.0);
        vertexColor = vec4(vfxRgb, vfxAlpha);
    }
#endif
    // END ASTRALRECORD SKILL VFX
}
