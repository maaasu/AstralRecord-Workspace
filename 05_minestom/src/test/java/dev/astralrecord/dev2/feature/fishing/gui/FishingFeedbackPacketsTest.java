package dev.astralrecord.dev2.feature.fishing.gui;

import static org.junit.Assert.*;
import dev.astralrecord.dev2.feature.fishing.service.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.*;
import net.minestom.server.network.player.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

/** 標準音/専用音/本人通知のpacket送信検査。クライアントの聴取合格ではない。 */
public final class FishingFeedbackPacketsTest {
    @Rule public final TemporaryFolder temp=new TemporaryFolder();
    private final Map<Player,List<SendablePacket>> packets=new LinkedHashMap<>();
    private final Map<Player,FishingViewCapabilities> modes=new HashMap<>();
    private final List<RuntimeException> errors=new ArrayList<>();
    private Player owner,bedrock,javaNear,far,broken;private InstanceContainer instance;private FishingPresentation visuals;private FishingFeedback feedback;
    private static final Pos AT=new Pos(5,64,5);
    @Before public void setup() throws Exception {
        MinecraftServer.init();instance=MinecraftServer.getInstanceManager().createInstanceContainer();instance.loadChunk(0,0).get(5,TimeUnit.SECONDS);instance.loadChunk(5,0).get(5,TimeUnit.SECONDS);instance.enableAutoChunkLoad(false);
        owner=player("Owner",AT,false);bedrock=player(".Bedrock",AT.add(1,0,0),true);javaNear=player("Java",AT.add(2,0,0),false);far=player("Far",AT.add(80,0,0),false);
        Path root=temp.getRoot().toPath();Files.createDirectories(root.resolve("config/lang"));Files.copy(Path.of("config/lang/fishing-ja.json"),root.resolve("config/lang/fishing-ja.json"));
        visuals=new FishingPresentation(modes::get,(viewer,p)->true,errors::add);feedback=new FishingFeedback(root,p->"ja",visuals);clear();
    }
    private Player player(String name,Pos at,boolean bedrockClient) throws Exception {
        List<SendablePacket> sent=new ArrayList<>();Player[] holder=new Player[1];
        var connection=new PlayerConnection(){public void sendPacket(SendablePacket packet){if(holder[0]==broken)throw new IllegalStateException("fixture audio failed viewer");sent.add(packet);}public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}};
        connection.setServerState(ConnectionState.PLAY);connection.setClientState(ConnectionState.PLAY);
        var player=new Player(connection,new GameProfile(UUID.randomUUID(),name));holder[0]=player;player.setInstance(instance,at).get(5,TimeUnit.SECONDS);
        packets.put(player,sent);modes.put(player,new FishingViewCapabilities(bedrockClient?FishingViewCapabilities.Client.BEDROCK:FishingViewCapabilities.Client.JAVA,false,false,false));return player;
    }
    @After public void cleanup(){broken=null;if(feedback!=null)feedback.shutdown();for(Player p:packets.keySet())p.remove();if(instance!=null)MinecraftServer.getInstanceManager().unregisterInstance(instance);}
    private void clear(){for(Player p:packets.keySet())p.scheduler().processTick();packets.values().forEach(List::clear);}
    private List<SoundEffectPacket> sounds(Player player){return packets.get(player).stream().filter(SoundEffectPacket.class::isInstance).map(SoundEffectPacket.class::cast).toList();}
    private static void cue(SoundEffectPacket packet,String name,Sound.Source category,float volume,float pitch){assertEquals(name,packet.soundEvent().key().asString());assertEquals(category,packet.source());assertEquals(volume,packet.volume(),0);assertEquals(pitch,packet.pitch(),0);}
    private FishingSession session(){var identity=new FishingSession.Identity(owner.getUuid(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());return new FishingSession(identity,FishingFixtures.catalog().find("fixture_world",1),5,100,caught->{},()->{});}
    private void capabilities(Player p,boolean sounds){var old=modes.get(p);modes.put(p,new FishingViewCapabilities(old.client(),old.javaRodTip(),old.bedrockMarkers(),sounds));}

    @Test public void castRetrieveNibbleAndReelAreOwnerOnlyStandardSoundsEvenWithPack(){
        capabilities(owner,true);feedback.cast(owner,AT);feedback.retrieve(owner,AT);feedback.nibble(owner,AT);feedback.reel(owner,true);
        var sent=sounds(owner);assertEquals(5,sent.size());cue(sent.get(0),"minecraft:entity.fishing_bobber.throw",Sound.Source.PLAYER,.8f,1);cue(sent.get(1),"minecraft:entity.fishing_bobber.retrieve",Sound.Source.PLAYER,.8f,1);
        cue(sent.get(2),"minecraft:entity.fishing_bobber.splash",Sound.Source.NEUTRAL,.5f,1.45f);cue(sent.get(3),"minecraft:entity.fishing_bobber.retrieve",Sound.Source.PLAYER,.55f,1.35f);cue(sent.get(4),"minecraft:entity.fishing_bobber.retrieve",Sound.Source.PLAYER,1,1.5f);
        for(Player viewer:List.of(javaNear,bedrock,far))assertTrue(sounds(viewer).isEmpty());
    }
    @Test public void waterFlopAndHurtReachNearbyBothClientsIndependentOfVisualPack(){
        feedback.water(owner,AT);feedback.flop(owner,AT,false);feedback.flop(owner,AT,true);feedback.hurt(owner,AT);
        for(Player viewer:List.of(owner,javaNear,bedrock)){var sent=sounds(viewer);assertEquals(4,sent.size());cue(sent.get(0),"minecraft:entity.fishing_bobber.splash",Sound.Source.PLAYER,.8f,1);cue(sent.get(1),"minecraft:entity.cod.flop",Sound.Source.NEUTRAL,.3f,1.2f);cue(sent.get(2),"minecraft:entity.cod.flop",Sound.Source.NEUTRAL,.8f,1);cue(sent.get(3),"minecraft:entity.cod.hurt",Sound.Source.NEUTRAL,.8f,1);}
        assertTrue(sounds(far).isEmpty());
    }
    @Test public void fullBagSoundUsesExplicitGameplayCapabilityForEachClient(){
        for(Player actor:List.of(owner,bedrock)){
            clear();capabilities(actor,true);feedback.saved(actor,new FishingReceipt(UUID.randomUUID(),Map.of("fish",0L),Map.of("fish",1L),0,false));
            assertEquals(1,sounds(actor).size());cue(sounds(actor).getFirst(),"astralrecord:gui.deny",Sound.Source.PLAYER,.5f,1);
            clear();capabilities(actor,false);feedback.saved(actor,new FishingReceipt(UUID.randomUUID(),Map.of("fish",0L),Map.of("fish",1L),0,false));
            assertEquals(1,sounds(actor).size());cue(sounds(actor).getFirst(),"minecraft:block.note_block.bass",Sound.Source.PLAYER,.5f,.7f);
        }
    }
    @Test public void rewardPickupRemainsStandardAndNeverNotifiesSpectators(){
        capabilities(owner,true);feedback.saved(owner,new FishingReceipt(UUID.randomUUID(),Map.of("fish",1L),Map.of("fish",0L),8,true));
        assertEquals(1,sounds(owner).size());cue(sounds(owner).getFirst(),"minecraft:entity.item.pickup",Sound.Source.PLAYER,.45f,1.35f);
        for(Player viewer:List.of(javaNear,bedrock,far)){assertTrue(sounds(viewer).isEmpty());assertTrue(packets.get(viewer).stream().noneMatch(SystemChatPacket.class::isInstance));}
    }
    @Test public void biteBarAndMessagesAreOwnerOnlyWithLevelFirstAndClosedRemoval(){
        var session=session();session.bite(FishingFixtures.FISH,3);feedback.frame(owner,session,AT,20,20);
        var bars=packets.get(owner).stream().filter(BossBarPacket.class::isInstance).map(BossBarPacket.class::cast).toList();var add=bars.stream().map(BossBarPacket::action).filter(BossBarPacket.AddAction.class::isInstance).map(BossBarPacket.AddAction.class::cast).findFirst().orElseThrow();
        assertEquals(BossBar.Color.BLUE,add.color());String title=PlainTextComponentSerializer.plainText().serialize(add.title());assertTrue(title,title.startsWith("釣りLv.1 | クリック"));cue(sounds(owner).getFirst(),"minecraft:entity.fishing_bobber.splash",Sound.Source.NEUTRAL,1,.9f);
        var messages=packets.get(owner).stream().filter(SystemChatPacket.class::isInstance).map(SystemChatPacket.class::cast).toList();assertTrue(PlainTextComponentSerializer.plainText().serialize(messages.getFirst().message()).startsWith("[AstralRecord] "));
        for(Player viewer:List.of(javaNear,bedrock,far)){assertTrue(sounds(viewer).isEmpty());assertTrue(packets.get(viewer).stream().noneMatch(BossBarPacket.class::isInstance));}
        feedback.closed(owner,FishingSession.Result.CANCELLED);assertTrue(packets.get(owner).stream().filter(BossBarPacket.class::isInstance).map(BossBarPacket.class::cast).anyMatch(p->p.action() instanceof BossBarPacket.RemoveAction));assertEquals(0,visuals.activeEffects());
    }
    @Test public void failedViewerDoesNotInterruptOtherNearbySoundRecipients(){
        broken=javaNear;feedback.hurt(owner,AT);assertEquals(1,sounds(owner).size());assertEquals(1,sounds(bedrock).size());assertFalse(errors.isEmpty());
    }
    @Test public void defaultCapabilitiesDoNotTreatBedrockNameAsAppliedFishingOrSoundPack(){
        var java=FishingViewCapabilities.fallback(owner);var bed=FishingViewCapabilities.fallback(bedrock);assertEquals(FishingViewCapabilities.Client.JAVA,java.client());assertEquals(FishingViewCapabilities.Client.BEDROCK,bed.client());
        assertFalse(java.javaRodTip());assertFalse(java.gameplaySounds());assertFalse(bed.bedrockMarkers());assertFalse(bed.gameplaySounds());
    }
}
