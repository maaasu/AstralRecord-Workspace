package dev.astralrecord.server.feature.skill.gui;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.input.ActionRingIcons;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** スキルの表示用コピーに、習得と発動条件の状態を反映する。 */
public final class SkillGuiIcons {
    public enum Tooltip { NONE, JAVA, BEDROCK }

    private static final String TOOLTIP_STYLE_ID = "astralrecord:shared_item";

    private SkillGuiIcons() {}

    public static ItemStack skill(String id, ItemStack fallback, boolean learned, Component reason, boolean pack) {
        var name = fallback.get(DataComponents.CUSTOM_NAME, Component.text(id));
        var lore = new ArrayList<>(fallback.get(DataComponents.LORE, List.of()));
        ItemStack result;
        if (!learned) {
            lore.addFirst(Component.text("未習得", NamedTextColor.GRAY));
            result = ItemStack.of(Material.BOOK);
        } else if (reason != null) {
            lore.addFirst(reason.colorIfAbsent(NamedTextColor.RED));
            result = InventoryMenusPaperArt.icon("skill_unavailable", ItemStack.of(Material.BARRIER));
        } else {
            result = pack ? ActionRingIcons.apply(fallback, id) : fallback;
        }
        return ItemAppearance.hideVanillaTooltip(result.withCustomName(noItalic(name)).withLore(lore.stream()
                .map(SkillGuiIcons::noItalic).toList()));
    }

    public static ItemStack normalAttack(Material fallback, boolean pack) {
        var item = ItemStack.of(fallback).withCustomName(Component.text("武器通常攻撃", NamedTextColor.WHITE));
        return pack ? ActionRingIcons.apply(item, SkillLoadout.NORMAL_ATTACK) : item;
    }

    public static ItemStack tooltip(ItemStack item, String id, Tooltip presentation) {
        if (presentation == Tooltip.NONE) return item;
        var name = item.get(DataComponents.CUSTOM_NAME);
        if (name == null) return item;
        return applyTooltipName(item, id, name, presentation);
    }

    /**
     * 既にツールチップ字形が付いている可能性がある名前に対して、字形を必ず先頭に保ったまま接頭辞を差し込む。
     */
    public static ItemStack prependSlotLabel(ItemStack item, Component prefix) {
        var current = item.get(DataComponents.CUSTOM_NAME);
        if (current == null) return item.withCustomName(noItalic(prefix));
        // tooltip() は Component.empty().append(glyph).append(space).append(name) の3子要素で構成される。
        var children = current.children();
        if (children.size() == 3 && children.get(1).equals(Component.space())) {
            Component glyph = children.get(0);
            Component body = children.get(2);
            Component rebuilt = Component.empty().append(glyph).append(Component.space())
                    .append(prefix).append(body);
            return item.withCustomName(noItalic(rebuilt));
        }
        return item.withCustomName(noItalic(Component.empty().append(prefix).append(current)));
    }

    /** 枠ロックなどでベース素材を差し替える際も TOOLTIP_STYLE を失わないように引き継ぐ。 */
    public static ItemStack copyTooltipStyle(ItemStack source, ItemStack target) {
        String style = source.get(DataComponents.TOOLTIP_STYLE);
        return style == null ? target : target.with(DataComponents.TOOLTIP_STYLE, style);
    }

    private static ItemStack applyTooltipName(ItemStack item, String id, Component name, Tooltip presentation) {
        String glyph = ActionRingIcons.tooltipGlyph(id);
        var icon = Component.text(glyph == null ? "\uE600" : glyph, NamedTextColor.WHITE);
        if (presentation == Tooltip.JAVA) {
            icon = icon.font(Key.key(glyph == null ? "astralrecord:tooltip_icons" : "astralrecord:skill_tooltip"));
            item = item.with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE_ID);
        }
        return item.withCustomName(noItalic(Component.empty().append(icon).append(Component.space()).append(name)));
    }

    static Component noItalic(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
