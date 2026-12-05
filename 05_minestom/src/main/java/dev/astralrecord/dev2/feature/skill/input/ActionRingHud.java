package dev.astralrecord.dev2.feature.skill.input;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.SetTitleSubTitlePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.packet.server.play.SetTitleTimePacket;

/** Java 版のタイトル領域に、配布済みのフォントで本人のリングを描画する。 */
final class ActionRingHud {
    private static final String REWIND = "\uE400";
    private static final TextColor DIMMED = TextColor.color(0x9a9eae);
    private static final int TITLE_HEARTBEAT = 16;

    private Component lastImage;
    private Component lastDetail;
    private long lastSent;

    void render(Player player, List<ActionRing.Slot> slots, int focus, int confirmed, boolean hold,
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
            detail = slot.name().append(Component.text("　攻撃で発動", NamedTextColor.GREEN));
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
                detail = focus < 0 ? Component.text(hold ? "視点で選択・使う操作を離して確定" : "視点で選択・攻撃で確定",
                        NamedTextColor.YELLOW) : detail(slots.get(focus));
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

    private static Component detail(ActionRing.Slot slot) {
        if (slot.remainingTicks() > 0) return slot.name().append(Component.text(
                "　クールタイム " + ActionRing.cooldownCount(slot.remainingTicks()) + "秒", NamedTextColor.YELLOW));
        if (!slot.available()) return slot.name().append(Component.text("　使用不可", NamedTextColor.RED));
        return slot.name();
    }

    private static void glyph(TextComponent.Builder image, int code, TextColor color, boolean overlay) {
        String glyph = Character.toString(code);
        image.append(Component.text(overlay ? REWIND + glyph : glyph).color(color));
    }
}
