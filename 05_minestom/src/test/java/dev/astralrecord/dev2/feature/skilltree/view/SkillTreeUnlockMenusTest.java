package dev.astralrecord.dev2.feature.skilltree.view;

import static org.junit.Assert.*;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.Test;

public class SkillTreeUnlockMenusTest {
    @Test public void statusAndCpSelectionKeepMasterLabelsAndInsufficientChoices() {
        MinecraftServer.init();
        var options = new SkillTreeViewEvaluation.UnlockOptions("14", null, 3, true, true,
                List.of(new SkillTreeViewEvaluation.ClassOption("adventurer", 3, true),
                        new SkillTreeViewEvaluation.ClassOption("mage", 1, false)),
                List.of(new SkillTreeViewEvaluation.StatusOption("strength", "IRON_SWORD", "筋力 +2"),
                        new SkillTreeViewEvaluation.StatusOption("intelligence", "BOOK", "知力 +2")));
        var cp = SkillTreeUnlockMenus.chooseClass(options, Component::text, ignored -> {});
        assertEquals(Material.EXPERIENCE_BOTTLE, cp.getItemStack(0).material());
        assertEquals(Material.GLASS_BOTTLE, cp.getItemStack(1).material());
        var status = SkillTreeUnlockMenus.chooseStatus(options, ignored -> 5d, ignored -> {}, () -> {});
        assertEquals(Material.IRON_SWORD, status.getItemStack(0).material());
        assertEquals(Material.BOOK, status.getItemStack(1).material());
        assertEquals(Material.RED_CONCRETE, status.getItemStack(8).material());
        assertEquals("筋力 +2", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(status.getItemStack(0).get(DataComponents.CUSTOM_NAME)));
    }

    @Test public void bedrockClassAndStatusUseTheSamePhysicalInventory() {
        MinecraftServer.init();
        var sounds = new ArrayList<String>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket cue)
                    sounds.add(cue.soundEvent().key().asString());
            }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(new UUID(0, 987), ".TreeTest"));
        connection.setPlayer(player);
        var overlay = new SkillTreeViewEvaluation.UnlockOptions("14", null, 3, true, true,
                List.of(new SkillTreeViewEvaluation.ClassOption("adventurer", 3, true)),
                List.of(new SkillTreeViewEvaluation.StatusOption("strength", "IRON_SWORD", "筋力 +2")));
        var offer = new AstralApi.SkillTreeOffer("generation", 4, overlay);
        var picked = new ArrayList<SkillTreeUnlockInteraction.Chosen>();
        SkillTreeUnlockInteraction.open(player, offer, () -> true, Component::text, ignored -> 5, picked::add);
        var physical = player.getOpenInventory();
        ActionMenu.click(new InventoryPreClickEvent(physical, player, new Click.Left(0)));
        assertSame(physical, player.getOpenInventory());
        assertTrue(picked.isEmpty());
        ActionMenu.click(new InventoryPreClickEvent(physical, player, new Click.Left(0)));
        assertEquals(List.of(new SkillTreeUnlockInteraction.Chosen(offer, "adventurer", "strength")), picked);
        assertEquals(List.of("minecraft:block.chest.open", "minecraft:block.note_block.pling",
                "minecraft:block.chest.open", "minecraft:block.note_block.pling"), sounds);
        assertFalse(sounds.contains("minecraft:block.enchantment_table.use"));
        player.closeInventory();
    }

    @Test public void classChoiceThenStatusFollowsTheSamePlayerWindowAndRejectsStaleInput() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        UUID id = new UUID(123, 123);
        var player = new Player(connection, new GameProfile(id, "TreeTest"));
        connection.setPlayer(player);
        var options = new SkillTreeViewEvaluation.UnlockOptions("14", null, 3, true, true,
                List.of(new SkillTreeViewEvaluation.ClassOption("adventurer", 3, true),
                        new SkillTreeViewEvaluation.ClassOption("mage", 1, false)),
                List.of(new SkillTreeViewEvaluation.StatusOption("strength", "IRON_SWORD", "筋力 +2"),
                        new SkillTreeViewEvaluation.StatusOption("intelligence", "BOOK", "知力 +2")));
        var offer = new AstralApi.SkillTreeOffer("generation", 4, options);
        var results = new ArrayList<SkillTreeUnlockInteraction.Chosen>();
        var current = new AtomicBoolean(true);
        SkillTreeUnlockInteraction.open(player, offer, current::get, Component::text, ignored -> 5, results::add);
        var cp = player.getOpenInventory();
        ActionMenu.click(new InventoryPreClickEvent(cp, player, new Click.Left(1)));
        assertSame(cp, player.getOpenInventory());
        ActionMenu.click(new InventoryPreClickEvent(cp, player, new Click.Left(0)));
        var status = player.getOpenInventory();
        assertNotSame(cp, status);
        ActionMenu.click(new InventoryPreClickEvent(cp, player, new Click.Left(0)));
        assertTrue(results.isEmpty());
        ActionMenu.click(new InventoryPreClickEvent(status, player, new Click.Left(1)));
        assertEquals(List.of(new SkillTreeUnlockInteraction.Chosen(offer, "adventurer", "intelligence")), results);
        current.set(false);
        ActionMenu.click(new InventoryPreClickEvent(status, player, new Click.Left(0)));
        assertEquals(1, results.size());
        player.closeInventory();
    }
}
