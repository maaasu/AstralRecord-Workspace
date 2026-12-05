package dev.astralrecord.dev2.feature.skill.hud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.shared.hud.HudGlyphs;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.Test;

public final class EquippedSkillHudTest {
    private static final Key SPACE = Key.key("astralrecord", "quest_hud_space");
    private static final Key PIXEL = Key.key("astralrecord", "quest_hud_pixel_text");
    private static final Key BACKGROUND = Key.key("astralrecord", "quest_hud");
    private static final Key ICON = Key.key("astralrecord", "location_hud_icons");

    @Test
    public void retainsUnlockedSlotsAndOnlyAnIndependentLeftClick() {
        var active = Arrays.asList(SkillLoadout.NORMAL_ATTACK, null, "first", "passive",
                null, null, null, "second", "locked");
        var result = EquippedSkillHud.collect(loadout(active, "left", true), EquippedSkillHudTest::entry);
        assertEquals(List.of(3, 8, 0), result.stream().map(EquippedSkillHud.Entry::slot).toList());
        assertEquals(List.of("first", "second", "left"), result.stream().map(EquippedSkillHud.Entry::name).toList());
        assertEquals(List.of(3, 8), EquippedSkillHud.collect(loadout(active, "SECOND", true), EquippedSkillHudTest::entry)
                .stream().map(EquippedSkillHud.Entry::slot).toList());
        assertTrue(EquippedSkillHud.collect(loadout(active, "left", false), EquippedSkillHudTest::entry).isEmpty());
    }

    @Test
    public void rightHudGlyphsCarryZeroWidthAndUseTheSameRowCount() throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        var entries = List.of(
                new EquippedSkillHud.Entry(8, "長いスキルの名前".repeat(6), 0, EquippedSkillHud.State.READY),
                new EquippedSkillHud.Entry(0, "次のスキル", 1, EquippedSkillHud.State.COOLDOWN),
                new EquippedSkillHud.Entry(5, "魔法", 0, EquippedSkillHud.State.MANA));
        var overlay = EquippedSkillHud.render(entries, messages, "ja", 7);
        assertTrue(HudGlyphs.available());
        var components = overlay.children();
        assertFalse(components.isEmpty());
        for (int index = 0; index < components.size(); index += 2) {
            var glyph = (TextComponent) components.get(index);
            var spacer = (TextComponent) components.get(index + 1);
            int value = glyph.color().value();
            int r = value >> 16;
            int g = value >> 8 & 255;
            int b = value & 255;
            int advance;
            assertTrue(g >= 8 && g < 172);
            if (BACKGROUND.equals(glyph.font())) {
                assertEquals(131, r);
                assertTrue(g + (1 << (b >> 5)) <= 172);
                advance = 7;
            } else {
                assertEquals(4, r / 8 * 2 + 1 + (b >> 7));
                advance = ICON.equals(glyph.font()) ? 11 : HudGlyphs.pixelWidth(glyph.content());
            }
            assertEquals(SPACE, spacer.font());
            assertEquals(0xE000 + advance, spacer.content().codePointAt(0));
        }
        var characters = overlay.children().stream().map(TextComponent.class::cast)
                .filter(component -> PIXEL.equals(component.font())).map(TextComponent::content).toList();
        var text = String.join("", characters);
        assertTrue(text.contains("8.長いスキルの名前"));
        assertTrue(text.contains("…準備完了"));
        assertTrue(text.contains("左次のスキル0.1s"));
        assertTrue(text.contains("5.魔法MP不足"));
        assertTrue(overlay.children().stream().anyMatch(component -> ICON.equals(component.font())));
        assertFalse(EquippedSkillHud.render(entries, messages, "ja", 6).children().stream()
                .anyMatch(component -> ICON.equals(component.font())));
        assertEquals(Component.empty(), EquippedSkillHud.render(entries, messages, "ja", 5));
        assertEquals(Component.empty(), EquippedSkillHud.render(List.of(), messages, "ja", 7));
    }

    @Test
    public void displaysRemainingTicksRoundedUpToTenths() {
        assertEquals("0.1s", EquippedSkillHud.seconds(1));
        assertEquals("0.1s", EquippedSkillHud.seconds(2));
        assertEquals("1.1s", EquippedSkillHud.seconds(21));
    }

    private static SkillLoadout loadout(List<String> active, String left, boolean unlocked) {
        var presets = IntStream.rangeClosed(1, SkillLoadout.PRESET_COUNT).mapToObj(index ->
                new SkillLoadout.Preset(index, index == 1 ? active : List.of(), index == 1 ? left : null,
                        List.of(), index == 1 && unlocked, 0)).toList();
        return new SkillLoadout(UUID.randomUUID(), List.of(), presets, 1, 0, 8, 0);
    }

    private static EquippedSkillHud.Entry entry(Integer slot, String binding) {
        return binding.equals("passive") ? null : new EquippedSkillHud.Entry(slot, binding, 0, EquippedSkillHud.State.READY);
    }
}
