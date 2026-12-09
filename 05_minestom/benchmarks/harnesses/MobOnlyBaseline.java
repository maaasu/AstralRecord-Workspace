import java.lang.management.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import net.minestom.server.*;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.instance.*;
class MobOnlyBaseline {
  static final AtomicReference<List<Double>> TICKS = new AtomicReference<>();
  public static void main(String[] args) throws Exception {
    var process = (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
    var memories=ManagementFactory.getMemoryMXBean();
    var server=MinecraftServer.init();
    MinecraftServer.getGlobalEventHandler().addListener(ServerTickMonitorEvent.class, e -> {
       var samples=TICKS.get(); if(samples!=null) samples.add(e.getTickMonitor().getTickTime());
    });
    server.start(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));
    try{
      System.out.printf("java=%s protocol=%d version=%s processors=%d port=%d%n",Runtime.version(),
        MinecraftServer.PROTOCOL_VERSION, MinecraftServer.VERSION_NAME, process.getAvailableProcessors(),MinecraftServer.getServer().getPort());
      for(int n:new int[]{500,1000,2000,3000}) for(int regions:new int[]{1,10}){
        var worlds=new ArrayList<InstanceContainer>() ; var entities=new ArrayList<EntityCreature>();
        for(int i=0;i<regions;i++){
          var w=MinecraftServer.getInstanceManager().createInstanceContainer(ChunkLoader.noop());
          w.setGenerator(unit->{});
          w.loadChunk(0,0).get();
          worlds.add(w);
        }
        for(int i=0;i<n;i++){
          var mob=new EntityCreature(EntityType.ZOMBIE);
          mob.setNoGravity(true);
          mob.setAutoViewable(false);
          mob.setInstance(worlds.get(i%regions),new Pos((i%14)+0.05,64,((i/14)%14)+0.05)).get();
          entities.add(mob);
        }
        Thread.sleep(2200);
        long count=worlds.stream().mapToLong(w->w.getEntities().size()).sum();
        if(count!=n)throw new AssertionError("wrong entities "+count);
        if(MinecraftServer.getConnectionManager().getOnlinePlayerCount()!=0)throw new AssertionError("unexpected players");
        var data=Collections.synchronizedList(new ArrayList<Double>());
        long gcStart=gcMillis(), cpuStart=process.getProcessCpuTime(), t0=System.nanoTime();
        TICKS.set(data);
        Thread.sleep(4500);
        TICKS.set(null);
        double wallSeconds=(System.nanoTime()-t0)/1e9;
        long cpu=process.getProcessCpuTime()-cpuStart, gctime=gcMillis()-gcStart;
        List<Double> sorted;
        synchronized(data){sorted=new ArrayList<>(data);}
        Collections.sort(sorted);
        if(sorted.isEmpty())throw new AssertionError("No server ticks");
        System.out.printf(Locale.ROOT,"mobs=%d instances=%d players=0 packetBytes=0 tickSamples=%d TPS=%.2f p50=%.3fms p95=%.3fms p99=%.3fms cpuCores=%.3f gcMillis=%d heapUsedMiB=%.1f%n",
          n,regions,sorted.size(),sorted.size()/wallSeconds,p(sorted,.50),p(sorted,.95),p(sorted,.99),
          cpu/1e9/wallSeconds, gctime, memories.getHeapMemoryUsage().getUsed()/1048576d);
        entities.forEach(Entity::remove);
        for(var w:worlds){w.unloadChunk(0,0);MinecraftServer.getInstanceManager().unregisterInstance(w);}
        Thread.sleep(150);
      }
    }finally{MinecraftServer.stopCleanly();}
  }
  static long gcMillis(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x->Math.max(0,x.getCollectionTime())).sum();}
  static double p(List<Double> v,double q){return v.get(Math.max(0,(int)Math.ceil(v.size()*q)-1));}
}
