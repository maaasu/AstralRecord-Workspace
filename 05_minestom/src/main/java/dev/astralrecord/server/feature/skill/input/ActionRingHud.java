package dev.astralrecord.server.feature.skill.input;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.SetTitleSubTitlePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.packet.server.play.SetTitleTimePacket;

/** Java 版のタイトル領域に、配布済みのフォントで本人のリングを描画する。 */
final class ActionRingHud {
    private static final String REWIND = "\uE400";
    private static final Key LABEL_FONT = Key.key("astralrecord", "action_ring_label");
    private static final Key DEFAULT_FONT = Key.key("minecraft", "default");
    private static final TextColor DIMMED = TextColor.color(0x9a9eae);
    private static final int TITLE_HEARTBEAT = 16;

    private final Key labelFont;
    private Component lastImage;
    private Component lastDetail;
    private long lastSent;

    ActionRingHud(boolean javaRingLabel) {
        labelFont = javaRingLabel ? LABEL_FONT : DEFAULT_FONT;
    }

    void render(Player player, List<ActionRing.Slot> slots, int focus, int confirmed,
                long openedTick, long focusTick, long confirmedTick, long tick) {
        long age = tick - openedTick;
        int count = slots.size();
        String font = count == ActionRing.SLOT_COUNT ? "action_ring_hud" : "action_ring_hud_" + count;
        TextComponent.Builder image = Component.text().font(Key.key("astralrecord", font));
        Component detail = Component.empty();
        if (confirmed >= 0) {
            int frame = (int) Math.clamp(tick - confirmedTick, 0, 7);
            ActionRing.Slot slot = slots.get(confirmed);
            glyph(image, 0xe409 + frame, null, false);
            glyph(image, 0xf000 + sprite(slot), null, true);
            if (age >= 2) detail = label(slot, true);
        } else {
            glyph(image, 0xe401 + (int) Math.clamp(age, 0, 7), null, false);
            if (age >= 2) {
                if (focus >= 0) {
                    long pulse = tick - focusTick;
                    glyph(image, pulse < 3 ? 0xe4d0 + 3 * focus + (int) pulse : 0xe420 + focus, null, true);
                }
                for (int i = 0; i < count; i++) showSlot(image, slots.get(i), i);
                int timer = (int) Math.clamp(Math.round(24.0 * (ActionRing.JAVA_SELECTION_TICKS - age)
                        / ActionRing.JAVA_SELECTION_TICKS), 0, 24);
                glyph(image, 0xe450 + timer, null, true);
                if (focus >= 0) detail = label(slots.get(focus), false);
            }
        }
        Component display = image.build();
        if (display.equals(lastImage) && detail.equals(lastDetail) && tick - lastSent < TITLE_HEARTBEAT) return;
        if (lastImage == null) player.sendPacket(new SetTitleTimePacket(0, 22, 2));
        player.sendPackets(new SetTitleSubTitlePacket(detail), new SetTitleTextPacket(display));
        lastImage = display;
        lastDetail = detail;
        lastSent = tick;
    }

    void clear(Player player) {
        if (lastImage != null) player.sendPacket(new ClearTitlesPacket(true));
    }

    private static int sprite(ActionRing.Slot slot) {
        int sprite = ActionRingIcons.sprite(slot.skillId());
        return sprite == 0 ? ActionRingIcons.sprite("__unavailable__") : sprite;
    }

    private static void showSlot(TextComponent.Builder image, ActionRing.Slot slot, int index) {
        boolean coolingDown = slot.remainingTicks() > 0;
        boolean ready = slot.available() && !coolingDown;
        glyph(image, 0xe800 + 256 * index + sprite(slot), ready ? null : DIMMED, true);
        if (coolingDown) {
            glyph(image, 0xe428 + index, null, true);
            int steps = Math.min(10, ActionRing.cooldownCount(slot.remainingTicks()));
            glyph(image, 0xe470 + index * 10 + steps - 1, null, true);
        } else if (!ready) {
            glyph(image, 0xe440 + index, null, true);
        }
    }

    private Component label(ActionRing.Slot slot, boolean confirmed) {
        var label = Component.text().font(labelFont).color(NamedTextColor.WHITE)
                .decoration(TextDecoration.BOLD, false).append(slot.name());
        if (confirmed) label.append(Component.text("  攻撃で発動", NamedTextColor.GREEN));
        else if (slot.remainingTicks() > 0) label.append(Component.text(
                "  " + ActionRing.cooldownCount(slot.remainingTicks()) + "秒", NamedTextColor.GOLD));
        else if (!slot.available()) label.append(Component.text("  使用不可", NamedTextColor.RED));
        return label.mapChildrenDeep(child -> child.hasDecoration(TextDecoration.BOLD)
                ? child.decoration(TextDecoration.BOLD, false) : child).build();
    }

    private static void glyph(TextComponent.Builder image, int code, TextColor color, boolean overlay) {
        String glyph = Character.toString(code);
        image.append(Component.text(overlay ? REWIND + glyph : glyph).color(color));
    }
}
