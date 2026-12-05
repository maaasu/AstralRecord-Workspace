package dev.astralrecord.dev2.feature.skill.hud;

import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.shared.hud.HudGlyphs;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;

/** 既存の現在地HUDと同じ座標・配色で装備スキルを描画する。 */
public final class EquippedSkillHud {
    private static final Key ICON_FONT = Key.key("astralrecord", "location_hud_icons");
    private static final Key BACKGROUND_FONT = Key.key("astralrecord", "quest_hud");
    private static final int LEFT = 10;
    private static final int SLOT_WIDTH = 20;
    private static final int RIGHT = 166;
    private static final int BACKGROUND_PADDING = 2;

    public enum State {
        READY("P_5677", 8), MANA("P_5895", 4), ENERGY("P_5896", 4), BLOCKED("P_5897", 4), COOLDOWN(null, 6);

        private final String label;
        private final int palette;

        State(String label, int palette) {
            this.label = label;
            this.palette = palette;
        }
    }

    public record Entry(int slot, String name, long remainingTicks, State state) {}

    private EquippedSkillHud() {}

    /** 解放済み枠の順序を保ち、未設定・通常攻撃・左クリックの重複を省く。 */
    public static List<Entry> collect(SkillLoadout loadout, BiFunction<Integer, String, Entry> resolve) {
        var preset = loadout.selectedPreset();
        if (!preset.unlocked()) return List.of();
        var bindings = preset.active().subList(0, loadout.activeSlotCount());
        var entries = new ArrayList<Entry>(bindings.size() + 1);
        for (int index = 0; index < bindings.size(); index++) {
            var binding = bindings.get(index);
            if (binding == null || SkillLoadout.NORMAL_ATTACK.equals(binding)) continue;
            var entry = resolve.apply(index + 1, binding);
            if (entry != null) entries.add(entry);
        }
        var left = preset.leftClick();
        if (left != null && !SkillLoadout.NORMAL_ATTACK.equals(left) && bindings.stream().noneMatch(left::equalsIgnoreCase)) {
            var entry = resolve.apply(0, left);
            if (entry != null) entries.add(entry);
        }
        return List.copyOf(entries);
    }

    public static Component render(List<Entry> entries, MessageCatalog messages, String language, int version) {
        if (entries.isEmpty() || !HudGlyphs.available() || (version != 6 && version != 7)) return Component.empty();
        int rows = entries.size() + 1;
        int textMarker = (rows - 1) / 2 * 8;
        int parity = ((rows - 1) & 1) * 128;
        var background = HudGlyphs.builder();
        var foreground = HudGlyphs.builder();
        if (version == 7) HudGlyphs.appendGlyph(foreground, ICON_FONT, 0xEB02, 11, textMarker + 7, LEFT, parity);
        int titleLeft = version == 7 ? LEFT + 12 : LEFT;
        String cooldown = messages.text(language, "P_5678");
        int ctLeft = Math.max(titleLeft + 5, RIGHT - HudGlyphs.pixelWidth(cooldown));
        HudGlyphs.appendPixelText(foreground, messages.text(language, "P_5676"), ctLeft - titleLeft - 5,
                titleLeft, textMarker + 2, parity, true);
        int headerRight = HudGlyphs.appendPixelText(foreground, cooldown, RIGHT - ctLeft,
                ctLeft, textMarker + 1, parity, true);
        appendBackground(background, rows, 0, headerRight);

        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            int row = index + 1;
            int encodedRow = parity + row;
            var state = entry.state();
            var name = entry.name().isBlank() ? messages.text(language, "P_5673") : entry.name();
            var slot = entry.slot() == 0 ? messages.text(language, "P_5679") : entry.slot() + ".";
            var value = state == State.COOLDOWN ? seconds(entry.remainingTicks()) : messages.text(language, state.label);
            int valueLeft = Math.max(LEFT + SLOT_WIDTH + 5, RIGHT - HudGlyphs.pixelWidth(value));
            HudGlyphs.appendPixelText(foreground, slot, SLOT_WIDTH, LEFT, textMarker + 1, encodedRow, true);
            HudGlyphs.appendPixelText(foreground, name, valueLeft - 5 - LEFT - SLOT_WIDTH,
                    LEFT + SLOT_WIDTH, textMarker, encodedRow, true);
            int valueRight = HudGlyphs.appendPixelText(foreground, value, RIGHT - valueLeft, valueLeft,
                    textMarker + (state.palette & 7), encodedRow + (state.palette >= 8 ? 64 : 0), true);
            appendBackground(background, rows, row, valueRight);
        }
        return background.append(foreground.build().children()).build();
    }

    static String seconds(long ticks) {
        long tenths = ticks / 2 + ticks % 2;
        return tenths / 10 + "." + tenths % 10 + "s";
    }

    private static void appendBackground(TextComponent.Builder result, int rows, int row, int right) {
        for (int x = LEFT - BACKGROUND_PADDING; x < right + BACKGROUND_PADDING;) {
            int width = Integer.highestOneBit(right + BACKGROUND_PADDING - x);
            int encodedRow = row + (Integer.numberOfTrailingZeros(width) << 5);
            HudGlyphs.appendGlyph(result, BACKGROUND_FONT, 0xE010, 7, 128 + rows - 1, x, encodedRow);
            x += width;
        }
    }
}
