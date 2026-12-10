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


def block(path):
    source = (PACK / path).read_text(encoding="utf-8")
    return source.split("// BEGIN ASTRALRECORD ACTION RING COOLDOWN HUD", 1)[1].split(
        "// END ASTRALRECORD ACTION RING COOLDOWN HUD", 1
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
    print(f"OK: {len(SHADERS)} shader layouts; {cases} viewport / quest-row cases")


if __name__ == "__main__":
    main()
