package dev.astralrecord.dev2.shared.gui;

import static org.junit.Assert.assertEquals;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class GuiSoundTest {
    @Test
    public void sendsExactlyOnePrivateSoundAndFallsBackForUnappliedAndBedrock() {
        MinecraftServer.init();
        var javaSounds = new ArrayList<SoundEffectPacket>();
        var bedrockSounds = new ArrayList<SoundEffectPacket>();
        var java = player("JavaGuiSound", javaSounds);
        var bedrock = player(".BedrockGuiSound", bedrockSounds);
        GuiSound.OPEN.play(java);
        assertEquals(List.of("minecraft:block.chest.open"), keys(javaSounds));
        assertEquals(1.28f, javaSounds.getFirst().pitch(), 0f);
        assertEquals(Sound.Source.PLAYER, javaSounds.getFirst().source());
        assertEquals(List.of(), keys(bedrockSounds));

        GuiSound.applied(java, true);
        GuiSound.SELECT.play(java);
        assertEquals(List.of("minecraft:block.chest.open", "astralrecord:gui.select"), keys(javaSounds));
        assertEquals(1f, javaSounds.getLast().pitch(), 0f);
        GuiSound.applied(java, false);
        GuiSound.DENY.play(java);
        assertEquals("minecraft:block.note_block.bass", keys(javaSounds).getLast());

        GuiSound.applied(bedrock, true);
        GuiSound.TOGGLE.play(bedrock);
        assertEquals(List.of("minecraft:block.lever.click"), keys(bedrockSounds));
        assertEquals(3, javaSounds.size());
    }

    @Test public void confirmationsUsePackOnlyForJavaWithTheCorrectFallback() {
        MinecraftServer.init();
        var packets = new ArrayList<SoundEffectPacket>();
        var java = player("JavaConfirmSound", packets);
        GuiSound.CONFIRM.play(java);
        GuiSound.applied(java, true);
        GuiSound.CONFIRM.play(java);
        var bedrock = player(".BedrockConfirm", packets);
        GuiSound.applied(bedrock, true);
        GuiSound.CONFIRM.play(bedrock);
        assertEquals(List.of("minecraft:block.note_block.pling", "astralrecord:gui.confirm",
                "minecraft:block.note_block.pling"), keys(packets));
        assertEquals(1.35f, packets.getFirst().pitch(), 0f);
    }

    @Test public void marketPurchaseUsesPackCueOnceOrKeepsBothVanillaCues() {
        MinecraftServer.init();
        var packets = new ArrayList<SoundEffectPacket>();
        var java = player("JavaPurchase", packets);
        GuiSound.PURCHASE.play(java);
        assertEquals(List.of("minecraft:entity.villager.trade", "minecraft:block.note_block.chime"), keys(packets));
        packets.clear();
        GuiSound.applied(java, true);
        GuiSound.PURCHASE.play(java);
        assertEquals(List.of("astralrecord:gui.purchase"), keys(packets));
        packets.clear();
        var bedrock = player(".BedrockPurchase", packets);
        GuiSound.applied(bedrock, true);
        GuiSound.PURCHASE.play(bedrock);
        assertEquals(List.of("minecraft:entity.villager.trade", "minecraft:block.note_block.chime"), keys(packets));
    }

    @Test public void paperEquipmentCuesStayVanillaWithAnAudioPack() {
        MinecraftServer.init();
        var packets = new ArrayList<SoundEffectPacket>();
        var java = player("GearAudio", packets);
        GuiSound.applied(java, true);
        GuiSound.EQUIP.play(java);
        GuiSound.UNEQUIP.play(java);
        assertEquals(List.of("minecraft:item.armor.equip_generic", "minecraft:item.armor.equip_leather"), keys(packets));
        assertEquals(.9f, packets.getLast().pitch(), 0f);
    }

    private static List<String> keys(List<SoundEffectPacket> packets) {
        return packets.stream().map(packet -> packet.soundEvent().key().asString()).toList();
    }

    private static Player player(String name, List<SoundEffectPacket> packets) {
        return new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) packets.add(sound);
            }
            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        }, new GameProfile(UUID.randomUUID(), name));
    }
}
