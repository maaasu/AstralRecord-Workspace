package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.*;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.*;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.FishDefinition;
import org.junit.*;

/** Minestomのinstance・event・schedulerを使う隔離試験。実クライアント/ソケット/地形/戦闘は使わない。 */
public final class FishingServiceTest {
    private final Map<Player,FishingService.Context> contexts=new HashMap<>();
    private final Map<Player,Scene> scenes=new HashMap<>();
    private final List<FishingSession.Catch> catches=new ArrayList<>();
    private final List<Player> players=new ArrayList<>();
    private final EventNode<net.minestom.server.event.Event> events=EventNode.all("fixture");
    private InstanceContainer instance;
    private FishingService service;
    private Player player;
    private static final class Scene implements FishingService.Scene {
        int closed,ticks; boolean same=true,throwOnClose;
        Runnable defeated;
        BiConsumer<FishDefinition,Double> bite;
        FishingSession last;
        @Override public void tick(FishingSession value) { ticks++;last=value; }
        @Override public FishingService.Observation observe() { return new FishingService.Observation(same,true,0,false,true); }
        @Override public void onDefeated(Runnable callback) { defeated=callback; }
        @Override public void onBite(BiConsumer<FishDefinition,Double> callback) { bite=callback; }
        @Override public void close() { closed++;if(throwOnClose) throw new IllegalStateException("fixture cleanup"); }
    }
    @Before public void setup() throws Exception {
        MinecraftServer.init();instance=MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0,0).get(5,TimeUnit.SECONDS);instance.enableAutoChunkLoad(false);
        service=new FishingService(contexts::get,(who,context)->{var scene=new Scene();scenes.put(who,scene);return scene;},(who,caught)->catches.add(caught));
        service.register(events);player=player();
    }
    private Player player() throws Exception {
        var connection=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setServerState(ConnectionState.PLAY);connection.setClientState(ConnectionState.PLAY);
        var who=new Player(connection,new GameProfile(UUID.randomUUID(),"FishingFixture"));
        who.setInstance(instance,new Pos(1,64,1)).get(5,TimeUnit.SECONDS);players.add(who);
        var identity=new FishingSession.Identity(who.getUuid(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        contexts.put(who,new FishingService.Context(identity,FishingFixtures.catalog().find("fixture_world",1),5,100,true));return who;
    }
    private void tick(int n) { for(int i=0;i<n;i++) for(var who:players) who.scheduler().processTick(); }
    @After public void cleanup() {
        try { if(service!=null) service.close(); }
        finally { players.forEach(Player::remove);if(instance!=null) MinecraftServer.getInstanceManager().unregisterInstance(instance); }
    }
    @Test public void taskStartsOnceAndWaitingCancelCleansEverythingOnce() {
        assertTrue(service.startSubmerged(player,service.capture(player)));assertFalse(service.startSubmerged(player,service.capture(player)));tick(3);
        var scene=scenes.get(player);assertTrue(scene.ticks>0);assertEquals(1,service.activeCount());
        assertTrue(service.rightClick(player));int before=scene.ticks;tick(3);
        assertEquals(before,scene.ticks);assertEquals(1,scene.closed);assertEquals(0,service.activeCount());assertTrue(catches.isEmpty());
    }
    @Test public void sameSlotAndCancelledSlotEventsDoNotCancelAndChangedRodDoes() {
        service.startSubmerged(player,service.capture(player));tick(2);
        events.call(new PlayerChangeHeldSlotEvent(player,(byte)0,(byte)0));
        var cancelled=new PlayerChangeHeldSlotEvent(player,(byte)0,(byte)1);cancelled.setCancelled(true);events.call(cancelled);
        assertEquals(1,service.activeCount());
        var old=contexts.get(player);var id=old.identity();
        contexts.put(player,new FishingService.Context(new FishingSession.Identity(id.player(),id.character(),id.connection(),id.lease(),UUID.randomUUID()),old.definition(),5,100,true));
        tick(2);assertEquals(0,service.activeCount());assertEquals(1,scenes.get(player).closed);assertTrue(catches.isEmpty());
    }
    @Test public void oldDelayedBiteCannotAffectReplacementSession() {
        service.startSubmerged(player,service.capture(player));var old=scenes.get(player);old.bite.accept(FishingFixtures.FISH,5d);
        service.cancel(player);assertTrue(service.startSubmerged(player,service.capture(player)));tick(3);
        var next=scenes.get(player);assertNotSame(old,next);assertEquals(FishingSession.Phase.WAITING,next.last.phase());assertTrue(catches.isEmpty());
    }
    @Test public void disconnectAndInstanceMismatchNeverReward() {
        service.startSubmerged(player,service.capture(player));events.call(new PlayerDisconnectEvent(player));assertEquals(0,service.activeCount());
        service.startSubmerged(player,service.capture(player));scenes.get(player).same=false;tick(2);
        assertEquals(0,service.activeCount());assertTrue(catches.isEmpty());
    }
    @Test public void confirmedDefeatUsesOnlyReleasedSceneAndRejectsSceneInstanceChange() {
        service.startSubmerged(player,service.capture(player));var scene=scenes.get(player);scene.bite.accept(FishingFixtures.FISH,5d);tick(22);
        assertEquals(FishingSession.Phase.BATTLE,scene.last.phase());assertTrue(service.leftClick(player));tick(14);
        assertEquals(FishingSession.Phase.HANGING,scene.last.phase());
        var held=new PlayerChangeHeldSlotEvent(player,(byte)0,(byte)1);events.call(held);assertTrue(held.isCancelled());
        assertTrue(service.rightClick(player));assertFalse(service.reservesInput(player));
        scene.same=false;scene.defeated.run();tick(2);assertTrue(catches.isEmpty());assertEquals(0,service.activeCount());
    }
    @Test public void stopAttemptsEveryCleanupAndDetachesEventsEvenIfSceneThrows() throws Exception {
        var second=player();service.startSubmerged(player,service.capture(player));service.startSubmerged(second,service.capture(second));
        scenes.values().forEach(scene->scene.throwOnClose=true);
        assertThrows(IllegalStateException.class,service::close);
        assertEquals(0,service.activeCount());assertTrue(events.getChildren().isEmpty());
        assertEquals(1,scenes.get(player).closed);assertEquals(1,scenes.get(second).closed);tick(3);service.close();
    }
    @Test public void lastValidReleasedTickDefeatIsSettledBeforeTimeoutTask() {
        service.startSubmerged(player,service.capture(player));var scene=scenes.get(player);tick(1);scene.bite.accept(FishingFixtures.FISH,5d);tick(20);
        service.leftClick(player);tick(14);service.rightClick(player);tick(1199);
        assertEquals(FishingSession.Phase.RELEASED,scene.last.phase());
        scene.defeated.run();assertEquals(1,catches.size());tick(2);
        assertEquals(1,catches.size());assertEquals(0,service.activeCount());assertEquals(1,scene.closed);
    }

    @Test public void launchCannotMoveToDifferentPlayerOrReplayAfterCancellation() throws Exception {
        var launch=service.capture(player);var other=player();contexts.put(other,contexts.get(player));
        assertFalse(service.matches(other,launch));assertFalse(service.startSubmerged(other,launch));
        service.cancel(player);assertFalse(service.matches(player,launch));assertFalse(service.startSubmerged(player,launch));
    }

}
