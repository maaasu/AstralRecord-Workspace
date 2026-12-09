package dev.astralrecord.server.feature.player;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

/** Javaリソースパックのドッジ残数・回復中の枠。操作状態や回復自体は変更しない。 */
public final class DodgeChargeHud {
    private static final Key FONT = Key.key("astralrecord", "dodge_charges");
    private static final Component SPACER = Component.text("\uE127").font(FONT).color(NamedTextColor.WHITE);

    public record State(int current, int capacity, int recovery) {}
    public record Display(Component glyphs, int layout) {
        public static final Display EMPTY = new Display(Component.empty(), 0);
    }

    private DodgeChargeHud() {}

    public static Component render(State state, boolean rightHanded, boolean offHandOccupied) {
        return display(state, rightHanded, offHandOccupied).glyphs();
    }

    public static Display display(State state, boolean rightHanded, boolean offHandOccupied) {
        int mode = rightHanded ? 1 : offHandOccupied ? 3 : 2;
        int capacity = Math.clamp(state.capacity(), 0, 6);
        if (capacity == 0) return Display.EMPTY;
        int layout = (mode << 3) | capacity;
        var result = dev.astralrecord.server.shared.hud.HudGlyphs.builder();
        for (int slot = 0; slot < capacity; slot++) {
            int fill = slot < state.current() ? 6 : slot == state.current() ? Math.clamp(state.recovery(), 0, 5) : 0;
            result.append(Component.text(String.valueOf((char) (0xe120 + fill)))
                    .font(FONT).color(TextColor.color(227, slot, layout)));
            result.append(SPACER);
        }
        return new Display(result.build(), layout);
    }
}
