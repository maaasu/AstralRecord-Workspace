package dev.astralrecord.dev2.core;

import net.kyori.adventure.text.TextComponent;
import org.junit.Test;
import static org.junit.Assert.*;

public class DodgeChargeHudTest {
    @Test public void encodesFullRecoveringAndEmptySlotsWithPackHandLayout() {
        var hud = DodgeChargeHud.render(new DodgeChargeHud.State(1, 3, 4), false, true);
        var slots = hud.children().stream().filter(c -> c.color() != null && c.color().red() == 227).toList();
        assertEquals(3, slots.size());
        assertEquals("\uE126", ((TextComponent) slots.get(0)).content());
        assertEquals("\uE124", ((TextComponent) slots.get(1)).content());
        assertEquals("\uE120", ((TextComponent) slots.get(2)).content());
        assertEquals(27, slots.get(0).color().blue());
    }
}
