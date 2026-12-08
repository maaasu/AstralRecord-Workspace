package dev.astralrecord.dev2.feature.skilltree.view;

import com.google.gson.JsonArray;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SkillTreeRelockInteractionTest {
    @Test public void correctPriceAndSingleConfirmationForJavaAndBedrock() {
        MinecraftServer.init();
        for (String name : List.of("RelockJava", ".RelockBedrock")) {
            var player = player(name);
            var chosen = new ArrayList<SkillTreeRelockInteraction.Confirmed>();
            var draft = draft();
            var logical = SkillTreeRelockInteraction.open(player, draft, Component.text("筋力"), () -> true, chosen::add);
            assertNotNull(logical);
            var physical = player.getOpenInventory();
            assertSame(logical, BedrockInventoryBridge.page(physical));
            var plain = PlainTextComponentSerializer.plainText();
            assertEquals("ノード解除プレビュー", plain.serialize(logical.getTitle()));
            assertEquals("プレビューを確定", plain.serialize(logical.getItemStack(11).get(DataComponents.CUSTOM_NAME)));
            assertEquals(List.of("解除に必要なゴールド: 135", "プレビューでは消費・解除されません", "筋力"),
                    logical.getItemStack(11).get(DataComponents.LORE).stream().map(plain::serialize).toList());
            assertTrue(logical.getItemStack(13).get(DataComponents.LORE).stream().map(plain::serialize)
                    .anyMatch(line -> line.contains("保存されません")));
            click(player, physical, 13);
            assertEquals(Material.LIME_DYE, physical.getItemStack(13).material());
            assertSame(physical, player.getOpenInventory());
            assertTrue(chosen.isEmpty());
            click(player, physical, 11);
            assertNull(player.getOpenInventory());
            click(player, physical, 11);
            assertEquals(List.of(new SkillTreeRelockInteraction.Confirmed(draft, true)), chosen);
        }
    }

    @Test public void cancellationAndLostVisitNeverReachConfirmation() {
        MinecraftServer.init();
        var player = player("RelockVisit");
        var chosen = new ArrayList<SkillTreeRelockInteraction.Confirmed>();
        var current = new AtomicBoolean(true);
        SkillTreeRelockInteraction.open(player, draft(), Component.text("体力"), current::get, chosen::add);
        click(player, player.getOpenInventory(), 15);
        assertNull(player.getOpenInventory());
        assertTrue(chosen.isEmpty());
        SkillTreeRelockInteraction.open(player, draft(), Component.text("体力"), current::get, chosen::add);
        current.set(false);
        click(player, player.getOpenInventory(), 11);
        assertTrue(chosen.isEmpty());
    }

    private static SkillTreeViewEvaluation.RelockDraft draft() {
        return new SkillTreeViewEvaluation.RelockDraft(UUID.randomUUID(), "master-test", "node-1", 2, 135, new JsonArray());
    }

    private static void click(Player player, AbstractInventory view, int slot) {
        ActionMenu.click(new InventoryPreClickEvent(view, player, new Click.Left(slot)));
    }

    private static Player player(String name) {
        return new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), name));
    }
}
