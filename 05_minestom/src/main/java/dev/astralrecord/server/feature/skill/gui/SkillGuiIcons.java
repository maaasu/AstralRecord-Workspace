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
        String glyph = ActionRingIcons.tooltipGlyph(id);
        var icon = Component.text(glyph == null ? "\uE600" : glyph, NamedTextColor.WHITE);
        if (presentation == Tooltip.JAVA) {
            icon = icon.font(Key.key(glyph == null ? "astralrecord:tooltip_icons" : "astralrecord:skill_tooltip"));
            item = item.with(DataComponents.TOOLTIP_STYLE, "astralrecord:shared_item");
        }
        return item.withCustomName(noItalic(Component.empty().append(icon).append(Component.space()).append(name)));
    }

    static Component noItalic(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
