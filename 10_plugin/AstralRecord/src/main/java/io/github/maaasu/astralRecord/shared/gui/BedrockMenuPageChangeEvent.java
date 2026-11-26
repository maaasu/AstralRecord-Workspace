package io.github.maaasu.astralRecord.shared.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;

/**
 * 統合版メニューの実表示枠を維持したまま論理ページを切り替えた直後の同期イベントです。
 */
public final class BedrockMenuPageChangeEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final Inventory inventory;
    private final Inventory previousPage;

    /**
     * 論理ページの切替イベントを生成します。
     *
     * @param player 切替対象のプレイヤー
     * @param inventory 新しい論理ページを描画済みの実表示枠
     * @param previousPage 切替前の表示内容を保存済みの論理ページ
     */
    BedrockMenuPageChangeEvent(@NotNull Player player, @NotNull Inventory inventory, @NotNull Inventory previousPage) {
        this.player = player;
        this.inventory = inventory;
        this.previousPage = previousPage;
    }

    /** @return ページを切り替えたプレイヤー */
    public @NotNull Player getPlayer() {
        return player;
    }

    /** @return 新しい論理ページを表示中のチェストの上段 */
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    /** @return 切替前の表示内容を保存済みの論理ページ */
    public @NotNull Inventory getPreviousPage() {
        return previousPage;
    }

    /** @return このイベントの handler 一覧 */
    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    /** @return Bukkit のイベント登録に使う handler 一覧 */
    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }
}
