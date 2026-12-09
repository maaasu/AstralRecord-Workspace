// Benchmark-only: actual loopback packet -> fixture binding -> SkillCasting -> approved plan.
// Does not claim the Dev2 ActionRing/SkillActions/session/REST path is under measurement.
import com.google.gson.JsonParser;
import com.sun.management.HotSpotDiagnosticMXBean;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.SkillCasting;
import dev.astralrecord.server.feature.skill.SkillDefinition;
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
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;

final class SplitCombatLoad {
    private static final String LOOPBACK = "127.0.0.1";
    private static final Pos CENTER = new Pos(8,64,8);
    private static final int DENSE_PLAYERS = 20, DENSE_MOBS = 500;
    private static final int DENSE_COLUMNS = 25, DENSE_ROWS = 20;
    private static final double DENSE_SPACING = .875;
    private static final double DENSE_AGGRO = 18;
    private static final float DENSE_HP = (float)Math.min(1024d,Attribute.MAX_HEALTH.maxValue());
    private static final Map<String,Double> STATS = Map.of("MAX_MANA",2000d,"MAX_ENERGY",100d);
    private static final SkillDefinition DEFINITION = new SkillDefinition(JsonParser.parseString(
            "{\"id\":\"mage_heal_aura\",\"implementationId\":\"mage_heal_aura\"}").getAsJsonObject());
    private static final SkillDefinition.Resolved EFFECT = new SkillDefinition.Resolved(
            new com.google.gson.JsonObject(), Map.of(), Set.of(), 6, 30,
            Map.of(SkillDefinition.Resource.MANA, 2d));

    @Name("astralrecord.SplitCombatMeasurement")
    static final class Window extends Event {}

    public static void main(String[] a) throws Exception {
        if (a.length == 1 && a[0].equals("check-dense-layout")) {
            var positions = densePositions();
            assertDenseStarts(positions);
            System.out.println("SPLIT_DENSE_LAYOUT seats=" + DENSE_PLAYERS + " uniqueMobs=" + positions.size());
            return;
        }
        if (a.length == 1 && a[0].equals("check-dense-health")) {
            if (DENSE_HP <= 0 || !needsRefill(10,10) || needsRefill(10,9.99)
                    || needsRefill(0,10) || needsRefill(10,0) || needsRefill(Double.NaN,10))
                throw new AssertionError("Invalid dense HP policy");
            System.out.printf(Locale.ROOT,"SPLIT_DENSE_HEALTH_CHECK hpCap=%.0f refill=only-before-predicted-lethal-mob-hit%n",DENSE_HP);
            return;
        }
        if (a.length == 2 && a[0].equals("check-dense-limits")) {
            verifyDenseLimits(a[1]);
            return;
        }
        boolean dense = a.length == 7 && a[6].equals("dense-500");
        if (a.length != 6 && !dense)
            throw new IllegalArgumentException("server|client SHARED_DIR CLIENTS MOBS WARM_SECONDS SAMPLE_SECONDS [dense-500]");
        var dir=Path.of(a[1]).toRealPath();
        if (!Files.isDirectory(dir)) throw new IllegalArgumentException("Private shared directory required");
        int count=bounded(a[2],1,200), mobs=bounded(a[3],1,dense ? DENSE_MOBS : 300);
        int warm=bounded(a[4],0,180), seconds=bounded(a[5],2,300);
        if (dense) {
            if (count != DENSE_PLAYERS || mobs != DENSE_MOBS || warm < 30 || seconds < 60)
                throw new IllegalArgumentException("dense-500 requires 20 clients, 500 mobs, warm >= 30s and sample >= 60s");
            verifyDenseLimits(a[0]);
        }
        switch (a[0]) {
            case "server" -> server(dir,count,mobs,warm,seconds,dense);
            case "client" -> client(dir,count,warm,seconds,dense);
            default -> throw new IllegalArgumentException("Expected server or client");
        }
    }

    private static void server(Path dir,int count,int mobCount,int warm,int seconds,boolean dense) throws Exception {
        var server=MinecraftServer.init();
        MinecraftServer.setCompressionThreshold(0);
        var active=ChallengeLoad.approvedHeal();
        var world=MinecraftServer.getInstanceManager().createInstanceContainer(ChunkLoader.noop());
        world.setGenerator(unit->{});
        if (dense) {
            for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++)
                world.loadChunk(x,z).get(8,TimeUnit.SECONDS);
            for (int x=-16; x<32; x++) for (int z=-16; z<32; z++) world.setBlock(x,63,z,Block.STONE);
        } else {
            world.loadChunk(0,0).get(8,TimeUnit.SECONDS);
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) world.setBlock(x,63,z,Block.STONE);
        }
        var states=new ConcurrentHashMap<Player,SkillCasting>();
        var measuring=new AtomicBoolean();
        var warming=new AtomicBoolean();
        var deaths=new LongAdder();
        var warmRefills=new LongAdder(); var sampleRefills=new LongAdder();
        var warmHealed=new DoubleAdder(); var sampleHealed=new DoubleAdder();
        var runtimeFailure=new AtomicReference<Throwable>();
        if (dense) {
            var exceptions=MinecraftServer.getExceptionManager();
            var log=exceptions.getExceptionHandler();
            exceptions.setExceptionHandler(error->{
                runtimeFailure.compareAndSet(null,error);
                log.handleException(error);
            });
        }
        double warmElapsed=0d, sampleElapsed=0d;
        Throwable failure=null;
        var ticks=new ConcurrentLinkedQueue<Double>();
        var requested=new LongAdder(); var completed=new LongAdder(); var mobHits=new LongAdder(); var manaDebits=new LongAdder();
        var casters=ConcurrentHashMap.<UUID>newKeySet();
        var handler=MinecraftServer.getGlobalEventHandler();
        handler.addListener(AsyncPlayerConfigurationEvent.class,e->{
            e.setSpawningInstance(world);
            e.getPlayer().setRespawnPoint(dense ? denseSeat(Integer.parseInt(e.getPlayer().getUsername().substring(5))) : CENTER);
        });
        handler.addListener(PlayerSpawnEvent.class,e->{
            if (!e.isFirstSpawn()) return;
            var p=e.getPlayer();
            // Isolate throughput from fixture death. No production player stats are involved.
            p.getAttribute(Attribute.MAX_HEALTH).setBaseValue(dense ? DENSE_HP : 1_000);
            if (dense && p.getAttribute(Attribute.MAX_HEALTH).getValue()!=DENSE_HP)
                throw new IllegalStateException("Unexpected dense fixture HP cap");
            p.setHealth(dense ? DENSE_HP : 500f);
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
            if (e.isCancelled() || !(e.getEntity() instanceof Player player)
                    || !(e.getDamage().getAttacker() instanceof CombatMob) || e.getDamage().getAmount()<=0) return;
            boolean sampling=measuring.get();
            if (sampling) mobHits.increment();
            if (!dense || !needsRefill(player.getHealth(),e.getDamage().getAmount())) return;
            double restored=DENSE_HP-player.getHealth();
            if (restored<=0) return;
            player.setHealth(DENSE_HP); // Leave this real hit and its damage unchanged.
            if (sampling) { sampleRefills.increment(); sampleHealed.add(restored); }
            else if (warming.get()) { warmRefills.increment(); warmHealed.add(restored); }
        });
        handler.addListener(PlayerDeathEvent.class,e->{
            if (dense && measuring.get()) deaths.increment();
        });
        handler.addListener(ServerTickMonitorEvent.class,e->{
            if (measuring.get()) ticks.add(e.getTickMonitor().getTickTime());
        });
        var mobs=new ArrayList<CombatMob>();
        var denseStarts = dense ? densePositions() : List.<Pos>of();
        if (dense) assertDenseStarts(denseStarts);
        try {
            server.start(new InetSocketAddress(LOOPBACK,0));
            for(int i=0;i<mobCount;i++){
                var definition=JsonParser.parseString("""
                    {"id":"fixture_mob","name":"Split Load","entityType":"ZOMBIE","level":1,"category":"ENEMY",
                     "baseStats":[{"status":"MAX_HEALTH","value":300},{"status":"ATTACK","value":2},{"status":"ACCURACY","value":100}],
                     "ai":{"targeting":{"aggroRange":18},"combat":{"normalAttack":{"range":4,"intervalTicks":20}}}}
                    """).getAsJsonObject();
                var pos=dense ? denseStarts.get(i) : CENTER.add((i%6-2)*.35,0,2+(i/6%6)*.30);
                var mob=CombatMob.challenge(definition,1,pos,p->p.getInstance()==world,
                        ignored->CombatDefense.NONE,null,1,1,0,0);
                mob.setInstance(world,pos).get(8,TimeUnit.SECONDS);
                mobs.add(mob);
            }
            signal(dir,"endpoint",Integer.toString(MinecraftServer.getServer().getPort()));
            awaitPeer(dir,"ready","client-abort",40,dense);
            awaitPopulation(world,states,count,8);
            if (dense) System.out.printf(Locale.ROOT,
                    "SPLIT_DENSE_READY clients=%d spawnedMobs=%d warmSeconds=%d initialHp=%.0f%n",count,mobCount,warm,DENSE_HP);
            long warmStart=System.nanoTime(); warming.set(true);
            try { waitWindow(dir,"client-abort",warm,dense); }
            finally { warming.set(false); warmElapsed=(System.nanoTime()-warmStart)/1e9; }
            if (dense) assertDenseTracking(world, mobs, states, "before");
            long cpu0=ChallengeLoad.os.getProcessCpuTime(), gc0=ChallengeLoad.gc(), t0=System.nanoTime();
            var window=new Window(); window.begin(); measuring.set(true);
            try { waitWindow(dir,"client-abort",seconds,dense); }
            finally {
                measuring.set(false);
                sampleElapsed=(System.nanoTime()-t0)/1e9;
                window.end(); window.commit();
            }
            double wall=(System.nanoTime()-t0)/1e9;
            long cpu=ChallengeLoad.os.getProcessCpuTime()-cpu0, gc=ChallengeLoad.gc()-gc0;
            if (dense) {
                if (deaths.sum()!=0 || runtimeFailure.get()!=null)
                    throw new IllegalStateException("Invalid dense measurement: deaths="+deaths.sum(),runtimeFailure.get());
                assertDenseTracking(world,mobs,states,"after");
            }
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
            awaitPeer(dir,"clients-closed","client-abort",12,dense);
        } catch (Throwable original) {
            failure=original;
            if (dense) abort(dir,"server",original);
            throw original;
        } finally {
            if (dense) System.out.printf(Locale.ROOT,
                    "SPLIT_DENSE_HEALTH hpCap=%.0f initialHp=%.0f warmupRefills=%d warmupHealedHp=%.1f warmupRefillsPerMinute=%.2f measuredRefills=%d measuredHealedHp=%.1f measuredRefillsPerMinute=%.2f measurementDeaths=%d%n",
                    DENSE_HP,DENSE_HP,warmRefills.sum(),warmHealed.sum(),perMinute(warmRefills.sum(),warmElapsed),
                    sampleRefills.sum(),sampleHealed.sum(),perMinute(sampleRefills.sum(),sampleElapsed),deaths.sum());
            try {
                awaitPopulation(world,states,0,8);
                retireFixtureMobs(world,mobs);
                if (dense) System.out.println("SPLIT_DENSE_CLEANUP role=server worldPlayers=0 online=0 states=0");
            } catch (Throwable cleanup) {
                if (failure==null) failure=cleanup; else failure.addSuppressed(cleanup);
            } finally {
                try { MinecraftServer.stopCleanly(); }
                catch (Throwable stop) { if (failure==null) failure=stop; else failure.addSuppressed(stop); }
            }
            if (failure==null && runtimeFailure.get()!=null)
                failure=new IllegalStateException("Invalid dense run: Minestom runtime failure",runtimeFailure.get());
            if (failure!=null) {
                if (dense) abort(dir,"server",failure);
                rethrow(failure);
            }
        }
    }

    private static boolean needsRefill(double health,double damage) {
        return Double.isFinite(health) && Double.isFinite(damage) && health>0 && damage>0 && health<=damage;
    }

    private static double perMinute(long count,double elapsed) {
        return elapsed>0 ? count*60d/elapsed : 0d;
    }

    private static void retireFixtureMobs(Instance world,List<CombatMob> mobs) throws Exception {
        var receipts=new ArrayList<CompletableFuture<Void>>(mobs.size());
        for (var mob:mobs) {
            if (mob.isRemoved()) continue;
            var receipt=new CompletableFuture<Void>(); receipts.add(receipt);
            mob.scheduler().scheduleNextTick(()->{
                try {
                    if (Thread.currentThread()!=mob.acquirable().assignedThread())
                        throw new IllegalStateException("Fixture removal requires mob tick owner");
                    mob.remove();
                    receipt.complete(null);
                } catch (Throwable error) { receipt.completeExceptionally(error); }
            });
        }
        CompletableFuture.allOf(receipts.toArray(CompletableFuture[]::new)).get(8,TimeUnit.SECONDS);
        var unregister=new CompletableFuture<Void>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(()->{
            try {
                if (mobs.stream().anyMatch(mob->!mob.isRemoved() || mob.getInstance()==world)
                        || !world.getEntities().isEmpty())
                    throw new IllegalStateException("Fixture entities remain before instance unload");
                MinecraftServer.getInstanceManager().unregisterInstance(world);
                unregister.complete(null);
            } catch (Throwable error) { unregister.completeExceptionally(error); }
        });
        unregister.get(8,TimeUnit.SECONDS);
    }

    private static void rethrow(Throwable error) throws Exception {
        if (error instanceof Exception exception) throw exception;
        if (error instanceof Error fatal) throw fatal;
        throw new IllegalStateException(error);
    }

    private static void awaitPopulation(Instance world,Map<Player,SkillCasting> states,int count,int seconds) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        do {
            if (world.getPlayers().size()==count && ChallengeLoad.online()==count && states.size()==count
                    && Set.copyOf(world.getPlayers()).equals(Set.copyOf(states.keySet()))) return;
            Thread.sleep(20);
        } while (System.nanoTime()<deadline);
        throw new IllegalStateException("Fixture population mismatch expected="+count+" worldPlayers="+world.getPlayers().size()
                +" online="+ChallengeLoad.online()+" states="+states.size());
    }

    private static void abort(Path dir,String role,Throwable error) {
        try {
            if (Files.exists(dir.resolve(role+"-abort"))) return;
            System.err.printf("SPLIT_DENSE_ABORT role=%s error=%s%n",role,error);
            signal(dir,role+"-abort",error.toString());
        } catch (Exception marker) { error.addSuppressed(marker); }
    }

    private static void checkPeer(Path dir,String abort) throws Exception {
        if (Files.exists(dir.resolve(abort))) throw new IllegalStateException(abort+": "+Files.readString(dir.resolve(abort)));
    }

    private static String awaitPeer(Path dir,String name,String abort,int seconds,boolean dense) throws Exception {
        if (!dense) return await(dir,name,seconds);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        do {
            checkPeer(dir,abort);
            if (Files.exists(dir.resolve(name))) return Files.readString(dir.resolve(name));
            Thread.sleep(20);
        } while (System.nanoTime()<deadline);
        throw new TimeoutException(name);
    }

    private static void waitWindow(Path dir,String abort,int seconds,boolean dense) throws Exception {
        if (!dense) { Thread.sleep(seconds*1000L); return; }
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime()<deadline) {
            checkPeer(dir,abort);
            Thread.sleep(Math.clamp(TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()),1L,20L));
        }
        checkPeer(dir,abort);
    }

    private static void client(Path dir,int count,int warm,int seconds,boolean dense) throws Exception {
        MinecraftServer.init(); // Protocol registries only; never starts a server listener.
        var clients=new ArrayList<ChallengeLoad.Client>();
        var sent=new LongAdder();
        var workers=Executors.newVirtualThreadPerTaskExecutor();
        Throwable failure=null;
        try {
            ChallengeLoad.port=bounded(awaitPeer(dir,"endpoint","server-abort",45,dense),1,65535);
            for(int i=0;i<count;i++) clients.add(new ChallengeLoad.Client(i));
            for(var c:clients) c.ready.get(20,TimeUnit.SECONDS);
            var tasks=new ArrayList<Future<?>>();
            for(var c:clients) tasks.add(workers.submit(()->{
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(warm+seconds+18L);
                Thread.sleep((c.slot*57L)%300L);
                while(!c.closed.get() && System.nanoTime()<limit && !Files.exists(dir.resolve("done"))
                        && (!dense || !Files.exists(dir.resolve("server-abort")))){
                    c.send(ConnectionState.PLAY,new ClientPunchPacket()); sent.increment(); Thread.sleep(720);
                }
                return null;
            }));
            signal(dir,"ready",Integer.toString(count));
            awaitPeer(dir,"done","server-abort",warm+seconds+18,dense);
            for(var task:tasks) task.get(3,TimeUnit.SECONDS);
            if (ChallengeLoad.deaths.get()!=0 || sent.sum()==0 || ChallengeLoad.bytes.sum()==0)
                throw new AssertionError("No valid client workload");
            System.out.printf("SPLIT_CLIENT pid=%d players=%d punches=%d frames=%d downWireBytes=%d moves=%d%n",
                    ProcessHandle.current().pid(),count,sent.sum(),ChallengeLoad.frames.sum(),
                    ChallengeLoad.bytes.sum(),ChallengeLoad.moves.sum());
        } catch (Throwable original) {
            failure=original;
            if (dense) abort(dir,"client",original);
            throw original;
        } finally {
            try {
                clients.forEach(ChallengeLoad.Client::close);
                workers.shutdownNow();
                if (!workers.awaitTermination(4,TimeUnit.SECONDS)) throw new TimeoutException("Fixture input workers");
                signal(dir,"clients-closed","1");
                if (dense) System.out.printf("SPLIT_DENSE_CLEANUP role=client socketsClosed=%d inputWorkersStopped=true%n",clients.size());
            } catch (Throwable cleanup) {
                if (failure==null) failure=cleanup; else failure.addSuppressed(cleanup);
            } finally {
                try { MinecraftServer.stopCleanly(); }
                catch (Throwable stop) { if (failure==null) failure=stop; else failure.addSuppressed(stop); }
            }
            if (failure!=null) {
                if (dense) abort(dir,"client",failure);
                rethrow(failure);
            }
        }
    }

    private static List<Pos> densePositions() {
        var starts = new ArrayList<Pos>(DENSE_MOBS);
        // All 500 mobs have distinct floor positions in the same compact region.
        for (int z = 0; z < DENSE_ROWS; z++) for (int x = 0; x < DENSE_COLUMNS; x++)
            starts.add(CENTER.add((x - 12) * DENSE_SPACING, 0, (z - 9) * DENSE_SPACING));
        return List.copyOf(starts);
    }

    private static Pos denseSeat(int i) {
        if (i < 0 || i >= DENSE_PLAYERS) throw new IllegalArgumentException("Unexpected dense client slot");
        // Between rows and columns, avoiding both the mob centers and each other.
        return CENTER.add((i % 5 - 1.5) * DENSE_SPACING, 0, (i / 5 - 1.5) * DENSE_SPACING);
    }

    private static void assertDenseStarts(List<Pos> starts) {
        if (starts.size() != DENSE_MOBS || new HashSet<>(starts).size() != DENSE_MOBS)
            throw new IllegalStateException("Dense benchmark requires 500 unique mob coordinates");
        var seats = new HashSet<Pos>();
        for (int i = 0; i < DENSE_PLAYERS; i++) {
            var player = denseSeat(i);
            if (!seats.add(player) || starts.contains(player)
                    || starts.stream().anyMatch(mob -> mob.distanceSquared(player) > DENSE_AGGRO * DENSE_AGGRO))
                throw new IllegalStateException("Dense player placement leaves the shared combat region");
        }
    }

    private static void assertDenseTracking(net.minestom.server.instance.Instance world, List<CombatMob> mobs,
                                            Map<Player, SkillCasting> states, String phase) {
        var players = Set.copyOf(world.getPlayers());
        if (players.size() != DENSE_PLAYERS || ChallengeLoad.online() != DENSE_PLAYERS
                || !states.keySet().equals(players) || players.stream().anyMatch(p -> p.isDead() || !p.isOnline()))
            throw new IllegalStateException("Dense profile requires exactly 20 live clients in the shared world (" + phase + ")");
        if (mobs.size() != DENSE_MOBS || world.getEntities().stream().filter(CombatMob.class::isInstance).count() != DENSE_MOBS
                || mobs.stream().anyMatch(mob -> mob.isRemoved() || mob.isDead() || mob.getInstance() != world))
            throw new IllegalStateException("Dense profile requires 500 live CombatMob in the same world (" + phase + ")");
        int minTracking = players.stream().mapToInt(viewer ->
            (int) mobs.stream().filter(mob -> mob.getViewers().contains(viewer)).count()).min().orElse(0);
        if (minTracking != DENSE_MOBS)
            throw new IllegalStateException("Dense profile tracking " + phase + ": min " + minTracking + "/500 per player");
        System.out.printf("SPLIT_DENSE_GUARD phase=%s clients=%d liveMobs=%d minTrackedPerClient=%d%n",
            phase, players.size(), mobs.size(), minTracking);
    }

    private static void verifyDenseLimits(String role) throws Exception {
        if (!role.equals("server") && !role.equals("client")) throw new IllegalArgumentException("Unknown benchmark role");
        // taskset's kernel affinity, not only the processor count advertised to Java.
        var affinity = Files.readAllLines(Path.of("/proc/self/status")).stream()
                .filter(line -> line.startsWith("Cpus_allowed_list:")).findFirst().orElseThrow().split(":",2)[1].strip();
        var expected = System.getProperty("astralrecord.splitDense.affinity");
        int declaredCpus = Integer.getInteger("astralrecord.splitDense.cpuCount", 0);
        long expectedHeap = (role.equals("server") ? 1024L : 512L) * 1_048_576;
        var runtime = Runtime.getRuntime();
        var hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        long configuredHeap = Long.parseLong(hotSpot.getVMOption("MaxHeapSize").getValue());
        if (!affinity.equals(expected) || declaredCpus < (role.equals("server") ? 2 : 1)
                || runtime.availableProcessors() != declaredCpus || configuredHeap != expectedHeap)
            throw new IllegalStateException("Invalid dense CPU/heap isolation for " + role + ": affinity=" + affinity
                    + ", processors=" + runtime.availableProcessors() + ", maxHeap=" + configuredHeap);
        System.out.printf("SPLIT_DENSE_LIMITS role=%s affinity=%s processors=%d maxHeapMiB=%d%n",
            role,affinity,runtime.availableProcessors(),configuredHeap/1_048_576);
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
