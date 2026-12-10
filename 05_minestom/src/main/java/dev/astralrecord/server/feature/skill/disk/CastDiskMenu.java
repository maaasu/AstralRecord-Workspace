package dev.astralrecord.server.feature.skill.disk;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 上段に12のアクティブ枠、下段に9つの武器ホットバー枠を表示する。 */
public final class CastDiskMenu {
    private static final int WEAPON_START = 18;

    private CastDiskMenu() {}

    public static ActionMenu open(Player player, CastDiskSettings settings, int unlockedActionSlots,
                                  IntFunction<ItemStack> actionIcon, Consumer<CastDiskSettings> save) {
        if (unlockedActionSlots < 0 || unlockedActionSlots > CastDiskSettings.ACTION_SLOTS) {
            throw new IllegalArgumentException("解放済みアクティブ枠数が不正です");
        }
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("スキルキャストディスク設定", NamedTextColor.AQUA));
        var border = ActionMenu.control(InventoryMenusPaperArt.icon("panel", ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .withCustomName(Component.space())));
        for (int cell = CastDiskSettings.ACTION_SLOTS; cell < WEAPON_START; cell++) menu.setItemStack(cell, border);
        for (int slot = 0; slot < CastDiskSettings.ACTION_SLOTS; slot++) {
            int index = slot;
            String label = "アクション枠 " + (slot + 1);
            if (slot >= unlockedActionSlots) {
                menu.button(slot, ActionMenu.control(InventoryMenusPaperArt.icon("unset",
                        button(ItemStack.of(Material.GRAY_DYE),
                                Component.text(label + "（未解放）"), "現在は使用できません", NamedTextColor.GRAY))),
                        () -> GuiSound.DENY.play(player));
                continue;
            }
            ItemStack icon = iconOrEmpty(actionIcon.apply(slot));
            boolean selected = settings.actionSlotIndex() == slot;
            ItemStack labeled = SkillGuiIcons.prependSlotLabel(icon, Component.text(label + ": ", NamedTextColor.WHITE));
            menu.button(slot, option(labeled, labeled.get(DataComponents.CUSTOM_NAME, Component.text(label + ": 未設定")), selected),
                    () -> {
                        (selected ? GuiSound.SELECT : GuiSound.TOGGLE).play(player);
                        save.accept(new CastDiskSettings(index, settings.weaponHotbarSlot()));
                    });
        }
        menu.setItemStack(13, ActionMenu.control(InventoryMenusPaperArt.icon("settings",
                ItemStack.of(Material.COMPARATOR)
                        .withCustomName(Component.text("設定内容", NamedTextColor.WHITE))
                        .withLore(Component.text("スキル枠: " + number(settings.actionSlotIndex()), NamedTextColor.YELLOW),
                                Component.text("武器枠: " + number(settings.weaponHotbarSlot()), NamedTextColor.YELLOW),
                                Component.text("上段でスキル枠、下段で武器枠を選択", NamedTextColor.GRAY)))));
        for (int slot = 0; slot < CastDiskSettings.WEAPON_SLOTS; slot++) {
            int index = slot;
            ItemStack icon = iconOrEmpty(player.getInventory().getItemStack(slot)).without(DataComponents.LORE);
            Component title = Component.text("武器ホットバー " + (slot + 1));
            boolean selectedWeapon = settings.weaponHotbarSlot() == slot;
            menu.button(WEAPON_START + slot, option(icon, title, selectedWeapon),
                    () -> {
                        (selectedWeapon ? GuiSound.SELECT : GuiSound.TOGGLE).play(player);
                        save.accept(new CastDiskSettings(settings.actionSlotIndex(), index));
                    });
        }
        boolean reopening = player.getOpenInventory() instanceof ActionMenu existing
                && BedrockInventoryBridge.logical(existing).getTitle().equals(menu.getTitle());
        var opened = BedrockInventoryBridge.open(player, menu);
        if (opened != null && !reopening) GuiSound.OPEN.play(player);
        return opened;
    }

    private static ItemStack iconOrEmpty(ItemStack icon) {
        return icon == null || icon.isAir()
                ? InventoryMenusPaperArt.icon("skill_unavailable", ItemStack.of(Material.BARRIER))
                : icon.withAmount(1);
    }

    private static ItemStack option(ItemStack icon, Component title, boolean selected) {
        return button(icon, title, selected ? "選択中" : "クリックして設定",
                selected ? NamedTextColor.GREEN : NamedTextColor.YELLOW);
    }

    private static ItemStack button(ItemStack icon, Component title, String hint, NamedTextColor color) {
        var lore = new ArrayList<>(icon.get(DataComponents.LORE, List.of()));
        lore.add(Component.text(hint, color).decoration(TextDecoration.ITALIC, false));
        return icon.withCustomName(title.decoration(TextDecoration.ITALIC, false))
                .withLore(lore);
    }

    private static String number(int index) {
        return index < 0 ? "未設定" : Integer.toString(index + 1);
    }
}
