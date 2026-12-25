"""Check the dedicated Java cooldown ring block in all pack shader variants."""
from pathlib import Path
import re

PACK = Path(__file__).resolve().parents[2]
SHADERS = (
    "assets/minecraft/shaders/core/rendertype_text.vsh",
    "overlays/quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh",
    "overlays/quest_hud_88/assets/minecraft/shaders/core/text.vsh",
    "overlays/quest_hud_97/assets/minecraft/shaders/core/text.vsh",
)


def clamp(value, minimum, maximum):
    return max(minimum, min(maximum, value))


def block(path, marker="ACTION RING COOLDOWN HUD"):
    source = (PACK / path).read_text(encoding="utf-8")
    return source.split(f"// BEGIN ASTRALRECORD {marker}", 1)[1].split(
        f"// END ASTRALRECORD {marker}", 1
    )[0]


def main():
    blocks = [block(path) for path in SHADERS]
    # Renderer guards and fragment outputs vary by pack version, not its coordinates.
    coordinates = [
        shader.split("        float hotbarCenter =", 1)[1].split("        float scale =", 1)[0]
        for shader in blocks
    ]
    assert all(value == coordinates[0] for value in coordinates), "layout variants disagree"
    assert re.search(r"right = hotbarCenter - 124\.0;", coordinates[0])
    assert "center = vec2(right - width * 0.5, top + width * 0.5)" in coordinates[0]

    center_blocks = [block(path, "ACTION RING COOLDOWN CENTER HUD") for path in SHADERS]
    center_coords = [
        shader.split("        vec2 rcViewport =", 1)[1].split("        int rcCorner =", 1)[0]
        for shader in center_blocks
    ]
    assert all(value == center_coords[0] for value in center_coords), "center layout variants disagree"
    assert "vec2 rcCenter = rcViewport * 0.5 + vec2(0.0, -12.0);" in center_coords[0]
    assert "float rcOrbit = 60.0 * rcFitScale;" in center_coords[0]
    assert "questType == 232" in center_blocks[0]
    cases = 0
    for width in range(320, 1921):
        for height in (240, 241, 270, 360, 480, 720, 1080):
            right = width // 2 - 124
            quest_left = clamp(width - 172, 0, 8)
            quest_right = quest_left + 172
            quest_is_raised = width / 2 - 154 < quest_right
            left_limit = 4 if quest_is_raised else quest_right + 2
            size = clamp(min(right - left_limit, height - 8), 0, 56)
            top = height - size - 4
            left = right - size
            assert 28 <= size <= 56 and top >= 4
            assert 4 <= left < right < width / 2 - 91
            for row_count in (1, 3, 5, 8, 10):
                panel_height = 6 + 13 * row_count
                stop = height - (134 if quest_is_raised else 4)
                scale = clamp(min((width - quest_left) / 172, (stop - 4) / panel_height), 0, 1)
                quest_top = clamp(stop - panel_height * scale, 4, 48)
                assert left >= quest_right + 2 or top >= quest_top + panel_height * scale + 2
                cases += 1
            fit = clamp((min(width, height) - 16) / 160, 0, 1)
            assert fit >= 0.45
            cx, cy = width * 0.5, height * 0.5 - 12.0
            slot_radius = 60.0 * fit + 15.0 * fit
            hub_radius = 80.0 * fit
            outer_radius = max(slot_radius, hub_radius)
            assert 0 <= cx - outer_radius and cx + outer_radius <= width
            assert 0 <= cy - outer_radius and cy + outer_radius <= height
    print(f"OK: {len(SHADERS)} shader layouts (left + center); {cases} viewport / quest-row cases")


if __name__ == "__main__":
    main()
