package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.player.model.DodgeCharges;
import io.github.maaasu.astralRecord.feature.skill.model.ActionRingCooldownEntry;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.inventory.MainHand;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DodgeChargeGlyphsTest {
    private static final Key DODGE_FONT = Key.key("astralrecord", "dodge_charges");
    private static final Key RING_FONT = Key.key("astralrecord", "action_ring_cooldown");
    private static final long NOW_MS = 10_000L;

    /** 使用可能な枠、回復中の枠、待機中の枠の字形・配置・相殺を確認します。 */
    @Test
    void encodesOneThreeAndSixChargeSlots() {
        var one = new DodgeCharges.Snapshot(1, 1, 0);
        assertDodgeSlots(DodgeChargeGlyphs.render(one, NOW_MS, MainHand.RIGHT, false), 9, "\uE126");
        assertDodgeSlots(DodgeChargeGlyphs.render(one, NOW_MS, MainHand.RIGHT, true), 9, "\uE126");
        assertDodgeSlots(DodgeChargeGlyphs.render(one, NOW_MS, MainHand.LEFT, false), 17, "\uE126");
        assertDodgeSlots(DodgeChargeGlyphs.render(new DodgeCharges.Snapshot(1, 3, NOW_MS + 1_000), NOW_MS,
            MainHand.LEFT, true), 27, "\uE126\uE123\uE120");
        assertDodgeSlots(DodgeChargeGlyphs.render(new DodgeCharges.Snapshot(0, 6, NOW_MS + 1), NOW_MS,
            MainHand.RIGHT, false), 14, "\uE125\uE120\uE120\uE120\uE120\uE120");
    }

    /** チャージ非表示時の符号は従来と同じで、表示時は全リング字形が同じ配置情報を持つことを確認します。 */
    @Test
    void ringUsesTheOriginalColorsWithoutDodgeAndAddsOnlyTheLayoutFlagWithDodge() {
        List<ActionRingCooldownEntry> entries = List.of(new ActionRingCooldownEntry(2, "skill", 40, 80, false));

        assertEquals(ActionRingCooldownGlyphs.render(entries), ActionRingCooldownGlyphs.render(entries, 0));
        assertRing(ActionRingCooldownGlyphs.render(entries), 0);
        assertRing(ActionRingCooldownGlyphs.render(entries, 9), 72);
        assertRing(ActionRingCooldownGlyphs.render(entries, 27), 216);
        assertRing(ActionRingCooldownGlyphs.render(entries, 30), 240);
    }

    /**
     * @param display 検証するドッジ字形
     * @param layout 最大ストック数とホットバー右側の状態の期待符号
     * @param codePoints 左から順に並んだ期待字形
     */
    private static void assertDodgeSlots(DodgeChargeGlyphs.Display display, int layout, String codePoints) {
        List<Component> children = display.glyphs().children();
        assertEquals(layout, display.layout());
        assertEquals(codePoints.length() * 2, children.size());
        for (int slot = 0; slot < codePoints.length(); slot++) {
            assertGlyph(children.get(slot * 2), DODGE_FONT, codePoints.substring(slot, slot + 1),
                TextColor.color(227, slot, layout));
            assertGlyph(children.get(slot * 2 + 1), DODGE_FONT, "\uE127", TextColor.color(0xFFFFFF));
        }
    }

    /**
     * @param ring 検証するリング字形
     * @param flag 最大ストック数とホットバー右側の状態を詰めた青成分の上位ビット
     */
    private static void assertRing(Component ring, int flag) {
        List<Component> children = ring.children();
        assertEquals(6, children.size());
        assertGlyph(children.get(0), RING_FONT, "\uE10C", TextColor.color(226, 8, flag));
        assertGlyph(children.get(2), RING_FONT, "\uE105", TextColor.color(226, 112, flag));
        assertGlyph(children.get(4), RING_FONT, "\uE10F", TextColor.color(226, 112, flag + 1));
        for (int i = 1; i < children.size(); i += 2) {
            assertGlyph(children.get(i), RING_FONT, "\uE118", TextColor.color(0xFFFFFF));
        }
    }

    /**
     * @param component 検証するコンポーネント
     * @param font 期待するフォント
     * @param content 期待する字形
     * @param color 期待する描画マーカーの色
     */
    private static void assertGlyph(Component component, Key font, String content, TextColor color) {
        assertEquals(content, ((TextComponent) component).content());
        assertEquals(font, component.font());
        assertEquals(color, component.color());
    }
}
