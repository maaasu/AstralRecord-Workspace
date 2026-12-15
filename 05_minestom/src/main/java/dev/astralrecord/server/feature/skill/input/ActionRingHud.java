package dev.astralrecord.server.feature.skill.input;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.SetTitleSubTitlePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.packet.server.play.SetTitleTimePacket;

/** Java 版のタイトル領域に、配布済みのフォントとシェーダー VFX で本人のリングを描画する。 */
final class ActionRingHud {
    private static final String REWIND = "\uE400";
    private static final String VFX_REWIND = "\uE2FF";
    private static final Key LABEL_FONT = Key.key("astralrecord", "action_ring_label");
    private static final Key VFX_FONT = Key.key("astralrecord", "action_ring_vfx");
    private static final Key DEFAULT_FONT = Key.key("minecraft", "default");
    private static final TextColor DIMMED = TextColor.color(0x9a9eae);
    private static final TextColor RETRACTING = TextColor.color(0x90867e);
    private static final TextColor PROMPT_MINT = TextColor.color(0x88ffaa);
    private static final int TITLE_HEARTBEAT = 16;
    private static final int FLIGHT_TICKS = 6;

    // action_ring_vfx.json のスプライト符号
    private static final int VFX_HALO = 0xE200;
    private static final int VFX_STARBURST = 0xE201;
    private static final int VFX_SHOCKWAVE = 0xE202;
    private static final int VFX_MEDALLION = 0xE203;
    private static final int VFX_RETICLE = 0xE204;
    private static final int VFX_SPARKLES = 0xE205;
    private static final int VFX_SELECTION_AURA = 0xE206;
    private static final int VFX_RING_SHIMMER = 0xE207;
    private static final int VFX_SKILL_ICON_BASE = 0xE800;

    // action_ring_label_icons.png のインライン操作・状態アイコン
    private static final String ICON_LMB = "\uE4E0";
    private static final String ICON_COOLDOWN = "\uE4E2";
    private static final String ICON_BLOCKED = "\uE4E3";

    // コアシェーダー (BEGIN ASTRALRECORD ACTION RING VFX) の種別マーカー
    private static final int MARKER_FLIGHT_ICON = 228;
    private static final int MARKER_SLOT_VFX = 229;
    private static final int MARKER_ANCHOR_VFX = 230;

    private static final int ANCHOR_RING = 0;
    private static final int ANCHOR_CROSSHAIR = 1;
    private static final int ANCHOR_DOCK = 2;

    private final Key labelFont;
    private final boolean vfxEnabled;
    private Component lastImage;
    private Component lastDetail;
    private long lastSent;

    ActionRingHud(boolean javaRingLabel) {
        this(javaRingLabel, false);
    }

    ActionRingHud(boolean javaRingLabel, boolean vfxEnabled) {
        labelFont = javaRingLabel ? LABEL_FONT : DEFAULT_FONT;
        this.vfxEnabled = javaRingLabel && vfxEnabled;
    }

    void render(Player player, List<ActionRing.Slot> slots, int focus, int confirmed,
                long openedTick, long focusTick, long confirmedTick, long tick) {
        long age = tick - openedTick;
        int count = slots.size();
        String font = count == ActionRing.SLOT_COUNT ? "action_ring_hud" : "action_ring_hud_" + count;
        TextComponent.Builder image = Component.text().font(Key.key("astralrecord", font));
        Component detail = Component.empty();
        if (confirmed >= 0) {
            ActionRing.Slot slot = slots.get(confirmed);
            if (vfxEnabled) {
                renderConfirmedVfx(image, slot, confirmed, count, openedTick, confirmedTick, tick);
                detail = label(slot, true);
            } else {
                int frame = (int) Math.clamp(tick - confirmedTick, 0, 7);
                glyph(image, 0xe409 + frame, null, false);
                glyph(image, 0xf000 + sprite(slot), null, true);
                if (age >= 2) detail = label(slot, true);
            }
        } else {
            if (vfxEnabled) {
                renderRingBackdropVfx(image, age, tick);
            }
            glyph(image, 0xe401 + (int) Math.clamp(age, 0, 7), null, false);
            if (age >= 2) {
                if (focus >= 0) {
                    if (vfxEnabled && slots.get(focus).ready()) {
                        renderFocusedSlotVfx(image, focus, count, focusTick, tick);
                    }
                    long pulse = tick - focusTick;
                    glyph(image, pulse >= 0 && pulse < 3 ? 0xe4d0 + 3 * focus + (int) pulse : 0xe420 + focus, null, true);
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

    private static void renderRingBackdropVfx(TextComponent.Builder image, long age, long tick) {
        if (age >= 0 && age <= 6) {
            int progress = (int) Math.clamp(age * 42, 0, 255);
            vfxGlyph(image, VFX_SHOCKWAVE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 0), progress);
        }
        if (age >= 2) {
            vfxGlyph(image, VFX_HALO, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 1), phase(tick, 3));
            vfxGlyph(image, VFX_RING_SHIMMER, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 7), phase(tick, 6));
        }
    }

    private static void renderFocusedSlotVfx(TextComponent.Builder image, int focus, int count,
                                             long focusTick, long tick) {
        vfxGlyph(image, VFX_HALO, MARKER_SLOT_VFX, encodeSlot(0, count, focus), phase(tick, 8));
        vfxGlyph(image, VFX_SELECTION_AURA, MARKER_SLOT_VFX, encodeSlot(1, count, focus), phase(tick, 12));
        long sinceFocus = tick - focusTick;
        if (sinceFocus >= 0 && sinceFocus <= 3) {
            int progress = (int) Math.clamp(sinceFocus * 70 + 35, 0, 255);
            vfxGlyph(image, VFX_STARBURST, MARKER_SLOT_VFX, encodeSlot(3, count, focus), progress);
        }
    }

    private static void renderConfirmedVfx(TextComponent.Builder image, ActionRing.Slot slot,
                                           int confirmed, int count, long openedTick, long confirmedTick, long tick) {
        long elapsed = Math.max(0, tick - confirmedTick);
        // 確定直後の数 tick は確定時の開度から外周リングを縮小退場させ、急に消える違和感を抑える。
        int maxOpen = (int) Math.clamp(confirmedTick - openedTick, 0, 6);
        int retractFrame = maxOpen - (int) elapsed * 2;
        if (elapsed <= 3 && retractFrame >= 0) {
            glyph(image, 0xe401 + retractFrame, RETRACTING, false);
        }
        // 選択元スロットでの確定ショックウェーブ＆閃光バースト
        if (elapsed <= 7) {
            int waveProgress = (int) Math.clamp(elapsed * 36 + 18, 0, 255);
            int starProgress = (int) Math.clamp(elapsed * 38 + 20, 0, 255);
            vfxGlyph(image, VFX_SHOCKWAVE, MARKER_SLOT_VFX, encodeSlot(2, count, confirmed), waveProgress);
            vfxGlyph(image, VFX_STARBURST, MARKER_SLOT_VFX, encodeSlot(3, count, confirmed), starProgress);
        }
        // 中央クロスヘアを塞がないオープンセンター照準レティクル（確定でロックオン収束→待機呼吸）
        if (elapsed <= FLIGHT_TICKS) {
            int lockProgress = (int) Math.clamp(elapsed * 255 / FLIGHT_TICKS, 0, 255);
            vfxGlyph(image, VFX_RETICLE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_CROSSHAIR, 5), lockProgress);
        } else {
            vfxGlyph(image, VFX_RETICLE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_CROSSHAIR, 6), phase(tick, 5));
        }
        // クロスヘア下方の待機ドック演出（回転魔法陣・逆回転スパークル・メダリオン台座）
        if (elapsed >= 3) {
            vfxGlyph(image, VFX_HALO, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 1), phase(tick, 5));
            vfxGlyph(image, VFX_SPARKLES, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 2), phase(tick, 7));
        }
        if (elapsed >= 2 && elapsed <= FLIGHT_TICKS) {
            int popProgress = (int) Math.clamp((elapsed - 2) * 255 / (FLIGHT_TICKS - 2), 0, 255);
            vfxGlyph(image, VFX_MEDALLION, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 3), popProgress);
        } else if (elapsed > FLIGHT_TICKS) {
            vfxGlyph(image, VFX_MEDALLION, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 4), phase(tick, 4));
        }
        // スキルアイコン本体：リング枠から弧を描いて残像付きで待機ドックへ飛行し、到着後は呼吸待機
        int iconGlyph = VFX_SKILL_ICON_BASE + sprite(slot);
        if (elapsed <= FLIGHT_TICKS) {
            int p = (int) Math.clamp(elapsed * 255 / FLIGHT_TICKS, 0, 255);
            if (elapsed >= 1) {
                vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(2, count, confirmed), Math.max(0, p - 70));
                vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(1, count, confirmed), Math.max(0, p - 35));
            }
            vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(0, count, confirmed), p);
        } else {
            vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(3, count, confirmed), phase(tick, 4));
        }
        // ドック到着時のロックイン衝撃波＆スターバースト
        if (elapsed >= FLIGHT_TICKS && elapsed <= FLIGHT_TICKS + 5) {
            int lockBurst = (int) Math.clamp((elapsed - FLIGHT_TICKS) * 51 + 15, 0, 255);
            vfxGlyph(image, VFX_SHOCKWAVE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 0), lockBurst);
            vfxGlyph(image, VFX_STARBURST, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 8), lockBurst);
        }
    }

    private static int encodeSlot(int highBits, int count, int slot) {
        int clampedCount = Math.clamp(count, 1, ActionRing.SLOT_COUNT);
        int clampedSlot = Math.clamp(slot, 0, clampedCount - 1);
        return ((highBits & 3) << 6) | (((clampedCount - 1) & 7) << 3) | (clampedSlot & 7);
    }

    private static int encodeAnchor(int anchor, int style) {
        return ((anchor & 7) << 5) | (style & 31);
    }

    private static int phase(long tick, int speed) {
        return (int) Math.floorMod(tick * speed, 256);
    }

    private static void vfxGlyph(TextComponent.Builder image, int codePoint, int red, int green, int blue) {
        image.append(Component.text(Character.toString(codePoint))
                .font(VFX_FONT)
                .color(TextColor.color(red, green, blue))
                .shadowColor(ShadowColor.none()));
        image.append(Component.text(VFX_REWIND)
                .font(VFX_FONT)
                .color(NamedTextColor.WHITE)
                .shadowColor(ShadowColor.none()));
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
        if (confirmed) {
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_LMB, NamedTextColor.WHITE))
                        .append(Component.text(" 左クリックで発動", PROMPT_MINT));
            } else {
                label.append(Component.text("  攻撃で発動", NamedTextColor.GREEN));
            }
        } else if (slot.remainingTicks() > 0) {
            String seconds = ActionRing.cooldownCount(slot.remainingTicks()) + "秒";
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_COOLDOWN, NamedTextColor.WHITE))
                        .append(Component.text(" " + seconds, NamedTextColor.GOLD));
            } else {
                label.append(Component.text("  " + seconds, NamedTextColor.GOLD));
            }
        } else if (!slot.available()) {
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_BLOCKED, NamedTextColor.WHITE))
                        .append(Component.text(" 使用不可", NamedTextColor.RED));
            } else {
                label.append(Component.text("  使用不可", NamedTextColor.RED));
            }
        }
        return label.mapChildrenDeep(child -> child.hasDecoration(TextDecoration.BOLD)
                ? child.decoration(TextDecoration.BOLD, false) : child).build();
    }

    private static void glyph(TextComponent.Builder image, int code, TextColor color, boolean overlay) {
        String glyph = Character.toString(code);
        image.append(Component.text(overlay ? REWIND + glyph : glyph).color(color));
    }
}
