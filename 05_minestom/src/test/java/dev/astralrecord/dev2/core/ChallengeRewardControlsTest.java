package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.junit.Test;

public class ChallengeRewardControlsTest {
    @Test public void rewardTextKeepsExistingLoreAndExplainsQuantitySeparately() throws Exception {
        try (var fixture = new dev.astralrecord.dev2.feature.challenge.DungeonRunFixture()) {
            var messages = MessageCatalog.load(Path.of(""), "");
            var plain = PlainTextComponentSerializer.plainText();
            var original = Component.text("既存の素材説明");
            var item = ItemStack.of(Material.PAPER).withLore(List.of(original));
            var displayed = ChallengeRewards.withRewardInstructions(item, messages, "ja", 128);
            assertEquals(List.of("既存の素材説明", "", "数量: 128", "クリックで受け取る"),
                    displayed.get(DataComponents.LORE).stream().map(plain::serialize).toList());
            assertEquals(List.of(original), item.get(DataComponents.LORE));
            assertEquals("ミズガルズ - ダンジョン報酬",
                    plain.serialize(ChallengeRewards.rewardTitle(messages, "ja", "&aミズガルズ")));
        }
    }

    @Test public void controlsUsePaperIconsAndKeepOnlyAvailableActions() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var plain = PlainTextComponentSerializer.plainText();
        var pages = new ArrayList<Integer>();
        var claims = new AtomicInteger();
        try (var fixture = new dev.astralrecord.dev2.feature.challenge.DungeonRunFixture()) {
            var player = fixture.join("reward", UUID.randomUUID());
            var menu = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("ダンジョン報酬"));
            ChallengeRewards.addControls(menu, messages, "ja", 0, 2, pages::add, claims::incrementAndGet,
                    player::closeInventory);
            assertEquals(Material.PLAYER_HEAD, menu.getItemStack(45).material());
            assertEquals(Material.PLAYER_HEAD, menu.getItemStack(53).material());
            assertNotNull(menu.getItemStack(45).get(DataComponents.PROFILE));
            assertNotNull(menu.getItemStack(53).get(DataComponents.PROFILE));
            assertNotEquals(menu.getItemStack(45).get(DataComponents.CUSTOM_MODEL_DATA),
                    menu.getItemStack(53).get(DataComponents.CUSTOM_MODEL_DATA));
            assertEquals(Material.HOPPER, menu.getItemStack(49).material());
            assertTrue(plain.serialize(menu.getItemStack(49).get(DataComponents.LORE).getFirst())
                    .contains("全報酬を収納できる場合だけ"));
            player.openInventory(menu);
            ActionMenu.click(new InventoryPreClickEvent(menu, player, new Click.Left(45)));
            ActionMenu.click(new InventoryPreClickEvent(menu, player, new Click.Left(53)));
            ActionMenu.click(new InventoryPreClickEvent(menu, player, new Click.Left(49)));
            assertEquals(List.of(1), pages);
            assertEquals(1, claims.get());
            ActionMenu.click(new InventoryPreClickEvent(menu, player, new Click.Left(50)));
            assertNull(player.getOpenInventory());
        }
    }
}
