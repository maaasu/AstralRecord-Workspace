package dev.astralrecord.server.shared.gui;

import dev.astralrecord.server.feature.account.character.CharacterState;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.item.ItemDropEvent;
import net.minestom.server.event.item.PickupItemEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerSwapItemEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;

/** APIから復元した装備とホットバーを、所持品の保存機能が扱うまでは読み取り専用にする。 */
public final class DisplayedItems {
    private DisplayedItems() {}

    public static void register(GlobalEventHandler events, Predicate<Player> hasCharacter) {
        events.addListener(InventoryPreClickEvent.class, event -> {
            if (!(event.getPlayer().getOpenInventory() instanceof ActionMenu) && hasCharacter.test(event.getPlayer())) {
                // ホットバーの数字キー、ドラッグ、ダブルクリックもここで抑止する。
                event.setCancelled(true);
            }
        });
        events.addListener(ItemDropEvent.class, event -> {
            if (CharacterState.isProjected(event.getItemStack())) event.setCancelled(true);
        });
        events.addListener(PickupItemEvent.class, event -> {
            if (CharacterState.isProjected(event.getItemStack())) event.setCancelled(true);
        });
        events.addListener(PlayerSwapItemEvent.class, event -> {
            if (CharacterState.isProjected(event.getMainHandItem()) || CharacterState.isProjected(event.getOffHandItem())) {
                event.setCancelled(true);
            }
        });
        // 地図などの独自操作が判定を終えた後、投影アイテムのバニラ使用を抑止する。
        var protection = EventNode.all("projected-item-use-protection").setPriority(Integer.MAX_VALUE);
        protection.addListener(PlayerUseItemEvent.class, event -> {
            if (CharacterState.isProjected(event.getItemStack())) event.setCancelled(true);
        });
        events.addChild(protection);
        events.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (CharacterState.isProjected(event.getPlayer().getItemInHand(event.getHand()))) event.setCancelled(true);
        });
    }
}
