// Benchmark-only: actual loopback packet -> fixture binding -> SkillCasting -> approved plan.
// Does not claim the Dev2 ActionRing/SkillActions/session/REST path is under measurement.
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Event;
import jdk.jfr.Name;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.player.*;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.instance.ChunkLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;

final class SplitCombatLoad {
    private static final String LOOPBACK = "127.0.0.1";
    private static final Pos CENTER = new Pos(8,64,8);
    private static final Map<String,Double> STATS = Map.of("MAX_MANA",2000d,"MAX_ENERGY",100d);
    private static final SkillDefinition DEFINITION = new SkillDefinition(JsonParser.parseString(
            "{\"id\":\"mage_heal_aura\",\"implementationId\":\"mage_heal_aura\"}").getAsJsonObject());
    private static final SkillDefinition.Resolved EFFECT = new SkillDefinition.Resolved(
            new com.google.gson.JsonObject(), Map.of(), Set.of(), 6, 30,
            Map.of(SkillDefinition.Resource.MANA, 2d));

    @Name("astralrecord.SplitCombatMeasurement")
    static final class Window extends Event {}

    public static void main(String[] a) throws Exception {
        if (a.length != 6) throw new IllegalArgumentException("server|client SHARED_DIR CLIENTS MOBS WARM_SECONDS SAMPLE_SECONDS");
        var dir=Path.of(a[1]).toRealPath();
        if (!Files.isDirectory(dir)) throw new IllegalArgumentException("Private shared directory required");
        int count=bounded(a[2],1,200), mobs=bounded(a[3],1,300), warm=bounded(a[4],0,180), seconds=bounded(a[5],2,300);
        switch (a[0]) {
            case "server" -> server(dir,count,mobs,warm,seconds);
            case "client" -> client(dir,count,warm,seconds);
            default -> throw new IllegalArgumentException("Expected server or client");
        }
    }

    private static void server(Path dir,int count,int mobCount,int warm,int seconds) throws Exception {
        var server=MinecraftServer.init();
        MinecraftServer.setCompressionThreshold(0);
        var active=ChallengeLoad.approvedHeal();
        var world=MinecraftServer.getInstanceManager().createInstanceContainer(ChunkLoader.noop());
        world.setGenerator(unit->{});
        world.loadChunk(0,0).get(8,TimeUnit.SECONDS);
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) world.setBlock(x,63,z,Block.STONE);
        var states=new ConcurrentHashMap<Player,SkillCasting>();
        var measuring=new AtomicBoolean();
        var ticks=new ConcurrentLinkedQueue<Double>();
        var requested=new LongAdder(); var completed=new LongAdder(); var mobHits=new LongAdder(); var manaDebits=new LongAdder();
        var casters=ConcurrentHashMap.<UUID>newKeySet();
        var handler=MinecraftServer.getGlobalEventHandler();
        handler.addListener(AsyncPlayerConfigurationEvent.class,e->{
            e.setSpawningInstance(world);
            e.getPlayer().setRespawnPoint(CENTER);
        });
        handler.addListener(PlayerSpawnEvent.class,e->{
            if (!e.isFirstSpawn()) return;
            var p=e.getPlayer();
            p.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000d);
            p.setHealth(500f);
            states.put(p,new SkillCasting());
        });
        handler.addListener(PlayerDisconnectEvent.class,event->states.remove(event.getPlayer()));
        handler.addListener(PlayerTickEvent.class,e->{
            var state=states.get(e.getPlayer());
            if (state!=null) state.tick(e.getPlayer(),STATS,null);
        });
        handler.addListener(PlayerPacketEvent.class,e->{
            if (e.isCancelled() || !(e.getPacket() instanceof ClientPunchPacket)) return;
            var p=e.getPlayer(); var state=states.get(p);
            if (state==null || p.getInstance()!=world) return;
            e.setCancelled(true);
            if (measuring.get()) requested.increment();
            // Queue on Minestom's game scheduler instead of doing skill work on the input thread.
            MinecraftServer.getSchedulerManager().scheduleNextTick(()->{
                if (!p.isOnline() || states.get(p)!=state) return;
                double before=state.vitals().mana();
                state.start(p,DEFINITION,EFFECT,STATS,()->p.isOnline() && p.getInstance()==world,
                        ()->ChallengeLoad.skillEffects.executeActive(p,active,EFFECT.params(),STATS,Set.of(),
                                state::recoverEnergy,state::recoverMana,p::isOnline,null,()->true,false,id->null),
                        result->{
                            if (result!=SkillCasting.Result.ACCEPTED || !measuring.get()) return;
                            if (Math.abs(before-state.vitals().mana()-2d)>1.0e-6)
                                throw new AssertionError("Missing mana debit");
                            completed.increment(); manaDebits.increment(); casters.add(p.getUuid());
                        });
            });
        });
        handler.addListener(EntityDamageEvent.class,e->{
            if (measuring.get() && !e.isCancelled() && e.getEntity() instanceof Player
                    && e.getDamage().getAttacker() instanceof CombatMob && e.getDamage().getAmount()>0)
                mobHits.increment();
        });
        handler.addListener(ServerTickMonitorEvent.class,e->{
            if (measuring.get()) ticks.add(e.getTickMonitor().getTickTime());
        });
        var mobs=new ArrayList<CombatMob>();
        try {
            server.start(new InetSocketAddress(LOOPBACK,0));
            for(int i=0;i<mobCount;i++){
                var definition=JsonParser.parseString("""
                    {"id":"fixture_mob","name":"Split Load","entityType":"ZOMBIE","level":1,"category":"ENEMY",
                     "baseStats":[{"status":"MAX_HEALTH","value":300},{"status":"ATTACK","value":2},{"status":"ACCURACY","value":100}],
                     "ai":{"targeting":{"aggroRange":18},"combat":{"normalAttack":{"range":4,"intervalTicks":20}}}}
                    """).getAsJsonObject();
                var pos=CENTER.add((i%6-2)*.35,0,2+(i/6%6)*.30);
                var mob=CombatMob.challenge(definition,1,pos,p->p.getInstance()==world,
                        ignored->CombatDefense.NONE,null,1,1,0,0);
                mob.setInstance(world,pos).get(8,TimeUnit.SECONDS);
                mobs.add(mob);
            }
            signal(dir,"endpoint",Integer.toString(MinecraftServer.getServer().getPort()));
            await(dir,"ready",40);
            if (states.size()!=count || ChallengeLoad.online()!=count) throw new AssertionError("Wrong real player population");
            Thread.sleep(warm*1000L);
            long cpu0=ChallengeLoad.os.getProcessCpuTime(), gc0=ChallengeLoad.gc(), t0=System.nanoTime();
            var window=new Window(); window.begin(); measuring.set(true);
            Thread.sleep(seconds*1000L);
            measuring.set(false); window.end(); window.commit();
            double wall=(System.nanoTime()-t0)/1e9;
            long cpu=ChallengeLoad.os.getProcessCpuTime()-cpu0, gc=ChallengeLoad.gc()-gc0;
            List<Double> ms=ticks.stream().sorted().toList();
            if (ms.isEmpty() || requested.sum()==0 || casters.size()!=count || mobHits.sum()==0
                    || mobs.stream().anyMatch(CombatMob::isRemoved) || ChallengeLoad.online()!=count)
                throw new AssertionError("Incomplete sample packets="+requested+" finished="+completed+" casters="+casters.size()+" mobHits="+mobHits+" ticks="+ms.size());
            System.out.printf(Locale.ROOT,"SPLIT_SERVER pid=%d players=%d mobs=%d wall=%.3f ticks=%d TPS=%.2f p95=%.3f p99=%.3f max=%.3f over50=%d serverCores=%.3f gcCollectionMs=%d heapMiB=%.1f punches=%d completed=%d paid=%d activeCasters=%d mobToPlayerHits=%d%n",
                    ProcessHandle.current().pid(),count,mobCount,wall,ms.size(),ms.size()/wall,ChallengeLoad.p(ms,.95),ChallengeLoad.p(ms,.99),
                    ms.getLast(),ms.stream().filter(t->t>50).count(),cpu/1e9/wall,gc,
                    ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()/1048576d,requested.sum(),
                    completed.sum(),manaDebits.sum(),casters.size(),mobHits.sum());
            signal(dir,"done","ok");
            await(dir,"clients-closed",12);
            ChallengeLoad.awaitPlayers(0);
        } finally {
            for(var mob:mobs) mob.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
            MinecraftServer.stopCleanly();
        }
    }

    private static void client(Path dir,int count,int warm,int seconds) throws Exception {
        MinecraftServer.init(); // Protocol registries only; never starts a server listener.
        var clients=new ArrayList<ChallengeLoad.Client>();
        var sent=new LongAdder();
        try (var workers=Executors.newVirtualThreadPerTaskExecutor()) {
            ChallengeLoad.port=bounded(await(dir,"endpoint",45),1,65535);
            for(int i=0;i<count;i++) clients.add(new ChallengeLoad.Client(i));
            for(var c:clients) c.ready.get(20,TimeUnit.SECONDS);
            var tasks=new ArrayList<Future<?>>();
            for(var c:clients) tasks.add(workers.submit(()->{
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(warm+seconds+18L);
                Thread.sleep((c.slot*57L)%300L);
                while(!c.closed.get() && System.nanoTime()<limit && !Files.exists(dir.resolve("done"))){
                    c.send(ConnectionState.PLAY,new ClientPunchPacket()); sent.increment(); Thread.sleep(720);
                }
                return null;
            }));
            signal(dir,"ready",Integer.toString(count));
            await(dir,"done",warm+seconds+18);
            for(var task:tasks) task.get(3,TimeUnit.SECONDS);
            if (ChallengeLoad.deaths.get()!=0 || sent.sum()==0 || ChallengeLoad.bytes.sum()==0)
                throw new AssertionError("No valid client workload");
            System.out.printf("SPLIT_CLIENT pid=%d players=%d punches=%d frames=%d downWireBytes=%d moves=%d%n",
                    ProcessHandle.current().pid(),count,sent.sum(),ChallengeLoad.frames.sum(),
                    ChallengeLoad.bytes.sum(),ChallengeLoad.moves.sum());
        } finally {
            clients.forEach(ChallengeLoad.Client::close);
            signal(dir,"clients-closed","1");
            MinecraftServer.stopCleanly();
        }
    }

    private static int bounded(String value,int min,int max) {
        int parsed=Integer.parseInt(value.strip());
        if(parsed<min||parsed>max) throw new IllegalArgumentException("Out of range "+parsed);
        return parsed;
    }
    private static void signal(Path dir,String name,String value) throws Exception {
        var tmp=Files.createTempFile(dir,".signal-",".tmp");
        Files.writeString(tmp,value+"\n");
        Files.move(tmp,dir.resolve(name),StandardCopyOption.ATOMIC_MOVE);
    }
    private static String await(Path dir,String name,int seconds) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        var target=dir.resolve(name);
        while(!Files.exists(target) && System.nanoTime()<end) Thread.sleep(20);
        if(!Files.exists(target)) throw new TimeoutException(name);
        return Files.readString(target);
    }
}
