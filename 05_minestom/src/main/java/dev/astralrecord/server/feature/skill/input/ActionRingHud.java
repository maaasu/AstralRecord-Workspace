package dev.astralrecord.server.feature.skill.input;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.hud.HudOpacity;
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
    private static final TextColor DIMMED = HudOpacity.DIMMED_DEFAULT;
    private static final TextColor PROMPT_MINT = TextColor.color(0x88ffaa);
    private static final int TITLE_HEARTBEAT = 16;
    private static final int CONFIRM_ANIM_TICKS = 9;
    private static final int CONFIRM_IDLE_SWITCH_TICK = CONFIRM_ANIM_TICKS + 2;

    // action_ring_vfx.json のスプライト符号
    private static final int VFX_HALO = 0xE200;
    private static final int VFX_STARBURST = 0xE201;
    private static final int VFX_SHOCKWAVE = 0xE202;
    private static final int VFX_MEDALLION = 0xE203;
    private static final int VFX_RETICLE = 0xE204;
    private static final int VFX_SPARKLES = 0xE205;
    private static final int VFX_SELECTION_AURA = 0xE206;
    private static final int VFX_RING_SHIMMER = 0xE207;
    private static final int VFX_RING_RETRACT = 0xE208;
    private static final int VFX_SKILL_ICON_BASE = 0xE800;

    private static final Component VFX_REWIND_COMPONENT = Component.text(VFX_REWIND)
            .font(VFX_FONT)
            .color(NamedTextColor.WHITE)
            .shadowColor(ShadowColor.none());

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
    private final boolean opacityShaderReady;
    private Component lastImage;
    private Component lastDetail;
    private long lastSent;
    private boolean confirmAnimSent;
    private boolean confirmIdleSent;

    ActionRingHud(boolean javaRingLabel) {
        this(javaRingLabel, false, false);
    }

    ActionRingHud(boolean javaRingLabel, boolean vfxEnabled) {
        this(javaRingLabel, vfxEnabled, false);
    }

    ActionRingHud(boolean javaRingLabel, boolean vfxEnabled, boolean opacityShaderReady) {
        labelFont = javaRingLabel ? LABEL_FONT : DEFAULT_FONT;
        this.vfxEnabled = javaRingLabel && vfxEnabled;
        this.opacityShaderReady = opacityShaderReady;
    }

    void render(Player player, List<ActionRing.Slot> slots, int focus, int confirmed,
                long openedTick, long focusTick, long confirmedTick, long tick) {
        int opacity = PlayerSettings.percentage(player, PlayerSettingKey.ACTION_RING_OPACITY);
        if (opacity <= 0) {
            if (lastImage != null) {
                player.sendPacket(new ClearTitlesPacket(true));
                lastImage = null;
                lastDetail = null;
            }
            confirmAnimSent = false;
            confirmIdleSent = false;
            return;
        }
        boolean shaded = opacity < 100 && opacityShaderReady;
        long age = tick - openedTick;
        int count = slots.size();
        String font = count == ActionRing.SLOT_COUNT ? "action_ring_hud" : "action_ring_hud_" + count;
        TextComponent.Builder image = Component.text().font(Key.key("astralrecord", font));
        Component detail = Component.empty();
        if (confirmed >= 0) {
            ActionRing.Slot slot = slots.get(confirmed);
            if (vfxEnabled) {
                long elapsed = Math.max(0, tick - confirmedTick);
                detail = label(slot, true, opacity, shaded);
                // 確定直後のワンショット演出はクライアントの Title fadeIn（Color.a 255段階・実FPS補間）で
                // 1パケットのまま滑らかに再生する。完了前の再送はタイマーをリセットするため完全にスキップする。
                if (confirmAnimSent && !confirmIdleSent && elapsed < CONFIRM_IDLE_SWITCH_TICK) {
                    if (!detail.equals(lastDetail)) {
                        player.sendPacket(new SetTitleSubTitlePacket(detail));
                        lastDetail = detail;
                    }
                    return;
                }
                if (!confirmAnimSent) {
                    renderConfirmedAnimVfx(image, slot, confirmed, count, opacity, shaded);
                    Component display = image.build();
                    player.sendPacket(new SetTitleTimePacket(CONFIRM_ANIM_TICKS, 40, 2));
                    if (!detail.equals(lastDetail)) {
                        player.sendPacket(new SetTitleSubTitlePacket(detail));
                        lastDetail = detail;
                    }
                    player.sendPacket(new SetTitleTextPacket(display));
                    lastImage = display;
                    lastSent = tick;
                    confirmAnimSent = true;
                    confirmIdleSent = false;
                    return;
                }
                // 確定演出完了後は 0px シームレスに定常待機（GameTime 連続回転・呼吸）へ切替。
                renderConfirmedIdleVfx(image, slot, confirmed, count, opacity, shaded);
                Component display = image.build();
                boolean switchingToIdle = !confirmIdleSent;
                boolean detailChanged = !detail.equals(lastDetail);
                if (!switchingToIdle && display.equals(lastImage) && !detailChanged && tick - lastSent < TITLE_HEARTBEAT) {
                    return;
                }
                if (switchingToIdle) {
                    player.sendPacket(new SetTitleTimePacket(0, 22, 2));
                    confirmIdleSent = true;
                }
                if (detailChanged) {
                    player.sendPacket(new SetTitleSubTitlePacket(detail));
                    lastDetail = detail;
                }
                player.sendPacket(new SetTitleTextPacket(display));
                lastImage = display;
                lastSent = tick;
                return;
            } else {
                int frame = (int) Math.clamp(tick - confirmedTick, 0, 7);
                glyph(image, 0xe409 + frame, false, false, opacity, shaded);
                glyph(image, 0xf000 + sprite(slot), false, true, opacity, shaded);
                if (age >= 2) detail = label(slot, true, opacity, shaded);
            }
        } else {
            confirmAnimSent = false;
            confirmIdleSent = false;
            if (vfxEnabled) {
                renderRingBackdropVfx(image, age, opacity, shaded);
            }
            glyph(image, 0xe401 + (int) Math.clamp(age, 0, 7), false, false, opacity, shaded);
            if (age >= 2) {
                if (focus >= 0) {
                    if (vfxEnabled && slots.get(focus).ready()) {
                        renderFocusedSlotVfx(image, focus, count, focusTick, tick, opacity, shaded);
                    }
                    long pulse = tick - focusTick;
                    glyph(image, pulse >= 0 && pulse < 3 ? 0xe4d0 + 3 * focus + (int) pulse : 0xe420 + focus,
                            false, true, opacity, shaded);
                }
                for (int i = 0; i < count; i++) showSlot(image, slots.get(i), i, opacity, shaded);
                int timer = (int) Math.clamp(Math.round(24.0 * (ActionRing.JAVA_SELECTION_TICKS - age)
                        / ActionRing.JAVA_SELECTION_TICKS), 0, 24);
                glyph(image, 0xe450 + timer, false, true, opacity, shaded);
                if (focus >= 0) detail = label(slots.get(focus), false, opacity, shaded);
            }
        }
        Component display = image.build();
        boolean detailChanged = !detail.equals(lastDetail);
        if (display.equals(lastImage) && !detailChanged && tick - lastSent < TITLE_HEARTBEAT) return;
        if (lastImage == null) player.sendPacket(new SetTitleTimePacket(0, 22, 2));
        if (lastImage == null || detailChanged) {
            player.sendPacket(new SetTitleSubTitlePacket(detail));
            lastDetail = detail;
        }
        player.sendPacket(new SetTitleTextPacket(display));
        lastImage = display;
        lastSent = tick;
    }

    void clear(Player player) {
        if (lastImage != null) {
            player.sendPacket(new ClearTitlesPacket(true));
            lastImage = null;
            lastDetail = null;
        }
    }

    private static void renderRingBackdropVfx(TextComponent.Builder image, long age, int opacity, boolean shaded) {
        if (age >= 0 && age <= 6) {
            int progress = (int) Math.clamp(age * 42, 0, 255);
            vfxGlyph(image, VFX_SHOCKWAVE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 0), progress, opacity, shaded);
        }
        if (age >= 2) {
            // 回転・光弧位相はクライアントの GameTime で毎フレーム連続更新されるため、B=0 固定で毎tick再送を防ぐ。
            vfxGlyph(image, VFX_HALO, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 1), 0, opacity, shaded);
            vfxGlyph(image, VFX_RING_SHIMMER, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 7), 0, opacity, shaded);
        }
    }

    private static void renderFocusedSlotVfx(TextComponent.Builder image, int focus, int count,
                                             long focusTick, long tick, int opacity, boolean shaded) {
        vfxGlyph(image, VFX_HALO, MARKER_SLOT_VFX, encodeSlot(0, count, focus), 0, opacity, shaded);
        vfxGlyph(image, VFX_SELECTION_AURA, MARKER_SLOT_VFX, encodeSlot(1, count, focus), 0, opacity, shaded);
        long sinceFocus = tick - focusTick;
        if (sinceFocus >= 0 && sinceFocus <= 3) {
            int progress = (int) Math.clamp(sinceFocus * 70 + 35, 1, 255);
            vfxGlyph(image, VFX_STARBURST, MARKER_SLOT_VFX, encodeSlot(3, count, focus), progress, opacity, shaded);
        }
    }

    /** 確定直後の全演出（リング収束・3残像曲線飛行・照準ロックオン・ドック出現・着地バースト）を1パケットに束ねる。 */
    private static void renderConfirmedAnimVfx(TextComponent.Builder image, ActionRing.Slot slot,
                                               int confirmed, int count, int opacity, boolean shaded) {
        vfxGlyph(image, VFX_RING_RETRACT, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_RING, 9), 0, opacity, shaded);
        vfxGlyph(image, VFX_SHOCKWAVE, MARKER_SLOT_VFX, encodeSlot(2, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, VFX_STARBURST, MARKER_SLOT_VFX, encodeSlot(3, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, VFX_RETICLE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_CROSSHAIR, 5), 0, opacity, shaded);
        vfxGlyph(image, VFX_HALO, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 10), 0, opacity, shaded);
        vfxGlyph(image, VFX_SPARKLES, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 11), 0, opacity, shaded);
        vfxGlyph(image, VFX_MEDALLION, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 3), 0, opacity, shaded);
        int iconGlyph = VFX_SKILL_ICON_BASE + sprite(slot);
        vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(3, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(2, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(1, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, iconGlyph, MARKER_FLIGHT_ICON, encodeSlot(0, count, confirmed), 0, opacity, shaded);
        vfxGlyph(image, VFX_SHOCKWAVE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 12), 0, opacity, shaded);
        vfxGlyph(image, VFX_STARBURST, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 8), 0, opacity, shaded);
    }

    /** 確定飛行完了後の定常待機表示（5クワッドのみ、GameTime 駆動で heartbeat 以外の再送ゼロ）。 */
    private static void renderConfirmedIdleVfx(TextComponent.Builder image, ActionRing.Slot slot,
                                               int confirmed, int count, int opacity, boolean shaded) {
        vfxGlyph(image, VFX_RETICLE, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_CROSSHAIR, 6), 0, opacity, shaded);
        vfxGlyph(image, VFX_HALO, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 1), 0, opacity, shaded);
        vfxGlyph(image, VFX_SPARKLES, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 2), 0, opacity, shaded);
        vfxGlyph(image, VFX_MEDALLION, MARKER_ANCHOR_VFX, encodeAnchor(ANCHOR_DOCK, 4), 0, opacity, shaded);
        vfxGlyph(image, VFX_SKILL_ICON_BASE + sprite(slot), MARKER_FLIGHT_ICON,
                encodeSlot(0, count, confirmed), 1, opacity, shaded);
    }

    private static int encodeSlot(int highBits, int count, int slot) {
        int clampedCount = Math.clamp(count, 1, ActionRing.SLOT_COUNT);
        int clampedSlot = Math.clamp(slot, 0, clampedCount - 1);
        return ((highBits & 3) << 6) | (((clampedCount - 1) & 7) << 3) | (clampedSlot & 7);
    }

    private static int encodeAnchor(int anchor, int style) {
        return ((anchor & 7) << 5) | (style & 31);
    }

    private static void vfxGlyph(TextComponent.Builder image, int codePoint, int marker, int green, int blue,
                                 int opacity, boolean shaded) {
        int red = HudOpacity.vfxRedMarker(marker, opacity, shaded);
        image.append(Component.text(Character.toString(codePoint))
                .font(VFX_FONT)
                .color(TextColor.color(red, green, blue))
                .shadowColor(ShadowColor.none()));
        image.append(VFX_REWIND_COMPONENT);
    }

    private static int sprite(ActionRing.Slot slot) {
        int sprite = ActionRingIcons.sprite(slot.skillId());
        return sprite == 0 ? ActionRingIcons.sprite("__unavailable__") : sprite;
    }

    private static void showSlot(TextComponent.Builder image, ActionRing.Slot slot, int index,
                                 int opacity, boolean shaded) {
        boolean coolingDown = slot.remainingTicks() > 0;
        boolean ready = slot.available() && !coolingDown;
        glyph(image, 0xe800 + 256 * index + sprite(slot), !ready, true, opacity, shaded);
        if (coolingDown) {
            glyph(image, 0xe428 + index, false, true, opacity, shaded);
            int steps = Math.min(10, ActionRing.cooldownCount(slot.remainingTicks()));
            glyph(image, 0xe470 + index * 10 + steps - 1, false, true, opacity, shaded);
        } else if (!ready) {
            glyph(image, 0xe440 + index, false, true, opacity, shaded);
        }
    }

    private Component label(ActionRing.Slot slot, boolean confirmed, int opacity, boolean shaded) {
        var label = Component.text().font(labelFont).color(NamedTextColor.WHITE)
                .decoration(TextDecoration.BOLD, false).append(slot.name());
        if (confirmed) {
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_LMB, NamedTextColor.WHITE).shadowColor(ShadowColor.none()))
                        .append(Component.text(" 左クリックで発動", PROMPT_MINT));
            } else {
                label.append(Component.text("  攻撃で発動", NamedTextColor.GREEN));
            }
        } else if (slot.remainingTicks() > 0) {
            String seconds = ActionRing.cooldownCount(slot.remainingTicks()) + "秒";
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_COOLDOWN, NamedTextColor.WHITE).shadowColor(ShadowColor.none()))
                        .append(Component.text(" " + seconds, NamedTextColor.GOLD));
            } else {
                label.append(Component.text("  " + seconds, NamedTextColor.GOLD));
            }
        } else if (!slot.available()) {
            if (vfxEnabled) {
                label.append(Component.text("  "))
                        .append(Component.text(ICON_BLOCKED, NamedTextColor.WHITE).shadowColor(ShadowColor.none()))
                        .append(Component.text(" 使用不可", NamedTextColor.RED));
            } else {
                label.append(Component.text("  使用不可", NamedTextColor.RED));
            }
        }
        Component built = label.mapChildrenDeep(child -> child.hasDecoration(TextDecoration.BOLD)
                ? child.decoration(TextDecoration.BOLD, false) : child).build();
        return HudOpacity.applySubtitleOpacity(built, opacity, shaded, NamedTextColor.WHITE);
    }

    private static void glyph(TextComponent.Builder image, int code, boolean dimmed, boolean overlay,
                              int opacity, boolean shaded) {
        String glyph = Character.toString(code);
        TextColor color = HudOpacity.bitmapColor(opacity, dimmed, shaded);
        if (shaded) {
            if (overlay) {
                image.append(Component.text(REWIND));
                image.append(Component.text(glyph).color(color).shadowColor(ShadowColor.none()));
            } else {
                image.append(Component.text(glyph).color(color).shadowColor(ShadowColor.none()));
            }
            return;
        }
        image.append(Component.text(overlay ? REWIND + glyph : glyph).color(dimmed ? DIMMED : null));
    }
}
