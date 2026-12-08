package dev.astralrecord.dev2.feature.fishing.gui;

import static org.junit.Assert.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.item.*;
import net.minestom.server.network.*;
import net.minestom.server.network.packet.server.*;
import net.minestom.server.network.packet.server.play.*;
import net.minestom.server.network.player.*;
import org.junit.*;

/** 実socket/Geyser/パック/クライアントは起動せず、送信packetと寿命だけを検査する。 */
public final class FishingPresentationTest {
    private final Map<Player,List<SendablePacket>> packets=new LinkedHashMap<>();
    private final Map<Player,FishingViewCapabilities> capabilities=new HashMap<>();
    private final Set<Player> hidden=new HashSet<>(),invalidCapabilities=new HashSet<>();private final List<RuntimeException> errors=new ArrayList<>();
    private final List<InstanceContainer> instances=new ArrayList<>();
    private FishingPresentation visuals;private InstanceContainer instance;private Player owner,javaNear,bedrock,unpacked,far,hiddenViewer,other;
    private Player broken;
    private static final Pos START=new Pos(7.5,64,5,0,20),HOOK=new Pos(8,62,9);
    @Before public void setup() throws Exception {
        MinecraftServer.init();instance=instance();instance.loadChunk(1,0).get(5,TimeUnit.SECONDS);instance.loadChunk(7,0).get(5,TimeUnit.SECONDS);
        owner=player("Owner",instance,START,mode(false,false,false,false));javaNear=player("Watcher",instance,new Pos(8,64,5),mode(false,true,false,false));
        bedrock=player(".Bedrock",instance,new Pos(9,64,5),mode(true,false,true,false));unpacked=player(".NoPack",instance,new Pos(9,64,6),mode(true,false,false,false));
        far=player("Far",instance,new Pos(120,64,5),mode(false,false,false,false));hiddenViewer=player("Hidden",instance,START,mode(false,false,false,false));hidden.add(hiddenViewer);
        other=player("Other",instance(),START,mode(false,false,false,false));
        visuals=new FishingPresentation(p->{if(invalidCapabilities.contains(p))throw new IllegalStateException("fixture capability unavailable");return capabilities.get(p);},(viewer,p)->!hidden.contains(viewer),errors::add);clearPackets();
    }
    private static FishingViewCapabilities mode(boolean bedrock,boolean tip,boolean marker,boolean sounds){return new FishingViewCapabilities(bedrock?FishingViewCapabilities.Client.BEDROCK:FishingViewCapabilities.Client.JAVA,tip,marker,sounds);}
    private InstanceContainer instance() throws Exception {var result=MinecraftServer.getInstanceManager().createInstanceContainer();result.loadChunk(0,0).get(5,TimeUnit.SECONDS);result.enableAutoChunkLoad(false);instances.add(result);return result;}
    private Player player(String name,InstanceContainer target,Pos pos,FishingViewCapabilities mode) throws Exception {
        List<SendablePacket> sent=new CopyOnWriteArrayList<>();Player[] holder=new Player[1];
        var connection=new PlayerConnection(){public void sendPacket(SendablePacket packet){if(holder[0]==broken)throw new IllegalStateException("fixture failed viewer");sent.add(packet);}public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}};
        connection.setServerState(ConnectionState.PLAY);connection.setClientState(ConnectionState.PLAY);
        var player=new Player(connection,new GameProfile(UUID.randomUUID(),name));holder[0]=player;
        player.setInstance(target,pos).get(5,TimeUnit.SECONDS);packets.put(player,sent);capabilities.put(player,mode);return player;
    }
    @After public void cleanup(){broken=null;if(visuals!=null)visuals.close();for(Player player:packets.keySet())player.remove();for(var i:instances)MinecraftServer.getInstanceManager().unregisterInstance(i);}
    private void clearPackets(){packets.values().forEach(List::clear);}
    private <T> List<T> sent(Player player,Class<T> type){return packets.get(player).stream().filter(type::isInstance).map(type::cast).toList();}
    private void flush(){for(int n=0;n<2;n++)for(Player p:packets.keySet())p.scheduler().processTick();}
    private void frame(){visuals.castFrame(owner,START.add(0,1.5,0),HOOK,10,false);flush();}
    private void ticks(int n){for(int i=0;i<n;i++)MinecraftServer.getSchedulerManager().processTick();flush();}
    private static ItemStack item(EntityMetaDataPacket packet){return packet.entries().values().stream().map(e->e.value()).filter(ItemStack.class::isInstance).map(ItemStack.class::cast).findFirst().orElse(null);}
    private static boolean marker(SpawnEntityPacket p,int style){return p.uuid().getMostSignificantBits()==FishingGeyserMarkers.SPAWN && (int)(p.uuid().getLeastSignificantBits()>>>32)==style;}

    @Test public void ownersAndNearbyViewersReceiveOnlyTheirClientRepresentation(){
        frame();assertEquals(11,sent(owner,SpawnEntityPacket.class).size());assertEquals(11,sent(javaNear,SpawnEntityPacket.class).size());
        assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).count());assertEquals(2,sent(bedrock,SpawnEntityPacket.class).size());
        assertTrue(sent(unpacked,SpawnEntityPacket.class).isEmpty());assertEquals(12,sent(unpacked,ParticlePacket.class).size());
        for(Player excluded:List.of(far,hiddenViewer,other))assertTrue(packets.get(excluded).toString(),packets.get(excluded).isEmpty());
        assertTrue(instance.getEntities().stream().noneMatch(e->e.getEntityType()==EntityType.ITEM_DISPLAY || e.getEntityType()==EntityType.TEXT_DISPLAY));assertTrue(errors.toString(),errors.isEmpty());
    }
    @Test public void bedrockOwnerUsesMarkerWhileNearbyJavaSpectatorUsesCommonRodTip(){
        Player javaOwner=owner;visuals.castFrame(bedrock,bedrock.getPosition().add(0,1.5,0),HOOK,10,false);flush();
        assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).count());assertEquals(11,sent(javaOwner,SpawnEntityPacket.class).size());
        assertEquals(.025,((Vec)sent(javaNear,EntityMetaDataPacket.class).get(1).entries().get(MetadataDef.Display.SCALE.index()).value()).x(),.000001);
        visuals.clear(bedrock);flush();assertEquals(0,visuals.activeOwners());assertFalse(sent(bedrock,DestroyEntitiesPacket.class).isEmpty());
    }
    @Test public void javaFallbackKeepsVanillaCarriersAndOwnerTipNeedsExplicitCapability(){
        frame();var meta=sent(owner,EntityMetaDataPacket.class);assertEquals(Material.TRIPWIRE_HOOK,item(meta.getFirst()).material());assertEquals(Material.BLACK_CONCRETE,item(meta.get(1)).material());
        assertEquals(List.of("fishing_line"),item(meta.get(1)).get(DataComponents.CUSTOM_MODEL_DATA).strings());
        Vec scale=(Vec)meta.get(1).entries().get(MetadataDef.Display.SCALE.index()).value();assertEquals(.025,scale.x(),.000001);
        capabilities.put(owner,mode(false,true,false,false));clearPackets();frame();meta=sent(owner,EntityMetaDataPacket.class);
        assertEquals(.009,((Vec)meta.get(1).entries().get(MetadataDef.Display.SCALE.index()).value()).x(),.000001);
        assertTrue(sent(javaNear,EntityMetaDataPacket.class).isEmpty());
    }
    @Test public void bedrockMarkerBundlesCarryNoGravityAndPoseUsesExistingWireFormat(){
        frame();var spawns=sent(bedrock,SpawnEntityPacket.class);var root=spawns.stream().filter(p->marker(p,0)).findFirst().orElseThrow();
        assertEquals(EntityType.TEXT_DISPLAY,root.type());assertEquals(Integer.toUnsignedLong(root.entityId()),root.uuid().getLeastSignificantBits());
        var meta=sent(bedrock,EntityMetaDataPacket.class).getFirst();assertEquals(root.entityId(),meta.entityId());assertEquals(Boolean.TRUE,meta.entries().get(5).value());
        var pose=spawns.stream().filter(p->p.uuid().getMostSignificantBits()!=FishingGeyserMarkers.SPAWN).findFirst().orElseThrow();
        assertEquals(root.entityId(),(int)pose.uuid().getMostSignificantBits());int shift=(int)((pose.uuid().getMostSignificantBits()>>>32)&31);long bits=pose.uuid().getLeastSignificantBits();double units=Math.scalb(1d,shift)/256;
        assertEquals(HOOK.x()-root.position().x(),(short)bits*units,units/2);assertEquals(HOOK.y()-root.position().y(),(short)(bits>>>16)*units,units/2);assertEquals(HOOK.z()-root.position().z(),(short)(bits>>>32)*units,units/2);
        assertTrue(sent(bedrock,DestroyEntitiesPacket.class).stream().anyMatch(p->p.entityIds().contains(pose.entityId())));
        assertTrue(packets.get(bedrock).getFirst() instanceof BundlePacket);assertTrue(packets.get(bedrock).getLast() instanceof BundlePacket);
        byte[] bytes=NetworkBuffer.makeArray(SpawnEntityPacket.SERIALIZER,pose);assertEquals(pose,NetworkBuffer.wrap(bytes,0,bytes.length).read(SpawnEntityPacket.SERIALIZER));
    }
    @Test public void unchangedBedrockPoseDoesNotResendAndLargeMovementRecreatesMarker(){
        frame();clearPackets();frame();assertTrue(packets.get(bedrock).isEmpty());
        owner.refreshPosition(START.add(1,0,0));frame();assertEquals(1,sent(bedrock,EntityPositionPacket.class).size());assertEquals(0,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).count());
        clearPackets();owner.refreshPosition(START.add(10,0,0));frame();assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).count());assertFalse(sent(bedrock,DestroyEntitiesPacket.class).isEmpty());
    }
    @Test public void waterStylesGrowThenExpireAtSixAndTenTicks(){
        visuals.splash(owner,HOOK);visuals.wake(owner,HOOK);flush();assertEquals(2,visuals.activeEffects());
        assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,1)).count());assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,2)).count());
        assertEquals(2,sent(unpacked,ParticlePacket.class).size());assertEquals(0,sent(unpacked,SpawnEntityPacket.class).size());
        ticks(1);assertEquals(4,sent(owner,EntityMetaDataPacket.class).size());ticks(5);assertEquals(1,visuals.activeEffects());ticks(4);assertEquals(0,visuals.activeEffects());assertFalse(visuals.scheduled());
    }
    @Test public void capabilityRevocationAndViewerRangeExitRemoveTheirTrackedRig(){
        frame();capabilities.put(bedrock,mode(true,false,false,false));javaNear.refreshPosition(new Pos(120,64,5));clearPackets();frame();
        assertFalse(sent(bedrock,DestroyEntitiesPacket.class).isEmpty());assertEquals(12,sent(bedrock,ParticlePacket.class).size());assertFalse(sent(javaNear,DestroyEntitiesPacket.class).isEmpty());assertTrue(sent(javaNear,SpawnEntityPacket.class).isEmpty());
    }
    @Test public void ownerDisconnectClearsNearbyRigAndWaterWithoutFuturePackets(){
        frame();visuals.splash(owner,HOOK);owner.kick(net.kyori.adventure.text.Component.text("fixture disconnect"));clearPackets();ticks(1);
        assertEquals(0,visuals.activeOwners());assertEquals(0,visuals.activeEffects());assertFalse(visuals.scheduled());assertFalse(sent(javaNear,DestroyEntitiesPacket.class).isEmpty());
        clearPackets();ticks(12);assertTrue(packets.get(javaNear).isEmpty());
    }
    @Test public void explicitReleaseAndShutdownClearAllTrackedPacketsAndScheduler(){
        frame();visuals.splash(owner,HOOK);visuals.clear(owner);flush();assertEquals(0,visuals.activeOwners());assertFalse(visuals.scheduled());assertEquals(11,sent(owner,DestroyEntitiesPacket.class).getFirst().entityIds().size());
        frame();visuals.close();flush();assertEquals(0,visuals.activeOwners());assertFalse(visuals.scheduled());clearPackets();frame();assertTrue(packets.get(owner).isEmpty());
    }
    @Test public void displayNeverLoadsChunksAndCapsWaterEffects(){
        long before=instance.getChunks().size();visuals.castFrame(owner,START,new Pos(50,64,5),64,false);visuals.splash(owner,new Pos(50,64,5));assertEquals(before,instance.getChunks().size());assertTrue(sent(owner,SpawnEntityPacket.class).isEmpty());
        for(int n=0;n<140;n++)visuals.wake(owner,HOOK);assertEquals(128,visuals.activeEffects());visuals.clearWater(owner);assertEquals(0,visuals.activeEffects());
    }
    @Test public void failedViewerDoesNotAbortOtherViewersOrCleanup(){
        broken=javaNear;frame();assertFalse(errors.isEmpty());assertEquals(11,sent(owner,SpawnEntityPacket.class).size());assertFalse(sent(bedrock,SpawnEntityPacket.class).isEmpty());visuals.clear(owner);assertFalse(visuals.scheduled());broken=null;
    }
    @Test public void audienceCapIncludesOwnerAndExcludesDeadPlayers() throws Exception {
        for(int n=0;n<35;n++)player("Extra"+n,instance,START,mode(true,false,false,false));javaNear.setHealth(0);clearPackets();frame();
        assertTrue(packets.get(javaNear).isEmpty());assertEquals(32,packets.values().stream().filter(p->!p.isEmpty()).count());assertFalse(packets.get(owner).isEmpty());
    }
    @Test public void capabilityFailureDestroysOldIdsAndRetryDoesNotDuplicateThem(){
        frame();var old=sent(javaNear,SpawnEntityPacket.class).stream().map(SpawnEntityPacket::entityId).toList();invalidCapabilities.add(javaNear);clearPackets();frame();
        assertEquals(old,sent(javaNear,DestroyEntitiesPacket.class).getFirst().entityIds());invalidCapabilities.remove(javaNear);clearPackets();frame();
        assertEquals(11,sent(javaNear,SpawnEntityPacket.class).size());assertTrue(sent(javaNear,SpawnEntityPacket.class).stream().noneMatch(p->old.contains(p.entityId())));
    }
    @Test public void javaPacketRotationIsZeroEvenWithRotatedOwner(){
        owner.refreshPosition(START.withView(73,-35));frame();
        for(var spawn:sent(owner,SpawnEntityPacket.class)){assertEquals(0,spawn.position().yaw(),0);assertEquals(0,spawn.position().pitch(),0);}
        clearPackets();owner.refreshPosition(START.add(.2,0,0).withView(-41,65));frame();for(var move:sent(owner,EntityTeleportPacket.class)){assertEquals(0,move.position().yaw(),0);assertEquals(0,move.position().pitch(),0);}
    }
    @Test public void queuedOldWorldSpawnsAreFencedBeforeViewerLaneDelivery() throws Exception {
        visuals.castFrame(owner,START,HOOK,10,false);javaNear.setInstance(other.getInstance(),START).get(5,TimeUnit.SECONDS);clearPackets();flush();
        assertTrue(sent(javaNear,SpawnEntityPacket.class).isEmpty());assertEquals(11,sent(owner,SpawnEntityPacket.class).size());
    }
    @Test public void clearBeforeDeliveryPreventsQueuedRigAndWaterFromReappearing(){
        visuals.castFrame(owner,START,HOOK,10,false);visuals.splash(owner,HOOK);visuals.clear(owner);clearPackets();flush();
        assertTrue(sent(owner,SpawnEntityPacket.class).isEmpty());assertTrue(sent(bedrock,SpawnEntityPacket.class).isEmpty());assertFalse(visuals.scheduled());
    }
    @Test public void noMidpointModelIsSentIntoAnUnloadedDiagonalChunk() throws Exception {
        instance.loadChunk(0,1).get(5,TimeUnit.SECONDS);owner.refreshPosition(new Pos(16.326,64,15.221,0,0));
        visuals.castFrame(owner,new Pos(15.951,65,16.021),new Pos(16.951,62,15.621),5,true);flush();assertTrue(sent(owner,SpawnEntityPacket.class).isEmpty());assertNull(instance.getChunk(1,1));
    }
    @Test public void queuedBedrockHookPositionIsRecheckedAfterItsChunkUnloads(){
        visuals.castFrame(owner,START,new Pos(20,62,9),20,false);instance.unloadChunk(1,0);clearPackets();flush();assertTrue(sent(bedrock,SpawnEntityPacket.class).isEmpty());
    }
    @Test public void queuedRelativeMoveRechecksQuantizedOriginBeyondChunkBoundary(){
        owner.refreshPosition(new Pos(16.37465,64,5,0,0));visuals.castFrame(owner,START,new Pos(10,62,9),20,true);flush();assertEquals(1,sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).count());
        owner.refreshPosition(new Pos(16.37495,64,5,0,0));visuals.castFrame(owner,START,new Pos(10,62,9),20,true);instance.unloadChunk(1,0);clearPackets();flush();assertTrue(sent(bedrock,EntityPositionPacket.class).isEmpty());
    }
    @Test public void markerReplacementFencesAnUndeliveredOldMarkerLife(){
        visuals.castFrame(owner,START,HOOK,20,false);owner.refreshPosition(START.add(10,0,0));visuals.castFrame(owner,START,HOOK,20,false);flush();
        var roots=sent(bedrock,SpawnEntityPacket.class).stream().filter(p->marker(p,0)).toList();assertEquals(1,roots.size());assertTrue(roots.getFirst().position().x()>16);
    }
    @Test public void viewerInstanceChangeAlsoClearsPreviouslyDeliveredPacketIds() throws Exception {
        frame();var old=sent(javaNear,SpawnEntityPacket.class).stream().map(SpawnEntityPacket::entityId).toList();javaNear.setInstance(other.getInstance(),START).get(5,TimeUnit.SECONDS);clearPackets();ticks(1);
        assertEquals(old,sent(javaNear,DestroyEntitiesPacket.class).getFirst().entityIds());assertTrue(sent(javaNear,SpawnEntityPacket.class).isEmpty());
    }
    @Test public void markerQuantizationPreservesNegativeAxesAndLongCasts(){
        var pose=FishingGeyserMarkers.encode(new Pos(-2,64,3),new Pos(-3.125,63.5,-4),.35);assertEquals(0,pose.shift());assertEquals(-288,(short)pose.bits());assertEquals(-128,(short)(pose.bits()>>>16));assertEquals(-1792,(short)(pose.bits()>>>32));assertEquals(90,(pose.bits()>>>48)&0xffff);
        var longer=FishingGeyserMarkers.encode(Pos.ZERO,new Pos(10000,-10000,123),.35);assertEquals(7,longer.shift());double scale=Math.scalb(1d,longer.shift())/256;assertEquals(10000,(short)longer.bits()*scale,scale/2);
    }
}
