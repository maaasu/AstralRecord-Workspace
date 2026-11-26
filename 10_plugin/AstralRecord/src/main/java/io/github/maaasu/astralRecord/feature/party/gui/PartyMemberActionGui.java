package io.github.maaasu.astralRecord.feature.party.gui;

import io.github.maaasu.astralRecord.feature.account.service.AccountDisplayNameFormatter;
import io.github.maaasu.astralRecord.feature.menu.view.screen.BaseMenuScreenView;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutGuiHolder;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * パーティーメンバーに対するリーダー操作 GUI です。
 */
public final class PartyMemberActionGui extends BaseMenuScreenView {
    public static final int HEAD_SLOT = 4;
    public static final int PROMOTE_SLOT = 11;
    public static final int KICK_SLOT = 15;
    public static final int BACK_TO_PARTY_SLOT = 22;
    public static final int SIZE = 27;

    public void open(@NotNull org.bukkit.entity.Player viewer, @NotNull UUID targetId) {
        Inventory inventory = Bukkit.createInventory(
            new Holder(targetId),
            SIZE,
            Component.text("パーティーメンバー操作", NamedTextColor.RED)
        );
        render(inventory, targetId);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(viewer, inventory);
    }

    /**
     * 論理ページまたは表示中の上段がパーティーメンバー操作画面かを判定します。
     * @param inventory 判定対象。未指定の場合は null
     * @return パーティーメンバー操作画面の場合は true
     */
    public boolean isInventory(@Nullable Inventory inventory) {
        return inventory != null && BedrockMenuInventory.holder(inventory) instanceof Holder;
    }

    /**
     * パーティーメンバー操作画面の操作対象を返します。
     * @param inventory 論理ページまたは表示中の上段
     * @return 操作対象のプレイヤー ID。対象外の画面では null
     */
    public @Nullable UUID getTargetId(@Nullable Inventory inventory) {
        if (inventory != null && BedrockMenuInventory.holder(inventory) instanceof Holder holder) {
            return holder.targetId();
        }
        return null;
    }

    private void render(@NotNull Inventory inventory, @NotNull UUID targetId) {
        fill(inventory);
        inventory.setItem(HEAD_SLOT, playerHead(targetId));
        inventory.setItem(PROMOTE_SLOT, createItem(
            Material.GOLDEN_HELMET,
            Component.text("リーダー委譲", NamedTextColor.GOLD, TextDecoration.BOLD),
            List.of(Component.text("対象プレイヤーをパーティーリーダーに変更します", NamedTextColor.GRAY))
        ));
        inventory.setItem(KICK_SLOT, createItem(
            Material.BARRIER,
            Component.text("キック", NamedTextColor.RED, TextDecoration.BOLD),
            List.of(Component.text("対象プレイヤーをパーティーから外します", NamedTextColor.GRAY))
        ));
        inventory.setItem(BACK_TO_PARTY_SLOT, backItem());
    }

    @Override
    protected void fill(@NotNull Inventory inventory) {
        ItemStack border = createItem(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
        ItemStack panel = createItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int slot = 0; slot < SIZE; slot++) {
            boolean isBorder = slot < 9 || slot >= 18 || slot % 9 == 0 || slot % 9 == 8;
            inventory.setItem(slot, isBorder ? border : panel);
        }
    }

    private @NotNull ItemStack playerHead(@NotNull UUID targetId) {
        ItemStack itemStack = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta instanceof SkullMeta skullMeta) {
            OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(targetId);
            skullMeta.setOwningPlayer(offlinePlayer);
            Component displayName = playerNameComponent(targetId)
                .decoration(TextDecoration.BOLD, true)
                .decoration(TextDecoration.ITALIC, false);
            skullMeta.displayName(displayName);
            skullMeta.lore(List.of(Component.text("操作対象のメンバーです", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            skullMeta.addItemFlags(ItemFlag.values());
            itemStack.setItemMeta(skullMeta);
        }
        return itemStack;
    }

    private @NotNull Component playerNameComponent(@NotNull UUID targetId) {
        Player player = Bukkit.getPlayer(targetId);
        if (player != null) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer != null) {
                return AccountDisplayNameFormatter.toComponent(astPlayer.getAccount())
                    .colorIfAbsent(NamedTextColor.WHITE);
            }
        }
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(targetId);
        String displayName = offlinePlayer.getName() == null ? targetId.toString() : offlinePlayer.getName();
        return Component.text(displayName, NamedTextColor.WHITE);
    }

    private record Holder(@NotNull UUID targetId) implements HotbarShortcutGuiHolder, BedrockMenuInventory.Page {
        @Override
        public @NotNull GuiNavigationDestination getNavigationDestination() {
            return new GuiNavigationDestination(Material.PLAYER_HEAD, "パーティーメンバー操作");
        }

        @Override
        public int getBackSlot() {
            return BACK_TO_PARTY_SLOT;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return Bukkit.createInventory(this, SIZE);
        }
    }
}
