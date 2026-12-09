import java.io.*;
import java.lang.management.*;
import java.net.*;
import java.nio.file.Path;
import com.google.gson.*;
import dev.astralrecord.server.feature.challenge.*;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.infrastructure.scripting.ActivePrograms;
import dev.astralrecord.server.feature.skill.scripting.DefensePilotDeployment;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import net.minestom.server.entity.attribute.Attribute;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.minestom.server.*;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.*;
import net.minestom.server.event.player.*;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.instance.*;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.*;
import net.minestom.server.network.player.*;
import net.minestom.server.network.packet.*;
import net.minestom.server.network.packet.client.*;
import net.minestom.server.network.packet.client.common.*;
import net.minestom.server.network.packet.client.configuration.*;
import net.minestom.server.network.packet.client.handshake.*;
import net.minestom.server.network.packet.client.login.*;
import net.minestom.server.network.packet.client.play.*;
import net.minestom.server.network.packet.server.common.*;
import net.minestom.server.network.packet.server.configuration.*;
import net.minestom.server.network.packet.server.login.*;
import net.minestom.server.network.packet.server.play.*;
import dev.astralrecord.server.feature.challenge.ChallengeCatalog;
import dev.astralrecord.server.feature.challenge.ChallengeRuns;
import dev.astralrecord.server.feature.challenge.ChallengeType;

class ChallengeLoad {
  static volatile List<InstanceContainer> worlds=List.of();
  static final AtomicReference<List<Double>> TICKS=new AtomicReference<>();
  static final LongAdder bytes=new LongAdder(), frames=new LongAdder(), moves=new LongAdder();
  static final AtomicInteger deaths=new AtomicInteger();
  static int port;
  static final LongAdder casts=new LongAdder(), hurtReceipts=new LongAdder(), challengeSpawns=new LongAdder();
  static final Map<String,Double> support=Map.of("SUPPORT_POWER",0d,"HEALING_INCREASE",0d);
  static final SkillEffects skillEffects=new SkillEffects(p->support);
  static final JsonObject healParams=new JsonObject();
  static ActivePrograms.Program<SkillEffects.ActiveInvocation,SkillEffects.Execution> heal;
  static volatile boolean activeChallengeLoad;
  static ActivePrograms.Program<SkillEffects.ActiveInvocation,SkillEffects.Execution> approvedHeal() throws Exception {
    var path="/dev/astralrecord/server/infrastructure/scripting/seed/current.json";
    JsonArray descriptors;
    try(var in=ChallengeLoad.class.getResourceAsStream(path)){
      if(in==null)throw new IllegalStateException("Missing bundled script manifest");
      try(var reader=new InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8)){
        descriptors=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("entries");
      }
    }
    var fixture=new JsonArray();
    for(var descriptor:descriptors){
      var row=descriptor.getAsJsonObject();
      if(!row.get("kind").getAsString().equals("skill"))continue;
      var id=row.get("id").getAsString();
      var skill=new JsonObject();
      skill.addProperty("schemaVersion",1);skill.addProperty("id",id);skill.addProperty("implementationId",id);
      if(Set.of("paladin_defense_conversion","swordsman_shield_activate","mage_arcane_flow","paladin_guard_convert","hunter_spell_step",
          "adventurer_meditation","paladin_divine_chaser","phantom_archer_spectral_attunement",
          "wizard_prism_condition","wizard_burn_meteor_strike","wizard_lightning_strike","archer_air_shift","swordsman_bastion_strike","phantom_archer_wraith_step","phantom_archer_curse_weaving","wizard_spectral_orrery","administrator_shield_recharge","melee_dual_crest","archer_starweave_followup").contains(id)){
        var passive=new JsonObject();
        passive.addProperty("bindRequired",!id.equals("swordsman_shield_activate")&&!id.equals("archer_air_shift"));skill.add("passive",passive);
      }
      if(Set.of("sharpshooter_fire_arrow","sharpshooter_ice_arrow").contains(id)){
        boolean fire=id.equals("sharpshooter_fire_arrow");
        var params=JsonParser.parseString("""
            {"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,"inheritanceDurationTicks":2980}
            """).getAsJsonObject();
        params.addProperty("conditionChance",fire ? 24.5 : 50);
        params.addProperty("inheritedConditionChance",fire ? 25 : 50);
        params.addProperty("conditionDurationTicks",fire ? 100 : 40);
        skill.add("params",params);
      }
      if(id.equals("phantom_archer_shadow_stitch")){
        skill.add("params",JsonParser.parseString("""
            {"range":20,"damageRatio":2.6,"projectileSpeed":2.2,"projectileHitRadius":0.4,"conditionChance":70,"conditionTicks":100}
            """).getAsJsonObject());
      }
      if(id.equals("phantom_archer_soul_pierce")){
        skill.add("params",JsonParser.parseString("""
            {"range":24,"damageRatio":2.8,"projectileSpeed":2.6,"projectileHitRadius":0.45,
             "maxHits":4,"markDamageRatio":0.65,"conditionBonusRatio":0.4}
            """).getAsJsonObject());
      }
      if(id.equals("sharpshooter_spreading_ambition")){
        skill.add("params",JsonParser.parseString("""
            {"range":24,"projectileSpeed":1.6,"projectileHitRadius":0.6,"pelletCount":1,"spreadAngle":20,
             "damageRatio":2,"explosionDamageRatio":1,"explosionRadius":3,"maxExplosionTargets":6,"inheritanceDurationTicks":2980}
            """).getAsJsonObject());
      }
      if(id.equals("sharpshooter_thermal_break")){
        skill.add("params",JsonParser.parseString("""
            {"range":18,"projectileSpeed":1.8,"projectileHitRadius":0.6,"damageRatio":1.2,
             "statusBonusRatio":0.9,"inheritanceDurationTicks":2980}
            """).getAsJsonObject());
      }
      if(id.equals("sharpshooter_glacial_trap")){
        skill.add("params",JsonParser.parseString("""
            {"range":16,"radius":3,"maxTargets":5,"damageRatio":0.9,"conditionChance":35,
             "conditionTicks":40,"inheritanceDurationTicks":2980}
            """).getAsJsonObject());
      }
      if(id.equals("sharpshooter_phantom_shot")){
        skill.addProperty("maxLevel",10);
        skill.add("params",JsonParser.parseString("""
            {"range":16,"damageRatio":1.7,"projectileSpeed":1.8,"projectileHitRadius":1.1,"shotCount":3,"shotIntervalTicks":5,"successiveHitWindowTicks":40,"resourceRecoveryRatio":0.0,"inheritanceDurationTicks":2980}
            """).getAsJsonObject());
      }
      if(id.equals("sharpshooter_inheritance_mastery")){
        var passive=new JsonObject();passive.addProperty("bindRequired",true);skill.add("passive",passive);
        skill.addProperty("maxLevel",1);
        // Benchmark players never equip this passive; only validate one registered source in the mock master.
        skill.add("params",JsonParser.parseString("""
            {"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.5,
             "inheritanceBuffs":[{"buffId":"buff:hunter_arrow_rain_inheritance","durationConsumptionTicks":600,
             "sourceSkillId":"skill:hunter_arrow_rain"},
             {"buffId":"buff:sharpshooter_glacial_trap_inheritance","durationConsumptionTicks":600,
              "sourceSkillId":"skill:sharpshooter_glacial_trap","consumeSourceSkillResources":true},
             {"buffId":"buff:sharpshooter_thermal_break_inheritance","durationConsumptionTicks":600,
              "sourceSkillId":"skill:sharpshooter_thermal_break","consumeSourceSkillResources":true}]}
            """).getAsJsonObject());
      }
      if(id.equals("archer_starweave_followup")){
        skill.addProperty("resourceType","ENERGY"); skill.addProperty("resourceCost",0);
        skill.addProperty("cooldownTicks",120); skill.addProperty("maxLevel",5);
        var params = new JsonObject(); params.addProperty("range",30); params.addProperty("flightTicks",6);
        params.addProperty("followupRatio",.8); params.addProperty("comboBonusRatio",.4); skill.add("params",params);
        var levels=new JsonArray();
        for(int level=2;level<=5;level++){
          var rowLevel=new JsonObject(); rowLevel.addProperty("level",level);
          var deltas=new JsonObject(); deltas.addProperty("followupRatio",.1); rowLevel.add("paramDeltas",deltas); levels.add(rowLevel);
        }
        skill.add("levels",levels);
      }
      if(id.equals("melee_dual_crest")){
        skill.addProperty("resourceType","ENERGY");skill.addProperty("resourceCost",2);
        skill.addProperty("cooldownTicks",80);skill.addProperty("maxLevel",5);
        var params = new JsonObject();params.addProperty("hitThreshold",3);params.addProperty("hitIntervalTicks",10);
        params.addProperty("crestDurationTicks",120);params.addProperty("targetRange",7);params.addProperty("damageRatio",0.35);
        skill.add("params",params);
        var levels = new JsonArray();
        for(int level=2;level<=5;level++){
          var rowLevel=new JsonObject();rowLevel.addProperty("level",level);
          var deltas=new JsonObject();deltas.addProperty("damageRatio",0.05);rowLevel.add("paramDeltas",deltas);levels.add(rowLevel);
        }
        skill.add("levels",levels);
      }
      if(id.equals("administrator_shield_recharge")){
        var params=new JsonObject();params.addProperty("maxShield",30);
        params.addProperty("rechargeDelaySeconds",8);params.addProperty("rechargePercentPerSecond",2);
        skill.add("params",params);
      }
      if(id.equals("wizard_spectral_orrery")){
        skill.addProperty("resourceType","MANA");skill.addProperty("resourceCost",12);
        skill.addProperty("cooldownTicks",160);skill.addProperty("maxLevel",5);
      }
      if(id.equals("phantom_archer_curse_weaving")){
        var params=new JsonObject();params.addProperty("markBonusRatio",0.25);
        skill.add("params",params);
      }
      if(id.equals("phantom_archer_wraith_step")){
        var params=new JsonObject();params.addProperty("readyDurationTicks",120);
        params.addProperty("phantomDamageRatio",0.6);skill.add("params",params);
      }
      var item=new JsonObject();item.add("master",skill);fixture.add(item);
    }
    try(var deployed=DefensePilotDeployment.gameplay(Optional.empty())){
      MasterData data=deployed.createMasterData(resource->{
        if(resource.equals("master-data/health"))return JsonParser.parseString("""
            {"lastSeedRunId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","lastSeedRunStatus":"SUCCEEDED",
             "lastSucceededAt":"2026-12-07T00:00:00Z"}""");
        if(resource.startsWith("Skill/details?")){
          var page=new JsonObject();page.addProperty("generation","benchmark-fixture");page.addProperty("total",fixture.size());
          page.add("items",fixture.deepCopy());return page;
        }
        if(resource.startsWith("Item/details?")||resource.startsWith("Class/details?"))return JsonParser.parseString(
            "{\"generation\":\"benchmark-fixture\",\"total\":0,\"items\":[]}");
        if(resource.equals("Mob?category=NPC"))return new JsonArray();
        if(resource.equals("master-data/runtime-filebase"))return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        throw new IOException("Unexpected benchmark master request");
      });
      var master=data.refresh();
      var rules=Objects.requireNonNull(deployed.castRules(master),"Missing approved benchmark generation");
      var active=deployed.activePrograms().resolveCaptured(master,"mage_heal_aura",rules.active());
      if(active.route()!=ActivePrograms.Route.SCRIPTED)throw new IllegalStateException("Build must have scripted mage_heal_aura");
      return active.requireProgram();
    }
  }


  static final com.sun.management.OperatingSystemMXBean os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
  public static void main(String[] args) throws Exception {
    int[] clients=ints(args[0]), mobCounts=ints(args[1]), regions=ints(args[2]);
    int warm=Integer.parseInt(args[3]), seconds=Integer.parseInt(args[4]);
    if(args.length>5) heal=approvedHeal();
    var server=MinecraftServer.init();
    MinecraftServer.setCompressionThreshold(0);
    var handler=MinecraftServer.getGlobalEventHandler();
    handler.addListener(AsyncPlayerConfigurationEvent.class,e->{
      int slot=Integer.parseInt(e.getPlayer().getUsername().substring(5));
      e.setSpawningInstance(worlds.get(slot%worlds.size()));
      e.getPlayer().setRespawnPoint(new Pos(8+((slot%8)*.03),64,8));
    });
    handler.addListener(PlayerSpawnEvent.class,e->{
      if(e.isFirstSpawn() && args.length>5){
        e.getPlayer().getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000d);
        e.getPlayer().setHealth(500f);
      }
    });
    handler.addListener(PlayerTickEvent.class,e->{
      var p=e.getPlayer();
      if(activeChallengeLoad && p.getAliveTicks()%20 == Integer.parseInt(p.getUsername().substring(5))%20){
        if(skillEffects.executeActive(p,heal,healParams,support,Set.of(),ignored->{},ignored->{},
            p::isOnline,null,()->true,false,id->null).accepted())
          casts.increment();
      }
    });
    handler.addListener(ServerTickMonitorEvent.class,e->{
      var samples=TICKS.get();
      if(samples!=null)samples.add(e.getTickMonitor().getTickTime());
    });
    server.start(new InetSocketAddress("127.0.0.1",0));
    port=MinecraftServer.getServer().getPort();
    try {
      System.out.printf("JDK=%s MC=%s PROTOCOL=%d processors=%d no-compression=true, raw-Java-TCP-only%n",
        Runtime.version(),MinecraftServer.VERSION_NAME,MinecraftServer.PROTOCOL_VERSION,os.getAvailableProcessors());
      for(int n:clients)for(int count:regions){
        var layout=new ArrayList<InstanceContainer>();
        for(int i=0;i<count;i++){
          var world=MinecraftServer.getInstanceManager().createInstanceContainer(ChunkLoader.noop());
          world.setGenerator(unit->{});
          world.loadChunk(0,0).get();
          world.setBlock(8,63,8,Block.STONE);
          layout.add(world);
        }
        worlds=List.copyOf(layout);
        List<Client> sockets=new ArrayList<>();
        try{
          for(int i=0;i<n;i++){
            sockets.add(new Client(i));
            if(i%20==19) Thread.sleep(160);
          }
          for(var c:sockets)c.ready.get(20,TimeUnit.SECONDS);
          awaitPlayers(n);
          if(args.length>5){
            challenge(Integer.parseInt(args[5]),n,warm,seconds);
            continue;
          }
          for(int mobs:mobCounts){
            int beforeDeaths=deaths.get();
            var entities=new ArrayList<EntityCreature>();
            try{
              for(int i=0;i<mobs;i++){
                var mob=new EntityCreature(EntityType.ZOMBIE);
                mob.setNoGravity(true);
                mob.setInstance(layout.get(i%count),new Pos(.5+(i%15),64,.5+((i/15)%15))).get();
                entities.add(mob);
              }
              Thread.sleep(warm*1000L);
              long actual=layout.stream().flatMap(w->w.getEntities().stream()).filter(x->x instanceof EntityCreature).count();
              if(actual!=mobs)throw new AssertionError("Wrong mob count: "+actual);
              if(online()!=n)throw new AssertionError("Missing clients before sampling: "+online()+"/"+n);
              if(entities.stream().noneMatch(e->!e.getViewers().isEmpty()))throw new AssertionError("No real client sees a mob");
              var tick=Collections.synchronizedList(new ArrayList<Double>());
              long start=System.nanoTime(),c0=os.getProcessCpuTime(),g0=gc(),f0=frames.sum(),b0=bytes.sum(),m0=moves.sum();
              TICKS.set(tick);
              Thread.sleep(seconds*1000L);
              TICKS.set(null);
              double wall=(System.nanoTime()-start)/1e9;
              long cpu=os.getProcessCpuTime()-c0,b=bytes.sum()-b0,f=frames.sum()-f0,m=moves.sum()-m0,g=gc()-g0;
              if(online()!=n || beforeDeaths!=deaths.get())throw new AssertionError("Clients disconnected during sample");
              if(m==0||b==0||f==0||tick.isEmpty())throw new AssertionError("Empty measurement");
              List<Double> sorted;
              synchronized(tick){sorted=new ArrayList<>(tick);}
              Collections.sort(sorted);
              System.out.printf(Locale.ROOT,
                "players=%d mobs=%d instances=%d wall=%.3fs ticks=%d TPS=%.2f p50=%.3fms p95=%.3fms p99=%.3fms max=%.3fms cpuAggregateCores=%.3f gcMs=%d heapUsedMiB=%.1f downFrames=%d downWireBytes=%d upMovementFrames=%d%n",
                n,mobs,count,wall,sorted.size(),sorted.size()/wall,p(sorted,.50),p(sorted,.95),p(sorted,.99),sorted.getLast(),
                cpu/1e9/wall,g,ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()/1048576d,f,b,m);
            }finally{entities.forEach(Entity::remove);}
            Thread.sleep(400);
          }
        }finally{
          sockets.forEach(Client::close);
          awaitPlayers(0);
          for(var world:layout)MinecraftServer.getInstanceManager().unregisterInstance(world);
          worlds=List.of();
        }
      }
    }finally{MinecraftServer.stopCleanly();}
  }
  static void challenge(int groups, int players, int warm, int seconds)throws Exception{
    if(groups < 2 || players % groups != 0)throw new IllegalArgumentException("Uniform player groups required");
    var names=MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
        .sorted(Comparator.comparingInt(p->Integer.parseInt(p.getUsername().substring(5)))).toList();
    var runHandles=new ArrayList<ChallengeRuns.Run>();
    var mobs=new CopyOnWriteArrayList<CombatMob>();
    var acceptance=new LongAdder();
    var started=System.nanoTime();
    var runs=new ChallengeRuns(Path.of("."),null,new ChallengeRuns.Hooks(){
      public boolean isCurrent(Player p){return p.isOnline();}
      public CompletableFuture<? extends Entity> spawn(Instance instance,String id,int level,Pos pos){
        var master=JsonParser.parseString("""
          {"id":"fixture_mob","name":"Load Test","entityType":"ZOMBIE","level":1,"category":"%s",
          "baseStats":[{"status":"MAX_HEALTH","value":300},{"status":"ATTACK","value":2},{"status":"ACCURACY","value":100}],
          "ai":{"targeting":{"aggroRange":18},"combat":{"normalAttack":{"range":4,"intervalTicks":20}}}}
          """.formatted(id.startsWith("bench_boss_")?"BOSS":"ENEMY")).getAsJsonObject();
        var mob=CombatMob.challenge(master,level,pos,p->p.getInstance()==instance,ignored->CombatDefense.NONE,null,1,1,0,0);
        mobs.add(mob);
        return mob.setInstance(instance,pos).thenApply(ignored->{challengeSpawns.increment();return mob;});
      }
      public void resolved(ChallengeRuns.Run run,ChallengeRuns.Outcome outcome,List<Player> eligible){}
      public void started(ChallengeRuns.Run run){acceptance.increment();}
    });
    try{
      var futures=new ArrayList<CompletableFuture<ChallengeRuns.Run>>();
      int groupSize=players/groups;
      for(int i=0;i<groups;i++){
        var roster=List.copyOf(names.subList(i*groupSize,(i+1)*groupSize));
        boolean dungeon=i%2==0;
        var raw=JsonParser.parseString("""
          {"generation":{"roomCount":{"min":3,"max":3}},"encounter":{"mobsPerRoom":{"min":6,"max":6},
           "normalMobPool":[{"mobId":"fixture_normal","level":1,"weight":1}],"bossMobId":"fixture_boss","bossMobLevel":1}}
          """).getAsJsonObject();
        var entry=new ChallengeCatalog.Entrance("lobby",new Pos(8,64,8),5);
        var current=new ChallengeCatalog.Definition(dungeon?ChallengeType.DUNGEON:ChallengeType.BOSS,
          (dungeon?"bench_dungeon_":"bench_boss_")+i,"Bench challenge",entry,dungeon?null:"astral_observatory",
          dungeon?null:new Pos(0,70,0),dungeon?null:new Pos(6,70,0),1,groupSize,900,5,5,1,raw);
        futures.add(runs.start(current,UUID.nameUUIDFromBytes(("test-"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8)),roster,roster.getFirst()));
      }
      for(var f:futures)runHandles.add(f.get(45,TimeUnit.SECONDS));
      long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(22);
      while(acceptance.sum()!=groups && System.nanoTime()<until)Thread.sleep(50);
      if(acceptance.sum()!=groups)throw new IOException("Not all challenges reached running: "+acceptance.sum());
      if(runHandles.stream().map(r->r.instance().getUuid()).distinct().count()!=groups)throw new AssertionError("Shared challenge instance");
      for(var run:runHandles){
        if(run.state()!=ChallengeRuns.State.RUNNING)throw new AssertionError("Challenge not running");
        for(var member:run.members())if(member.getInstance()!=run.instance())throw new AssertionError("Wrong challenge instance");
        var room=runs.roomGuides(run).stream().filter(x->x.state().name().equals("AVAILABLE")).findFirst();
        if(room.isPresent()){
          var pos=room.get().position();
          for(var p:run.members())p.teleport(pos).get(8,TimeUnit.SECONDS);
          runs.moved(run.members().getFirst(),pos);
        }
      }
      activeChallengeLoad=true;
      Thread.sleep(warm*1000L);
      if(challengeSpawns.sum()<groups)throw new AssertionError("Not enough challenge spawns: "+challengeSpawns.sum());
      int aliveStart=(int)mobs.stream().filter(x->!x.isRemoved()).count(), bad=deaths.get();
      if(online()!=players)throw new AssertionError("Players missing before challenge sampling");
      long t0=System.nanoTime(),cpu0=os.getProcessCpuTime(),g0=gc(),casts0=casts.sum(),frames0=frames.sum(),bytes0=bytes.sum(), moves0=moves.sum();
      var samples=Collections.synchronizedList(new ArrayList<Double>());
      TICKS.set(samples);
      Thread.sleep(seconds*1000L);
      TICKS.set(null);
      double wall=(System.nanoTime()-t0)/1e9;
      long cpu=os.getProcessCpuTime()-cpu0,g=gc()-g0,c=casts.sum()-casts0, f=frames.sum()-frames0,b=bytes.sum()-bytes0,m=moves.sum()-moves0;
      if(online()!=players || bad!=deaths.get()||c<1||b<1||samples.isEmpty())throw new AssertionError("Incomplete challenge sample");
      List<Double> sorted;
      synchronized(samples){sorted=new ArrayList<>(samples);}
      Collections.sort(sorted);
      System.out.printf(Locale.ROOT,"ACTUAL_CHALLENGE_RUNS players=%d concurrent=%d boss=%d dungeon=%d mobsAliveAtSampleStart=%d totalFixtureSpawns=%d hostSkillCasts=%d preparationAndWarmSeconds=%.3f wall=%.3f TPS=%.2f p50=%.3f p95=%.3f p99=%.3f max=%.3f processCores=%.3f GCms=%d heapUsedMiB=%.1f downFrames=%d downWireBytes=%d upMovementFrames=%d%n",
        players,groups,groups/2,(groups+1)/2,aliveStart,challengeSpawns.sum(),c,(t0-started)/1e9,wall,sorted.size()/wall,
        p(sorted,.5),p(sorted,.95),p(sorted,.99),sorted.getLast(),cpu/1e9/wall,g,
        ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()/1048576d,f,b,m);
    }finally{
      activeChallengeLoad=false;
      runs.shutdown().get(20,TimeUnit.SECONDS);
      for(var run:runHandles)if(run.state()!=ChallengeRuns.State.CLOSED)throw new AssertionError("leaked challenge instance");
    }
  }

  static class Client implements AutoCloseable{
    final int slot;
    final Socket socket;
    final OutputStream output;
    final DataInputStream input;
    final CompletableFuture<Void> ready=new CompletableFuture<>();
    final AtomicBoolean closed=new AtomicBoolean();
    final Object sendLock=new Object();
    volatile int compression;
    volatile Pos anchor=new Pos(8,64,8);
    Client(int slot)throws IOException{
       this.slot=slot;
       socket=new Socket(); socket.connect(new InetSocketAddress("127.0.0.1",port),5000);
       socket.setSoTimeout(16000);
       socket.setTcpNoDelay(true);
       output=socket.getOutputStream();
       input=new DataInputStream(new BufferedInputStream(socket.getInputStream()));
       Thread.ofVirtual().start(this::read);
       Thread.ofVirtual().start(this::walk);
    }
    void read(){
      var state=ConnectionState.LOGIN;
      try {
        send(ConnectionState.HANDSHAKE,new ClientHandshakePacket(777,"127.0.0.1",port,ClientHandshakePacket.Intent.LOGIN));
        send(state,new ClientLoginStartPacket("Bench"+slot,UUID.randomUUID()));
        while(!closed.get()){
          byte[] frame=frame(input);
          frames.increment(); bytes.add(frame.length);
          var buffer=NetworkBuffer.wrap(frame,0,frame.length);
          buffer.registries(MinecraftServer.process().registries());
          var result=PacketReading.readServer(buffer,state,compression>0);
          if(!(result instanceof PacketReading.Result.Success<?> success))throw new IOException("Invalid packet "+result);
          Object packet=success.packets().getFirst().packet();
          if(packet instanceof SetCompressionPacket s)compression=s.threshold();
          if(packet instanceof LoginSuccessPacket){
            send(state,new ClientLoginAcknowledgedPacket());
            state=ConnectionState.CONFIGURATION;
            send(state,new ClientSettingsPacket(ClientSettings.DEFAULT));
          }
          if(packet instanceof SelectKnownPacksPacket)send(state,new ClientSelectKnownPacksPacket(List.of()));
          if(packet instanceof FinishConfigurationPacket){
            send(state,new ClientFinishConfigurationPacket());
            state=ConnectionState.PLAY;
          }
          if(packet instanceof KeepAlivePacket keep)send(state,new ClientKeepAlivePacket(keep.id()));
          if(packet instanceof ChunkBatchFinishedPacket)send(state,new ClientChunkBatchReceivedPacket(4f));
          if(packet instanceof PlayerPositionAndLookPacket pos){
            var cp=pos.position();
            anchor=new Pos(cp.x(),cp.y(),cp.z());
            send(state,new ClientTeleportConfirmPacket(pos.teleportId(),anchor));
            ready.complete(null);
          }
        }
      }catch(Throwable e){
        if(!closed.get()){
          ready.completeExceptionally(e);
          deaths.incrementAndGet();
          System.err.println("Probe client "+slot+": "+e);
        }
        close();
      }
    }
    void walk(){
      try{
        ready.get(30,TimeUnit.SECONDS);
        int steps=0;
        Thread.sleep((slot*17L)%200L);
        while(!closed.get()){
          var pos=anchor.add((steps++%2)*.015,0,0);
          send(ConnectionState.PLAY,new ClientPlayerPositionPacket(pos,true,false));
          moves.increment();
          Thread.sleep(250L);
        }
      }catch(Exception e){
        if(!closed.get()){
          deaths.incrementAndGet();
          System.err.println("Probe client movement "+slot+": "+e);
        }
        close();
      }
    }
    void send(ConnectionState state,ClientPacket packet)throws IOException{
      var wire=PacketWriting.allocateTrimmedPacket(state,packet,compression);
      var buffer=new byte[(int)wire.readableBytes()];
      wire.copyTo(wire.readIndex(),buffer,0,buffer.length);
      synchronized(sendLock){output.write(buffer);output.flush();}
    }
    @Override public void close(){if(closed.compareAndSet(false,true))try{socket.close();}catch(IOException ignored){}}
  }
  static byte[] frame(DataInputStream in)throws IOException{
    var hdr=new ByteArrayOutputStream();
    int n=0;
    for(int shift=0;shift<=21;shift+=7){
      int b=in.readUnsignedByte();hdr.write(b);n|=(b&127)<<shift;
      if((b&128)==0)break;
    }
    if(n<=0||n>2097152)throw new IOException("Bad frame "+n);
    var body=in.readNBytes(n);
    if(body.length!=n)throw new EOFException();
    hdr.writeBytes(body);
    return hdr.toByteArray();
  }
  static int[] ints(String arg){return Arrays.stream(arg.split(",")).mapToInt(Integer::parseInt).toArray();}
  static int online(){return MinecraftServer.getConnectionManager().getOnlinePlayerCount();}
  static void awaitPlayers(int n)throws Exception{
    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
    while(online()!=n && System.nanoTime()<end)Thread.sleep(20);
    if(online()!=n)throw new IOException("Online count "+online()+"/"+n);
  }
  static long gc(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(m->Math.max(0,m.getCollectionTime())).sum();}
  static double p(List<Double> a,double q){return a.get(Math.max(0,(int)Math.ceil(a.size()*q)-1));}
}
