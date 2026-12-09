import java.io.*;
import java.lang.management.*;
import java.net.*;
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

class TcpMobMatrix {
  static volatile List<InstanceContainer> worlds=List.of();
  static final AtomicReference<List<Double>> TICKS=new AtomicReference<>();
  static final LongAdder bytes=new LongAdder(), frames=new LongAdder(), moves=new LongAdder();
  static final AtomicInteger deaths=new AtomicInteger();
  static int port;
  static final com.sun.management.OperatingSystemMXBean os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
  public static void main(String[] args) throws Exception {
    int[] clients=ints(args[0]), mobCounts=ints(args[1]), regions=ints(args[2]);
    int warm=Integer.parseInt(args[3]), seconds=Integer.parseInt(args[4]);
    var server=MinecraftServer.init();
    MinecraftServer.setCompressionThreshold(0);
    var handler=MinecraftServer.getGlobalEventHandler();
    handler.addListener(AsyncPlayerConfigurationEvent.class,e->{
      int slot=Integer.parseInt(e.getPlayer().getUsername().substring(5));
      e.setSpawningInstance(worlds.get(slot%worlds.size()));
      e.getPlayer().setRespawnPoint(new Pos(8+((slot%8)*.03),64,8));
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
  static class Client implements AutoCloseable{
    final int slot;
    final Socket socket;
    final OutputStream output;
    final DataInputStream input;
    final CompletableFuture<Void> ready=new CompletableFuture<>();
    final AtomicBoolean closed=new AtomicBoolean();
    final Object sendLock=new Object();
    volatile int compression;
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
            send(state,new ClientTeleportConfirmPacket(pos.teleportId(),new Pos(cp.x(),cp.y(),cp.z())));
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
          var pos=new Pos(8+(slot%8)*.03+((steps++%2)*.015),64,8);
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
