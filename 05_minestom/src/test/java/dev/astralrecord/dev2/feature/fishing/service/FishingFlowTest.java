package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.mob.CombatMob;
import net.minestom.server.entity.damage.Damage;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.*;
import net.minestom.server.event.*;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.*;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.*;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.*;
import net.minestom.server.tag.Tag;
import org.junit.*;

/** 公開Minestomのevent/loaded chunk/entity/schedulerを使う。実クライアント/G5/API/DBは使わない。 */
public final class FishingFlowTest {
    private final EventNode<Event> events=EventNode.all("isolated-flow");
    private final Map<Player,FishingService.Context> contexts=new HashMap<>();
    private final List<Future<?>> saves=new ArrayList<>();
    private final ExecutorService saveLane=Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    private static final class RecordingCatchSink {
        final UUID owner = UUID.randomUUID(), account = UUID.randomUUID(), lease = UUID.randomUUID();
        private FishingSession.Catch last;
        private int calls;

        synchronized void settle(FishingSession.Catch caught) {
            calls++;
            last = caught;
        }

        synchronized int commits() { return calls; }
        synchronized FishingSession.Catch last() { return last; }
    }

    private RecordingCatchSink store;
    private InstanceContainer instance;
    private Player player;
    private Entity npc;
    private FishingService service;
    private FishingCastController casts;
    private FishingInputRouter router;
    private UUID gesture;
    private Entity focused;
    private boolean failNextContextAfterFishSpawn,failVisuals;
    private final List<RuntimeException> visualFailures=new ArrayList<>();
    private final FishingEffects effects=new FishingEffects(){
        private void check(){if(failVisuals)throw new IllegalStateException("fixture display failure");}
        public void failed(RuntimeException failure){visualFailures.add(failure);}
        public void castFrame(Player p,Pos t,Pos h,double length,boolean taut){check();}
        public void cast(Player p,Pos at){check();}public void water(Player p,Pos at){check();}
        public void frame(Player p,FishingSession s,Pos at,double hp,double max){check();}
        public void wake(Player p,Pos at){check();}public void reel(Player p,boolean land){check();}
        public void released(Player p){check();}public void closed(Player p,FishingSession.Result result){check();}
        public void castClosed(Player p){check();}public void shutdown(){check();}
    };
    private int ordinaryAttacks,npcUses;
    private final List<Throwable> errors=new ArrayList<>();
    private final Combat combat=new Combat();
    private MinestomFishingScene.Combat combatBackend = combat;
    private static final class Combat implements MinestomFishingScene.Combat {
        Entity target;Player owner;BooleanSupplier hittable;DoubleConsumer health;Runnable defeated;int closed,registered;boolean fail,instant;
        boolean active;
        @Override public Handle register(Player owner,Entity target,FishDefinition definition,BooleanSupplier hittable,DoubleConsumer health,Runnable defeated) {
            if(fail)throw new IllegalStateException("fixture combat unavailable");
            this.owner=owner;this.target=target;this.hittable=hittable;this.health=health;this.defeated=defeated;registered++;active=true;
            if(instant && hittable.getAsBoolean()){health.accept(0);defeated.run();}
            return ()->{if(active){active=false;closed++;}};
        }
        void attack(Player actor,Entity target) {
            if(active && actor==owner && target==this.target && actor.getDistance(target)<4 && hittable.getAsBoolean()) {health.accept(0);defeated.run();}
        }
    }
    @Before public void setup() throws Exception {
        MinecraftServer.init();MinecraftServer.getExceptionManager().setExceptionHandler(errors::add);store=new RecordingCatchSink();
        instance=MinecraftServer.getInstanceManager().createInstanceContainer();instance.loadChunk(0,0).get(5,TimeUnit.SECONDS);instance.enableAutoChunkLoad(false);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            instance.setBlock(x,59,z,Block.STONE);
            if(z>=7)for(int y=60;y<=62;y++)instance.setBlock(x,y,z,Block.WATER);
            else instance.setBlock(x,62,z,Block.STONE);
        }
        var connection=new PlayerConnection(){
            @Override public void sendPacket(SendablePacket packet){}
            @Override public SocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}
        };
        connection.setServerState(ConnectionState.PLAY);connection.setClientState(ConnectionState.PLAY);
        player=new Player(connection,new GameProfile(store.owner,"FishingFlow"));
        player.setInstance(instance,new Pos(7.5,63,5,0,35)).get(5,TimeUnit.SECONDS);
        var identity=new FishingSession.Identity(store.owner,store.account,UUID.randomUUID(),store.lease,UUID.randomUUID());
        player.getInventory().setItemStack(0,rod(identity.rodInstance()));
        contexts.put(player,new FishingService.Context(identity,definition("river_cod","10a00097"),5,10,true));
        service=new FishingService(p->{
            if(failNextContextAfterFishSpawn && instance.getEntities().stream().anyMatch(e->e.getEntityType()==EntityType.COD)) {
                failNextContextAfterFishSpawn=false;throw new IllegalStateException("fixture context changed while entering water");
            }
            return contexts.get(p);
        },(p,c)->{throw new AssertionError("concrete cast must supply scene");},(p,caught)->saves.add(saveLane.submit(()->{store.settle(caught);return null;})));
        service.register(events);casts=new FishingCastController(service,new MinestomFishingScene.Combat() {
            @Override public Entity create(Player owner,FishDefinition fish,Pos home) {
                return combatBackend.create(owner,fish,home);
            }
            @Override public Handle register(Player owner,Entity fish,FishDefinition definition,
                                            BooleanSupplier hittable,DoubleConsumer health,Runnable defeated) {
                return combatBackend.register(owner,fish,definition,hittable,health,defeated);
            }
        },new Random(123),effects);
        router=new FishingInputRouter(casts,input->{
            if(input.target()==null)return false;
            if(input.kind()==FishingInputRouter.Kind.RIGHT){npcUses++;return true;}
            ordinaryAttacks++;combat.attack(input.player(),input.target());return true;
        });
        router.register(events,(p,k)->gesture,(p,k)->focused);
        npc=new Entity(EntityType.INTERACTION);npc.setNoGravity(true);npc.setHasPhysics(false);npc.setInstance(instance,new Pos(6,63,4)).get(5,TimeUnit.SECONDS);
    }
    private static ItemStack rod(UUID instance) {return ItemStack.of(Material.FISHING_ROD).withTag(Tag.String("astralrecord.instance"),instance.toString()).withTag(Tag.String("astralrecord.projected_item"),"20a00081");}
    private FishingCatalog.Definition definition(String fishId,String itemId) {
        var fish=new FishDefinition(1,fishId,"試験の川ダラ",(fishId.equals("river_cod")?EntityType.COD:EntityType.SALMON),20,.13,.26,.008,100,.16,.32,itemId,1,null);
        var catalog=new FishingCatalog(List.of(fish),List.of(FishingFixtures.rules()),List.of(new Area(1,"fixture_area","試験の水辺","fixture_world","fixture_rules",true,
                List.of(new LevelRange(1,1,List.of(new FishChance(fishId,100)))))),id->FishingFixtures.rewardItem(id));
        return catalog.find("fixture_world",1);
    }
    private PlayerUseItemEvent use(boolean fresh) {
        if(fresh)gesture=UUID.randomUUID();
        var event=new PlayerUseItemEvent(player,PlayerHand.MAIN,player.getItemInMainHand(),0);events.call(event);return event;
    }
    private void tick(int n){for(int i=0;i<n;i++)player.scheduler().processTick();}
    private void until(FishingSession.Phase phase) {
        for(int n=0;n<2400;n++) {if(service.phase(player)==phase)return;tick(1);}
        fail("phase="+service.phase(player)+" cast="+casts.phase(player)+" hook="+casts.hook(player)+" expected="+phase);
    }
    private void reelToHanging() {
        until(FishingSession.Phase.BATTLE);
        for(int n=0;n<2000 && service.phase(player)!=FishingSession.Phase.HANGING;n++) {
            var scene=casts.scene(player);
            if(service.phase(player)==FishingSession.Phase.BATTLE && scene.gauge()>.95) {
                gesture=UUID.randomUUID();
                events.call(new PlayerHandAnimationEvent(player,PlayerHand.MAIN));
                events.call(new EntityAttackEvent(player,npc)); // 同じ左入力はNPC/武器へ二重配信しない
            }
            tick(1);
        }
        assertEquals(FishingSession.Phase.HANGING,service.phase(player));
    }
    @After public void cleanup() throws Exception {
        try {if(router!=null)router.close();for(var save:saves)save.get(5,TimeUnit.SECONDS);}
        finally {saveLane.close();if(player!=null)player.remove();if(npc!=null)npc.remove();if(instance!=null)MinecraftServer.getInstanceManager().unregisterInstance(instance);assertTrue("unexpected Minestom errors: "+errors,errors.isEmpty());}
    }
    @Test public void ordinaryRodCastToConcreteFishAndOneCatchRequest() throws Exception {
        assertTrue(use(true).isCancelled());var captured=casts.launch(player);
        events.call(new PlayerEntityInteractEvent(player,npc,PlayerHand.MAIN,Vec.ZERO));assertEquals(0,npcUses);
        reelToHanging();assertEquals(0,ordinaryAttacks);assertEquals(0,store.commits());
        var scene=casts.scene(player);Entity fish=scene.fish();assertEquals(EntityType.COD,fish.getEntityType());
        assertTrue(use(true).isCancelled()); // 外す操作
        events.call(new PlayerEntityInteractEvent(player,npc,PlayerHand.MAIN,Vec.ZERO));assertEquals(0,npcUses);
        assertEquals(1,combat.registered);assertFalse(service.reservesInput(player));
        var old=contexts.get(player);var id=old.identity();
        contexts.put(player,new FishingService.Context(new FishingSession.Identity(id.player(),id.character(),id.connection(),id.lease(),null),old.definition(),5,10,false));
        player.getInventory().setItemStack(0,ItemStack.of(Material.IRON_SWORD));
        gesture=UUID.randomUUID();events.call(new EntityAttackEvent(player,fish));events.call(new EntityAttackEvent(player,fish));
        for(var save:saves)save.get(5,TimeUnit.SECONDS);
        assertEquals(1,ordinaryAttacks);assertEquals(1,combat.closed);assertEquals(1,store.commits());
        assertEquals(captured.context().identity(),store.last().identity());assertEquals("river_cod",store.last().fish().id());assertEquals("10a00097",store.last().fish().caughtItemId());
        assertEquals(0,service.activeCount());assertFalse(casts.casting(player));assertTrue(fish.isRemoved());
    }
    @Test public void displayExceptionsDoNotInterruptCastCombatCatchOrCleanup() throws Exception {
        failVisuals=true;assertTrue(use(true).isCancelled());reelToHanging();var fish=casts.scene(player).fish();assertTrue(use(true).isCancelled());
        gesture=UUID.randomUUID();events.call(new EntityAttackEvent(player,fish));for(var save:saves)save.get(5,TimeUnit.SECONDS);
        assertEquals(1,store.commits());assertEquals(1,combat.closed);assertFalse(casts.casting(player));assertFalse(visualFailures.isEmpty());assertTrue(errors.isEmpty());
    }
    @Test public void packetDisplayModeStillCancelsWhenHookChunkUnloads(){
        int[] closed={0};var packetEffects=new FishingEffects(){public boolean ownsCastDisplay(){return true;}public void castClosed(Player p){closed[0]++;}};
        var candidate=new FishingCastController(service,combat,new Random(123),packetEffects);
        assertTrue(candidate.rightClick(player));instance.unloadChunk(0,0);tick(1);assertFalse(candidate.casting(player));assertEquals(1,closed[0]);assertEquals(0,service.launchCount(player));candidate.close();
    }
    @Test public void definitionReloadDuringFlightKeepsLaunchDefinition() {
        assertTrue(use(true).isCancelled());var launch=casts.launch(player);var old=contexts.get(player);
        contexts.put(player,new FishingService.Context(old.identity(),definition("future_fish","future_catch"),5,100,true));
        until(FishingSession.Phase.BATTLE);
        assertSame(launch.context().definition(),casts.launch(player).context().definition());
        assertEquals(EntityType.COD,casts.scene(player).fish().getEntityType());
    }
    @Test public void everyIdentityChangeBeforeWaterCancelsAndRetiresTicket() {
        for(int changed=0;changed<4;changed++) {
            var original=contexts.get(player);assertTrue(use(true).isCancelled());var ticket=casts.launch(player);var id=original.identity();
            var ids=new UUID[]{id.character(),id.connection(),id.lease(),id.rodInstance()};ids[changed]=UUID.randomUUID();
            contexts.put(player,new FishingService.Context(new FishingSession.Identity(id.player(),ids[0],ids[1],ids[2],ids[3]),original.definition(),5,10,true));
            tick(1);assertFalse(casts.casting(player));assertEquals(0,service.activeCount());
            contexts.put(player,original);assertFalse(service.matches(player,ticket));
        }
        assertEquals(0,store.commits());
    }
    @Test public void heldItemChangeWithoutCacheUpdateStillCancelsBeforeWater() {
        use(true);var ticket=casts.launch(player);player.getInventory().setItemStack(0,ItemStack.of(Material.STICK));tick(1);
        assertFalse(casts.casting(player));assertFalse(service.matches(player,ticket));assertEquals(0,service.activeCount());
    }
    @Test public void firstWaitingRightClickRetractsAndBlockedRetractCleansUp() {
        use(true);until(FishingSession.Phase.WAITING);assertTrue(use(true).isCancelled());
        assertEquals(FishingCastController.Phase.RETRACTING,casts.phase(player));
        Pos hook=casts.hook(player);instance.setBlock(hook.blockX(),hook.blockY(),hook.blockZ(),Block.STONE);
        tick(12);assertFalse(casts.casting(player));assertEquals(0,service.activeCount());assertEquals(0,store.commits());
    }
    @Test public void combatRegistrationFailureClosesSceneAndEntitiesImmediately() {
        use(true);reelToHanging();var fish=casts.scene(player).fish();combat.fail=true;
        assertTrue(use(true).isCancelled());assertEquals(1,errors.size());assertTrue(errors.removeFirst() instanceof IllegalStateException);
        assertTrue(use(false).isCancelled());assertTrue(fish.isRemoved());assertFalse(casts.casting(player));assertEquals(0,service.activeCount());assertEquals(0,store.commits());
    }
    @Test public void synchronousDefeatDuringCombatRegistrationStillClosesReturnedHandle() throws Exception {
        use(true);reelToHanging();combat.instant=true;use(true);
        for(var save:saves)save.get(5,TimeUnit.SECONDS);
        assertEquals(1,combat.closed);assertFalse(casts.casting(player));assertEquals(1,store.commits());
    }
    @Test public void reentrantOrdinaryInputAndExceptionNeverRepeatPhysicalEffect() {
        FishingInputRouter[] holder=new FishingInputRouter[1];int[] count={0};
        holder[0]=new FishingInputRouter(casts,input->{count[0]++;assertEquals(FishingInputRouter.Result.IN_FLIGHT,holder[0].route(input));throw new IllegalStateException("fixture ordinary failure");});
        var input=new FishingInputRouter.Input(player,UUID.randomUUID(),FishingInputRouter.Kind.LEFT,PlayerHand.MAIN,npc);
        assertThrows(IllegalStateException.class,()->holder[0].route(input));
        assertEquals(FishingInputRouter.Result.FISHING,holder[0].route(input));assertEquals(1,count[0]);
    }
    @Test public void releasedFishThatTouchedWaterCannotBeKilledAfterMovingBackToDryLand() throws Exception {
        use(true);reelToHanging();use(true);var scene=casts.scene(player);var fish=scene.fish();
        Pos hanging=fish.getPosition();instance.setBlock(hanging.blockX(),63,hanging.blockZ(),Block.WATER.withProperty("level","7"));
        for(int n=0;n<10 && !scene.observe().fishTouchesWater();n++)tick(1);
        assertTrue(scene.observe().fishTouchesWater());
        fish.refreshPosition(new Pos(7.5,64.5,4));assertTrue(scene.observe().fishTouchesWater());
        gesture=UUID.randomUUID();events.call(new EntityAttackEvent(player,fish));tick(1);
        assertEquals(0,store.commits());assertEquals(0,service.activeCount());assertTrue(fish.isRemoved());
    }
    @Test public void invalidLaunchValuesAreRejectedBeforeAnyHookOrTask() {
        var current=contexts.get(player);
        contexts.put(player,new FishingService.Context(current.identity(),current.definition(),Double.NaN,10,true));
        assertFalse(use(true).isCancelled());assertFalse(casts.casting(player));
        contexts.put(player,new FishingService.Context(current.identity(),current.definition(),5,Double.POSITIVE_INFINITY,true));
        assertFalse(use(true).isCancelled());assertFalse(casts.casting(player));
    }

    @Test public void instanceChangeDuringFlightRetiresLaunchWithoutOpeningFishScene() throws Exception {
        use(true);var launch=casts.launch(player);var original=player.getPosition();
        var other=MinecraftServer.getInstanceManager().createInstanceContainer();other.loadChunk(0,0).get(5,TimeUnit.SECONDS);other.enableAutoChunkLoad(false);
        try {
            player.setInstance(other,original).get(5,TimeUnit.SECONDS);tick(1);
            assertFalse(casts.casting(player));assertFalse(service.matches(player,launch));assertEquals(0,service.activeCount());assertEquals(0,store.commits());
        } finally {if(player.getInstance()!=instance)player.setInstance(instance,original).join();MinecraftServer.getInstanceManager().unregisterInstance(other);}
    }

    @Test public void npcSelectedBeforeFirstUseWinsNewCastAndStillRunsOnce() {
        focused=npc;assertTrue(use(true).isCancelled());events.call(new PlayerEntityInteractEvent(player,npc,PlayerHand.MAIN,Vec.ZERO));
        assertEquals(1,npcUses);assertFalse(casts.casting(player));assertEquals(0,service.launchCount(player));
    }
    @Test public void actualHandMismatchDoesNotRetainUnusedLaunchTickets() {
        player.getInventory().setItemStack(0,ItemStack.of(Material.STICK));
        for(int n=0;n<100;n++)use(true);
        assertEquals(0,service.launchCount(player));assertFalse(casts.casting(player));
    }

    @Test public void contextFailureAfterSceneSpawnLeavesNoUnownedFishOrHook() {
        failNextContextAfterFishSpawn=true;use(true);
        for(int n=0;n<100 && errors.isEmpty();n++)tick(1);
        assertEquals(1,errors.size());Throwable reported=errors.removeFirst();
        while(reported.getCause()!=null)reported=reported.getCause();
        assertTrue("unexpected scheduler failure: "+reported,reported instanceof IllegalStateException);
        assertEquals("fixture context changed while entering water",reported.getMessage());
        assertFalse(casts.casting(player));assertEquals(0,service.activeCount());assertEquals(0,store.commits());
        assertTrue(instance.getEntities().stream().noneMatch(e->e.getEntityType()==EntityType.COD || e.getEntityType()==EntityType.ITEM_DISPLAY));
    }


    @Test public void nativeCombatContinuesFromReleasingFishThroughExactlyOneCatchRequest() throws Exception {
        combatBackend = new NativeFishingCombat(entity -> null);
        assertTrue(use(true).isCancelled());
        reelToHanging();
        var fish = (CombatMob) casts.scene(player).fish();
        assertFalse(fish.damage(Damage.fromPlayer(player, 1_000)));
        assertTrue(use(true).isCancelled());
        assertTrue(fish.canBeAttackedBy(player));
        var old = contexts.get(player);
        var id = old.identity();
        contexts.put(player,new FishingService.Context(new FishingSession.Identity(id.player(),id.character(),
                id.connection(),id.lease(),null),old.definition(),5,10,false));
        player.getInventory().setItemStack(0,ItemStack.of(Material.IRON_SWORD));
        assertTrue(fish.damage(Damage.fromPlayer(player, 1_000)));
        assertFalse(fish.damage(Damage.fromPlayer(player, 1_000)));
        for (var save : saves) save.get(5,TimeUnit.SECONDS);
        assertEquals(1,store.commits());
        assertEquals("river_cod", store.last().fish().id());
        assertFalse(casts.casting(player));
        assertTrue(fish.isRemoved());
    }
}
