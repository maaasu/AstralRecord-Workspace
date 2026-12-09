package dev.astralrecord.server.feature.life.fishing.gui;

import java.util.*;
import java.util.function.*;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.*;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.*;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.*;

/** 釣り専用のpacket表示。実Entity/追加chunkを作らず、保存・入力・戦闘に関与しない。 */
public final class FishingPresentation implements AutoCloseable {
    private static final int MAX_VIEWERS=32,MAX_EFFECTS=128;
    private static final double RADIUS_SQUARED=64*64,BOBBER_EYE=2.31/16;
    private static final Particle LINE_PARTICLE=Particle.DUST.withProperties(TextColor.color(0x151515),.35f);
    private final Function<Player,FishingViewCapabilities> capabilities;
    private final BiPredicate<Player,Player> visible;
    private final Consumer<RuntimeException> failures;
    private final Map<Player,Owner> owners=new LinkedHashMap<>();
    private Task task;private int tick;private boolean closed;
    private static final class Owner {
        final Player player;final Instance instance;final Map<Player,Rig> rigs=new LinkedHashMap<>();final List<Effect> effects=new ArrayList<>();
        Owner(Player player){this.player=player;instance=player.getInstance();}
    }
    private static final class Token {boolean active=true;}
    private static final class Rig {
        final Token token=new Token();
        final FishingViewCapabilities mode;final List<Model> models=new ArrayList<>();List<Pos> required=List.of();int marker;Pos origin;FishingGeyserMarkers.Pose pose;
        Rig(FishingViewCapabilities mode){this.mode=mode;}
    }
    private static final class Model {
        final int id=Entity.generateId();final MetadataHolder metadata=new MetadataHolder(entries->{});
        final ItemDisplayMeta meta=new ItemDisplayMeta(null,metadata);Pos position;Vec scale;float[] rotation;boolean spawned;
        Model(Material material,String key) {
            meta.setHasNoGravity(true);meta.setDisplayContext(ItemDisplayMeta.DisplayContext.NONE);meta.setViewRange(2);
            meta.setPosRotInterpolationDuration(2);meta.setTransformationInterpolationDuration(2);
            meta.setItemStack(ItemStack.of(material).with(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of(),List.of(),List.of(key),List.of())));
        }
        List<ServerPacket> frame(Pos at,Vec scale,float[] rotation) {
            at=new Pos(at.x(),at.y(),at.z());
            List<ServerPacket> packets=new ArrayList<>();
            if(!spawned){packets.add(new SpawnEntityPacket(id,UUID.randomUUID(),EntityType.ITEM_DISPLAY,at,0,0,Vec.ZERO));spawned=true;}
            else if(!at.equals(position))packets.add(new EntityTeleportPacket(id,at,Vec.ZERO,0,false));
            position=at;
            if(!scale.equals(this.scale) || !Arrays.equals(rotation,this.rotation)) {
                meta.setTransformationInterpolationStartDelta(0);meta.setScale(scale);meta.setLeftRotation(rotation);
                this.scale=scale;this.rotation=rotation.clone();packets.add(new EntityMetaDataPacket(id,Map.copyOf(metadata.getEntries())));
            }
            return packets;
        }
    }
    private static final class Effect {
        final Pos origin;final int start,duration;final Map<Player,Model> models=new LinkedHashMap<>();final Map<Player,Integer> markers=new LinkedHashMap<>();
        final Map<Player,Token> tokens=new LinkedHashMap<>();final Map<Player,FishingViewCapabilities> modes=new LinkedHashMap<>();
        Effect(Pos origin,int start,int duration){this.origin=origin;this.start=start;this.duration=duration;}
    }
    public FishingPresentation(){this(FishingViewCapabilities::fallback,(viewer,owner)->viewer==owner || owner.getViewers().contains(viewer),failure->MinecraftServer.getExceptionManager().handleException(failure));}
    /** 能力と可視性はキャッシュ済みの実U3状態だけを渡す。ネットワーク照会をしない。 */
    public FishingPresentation(Function<Player,FishingViewCapabilities> capabilities,BiPredicate<Player,Player> visible,Consumer<RuntimeException> failures) {
        this.capabilities=Objects.requireNonNull(capabilities);this.visible=Objects.requireNonNull(visible);this.failures=Objects.requireNonNull(failures);
    }
    public FishingViewCapabilities capabilities(Player player){return Objects.requireNonNull(capabilities.apply(player));}
    private static boolean valid(Player player,Instance instance){return player.isOnline() && !player.isDead() && player.getInstance()==instance;}
    private static boolean loaded(Instance instance,Pos at){var chunk=instance.getChunkAt(at);return chunk!=null && chunk.isLoaded();}
    private Owner owner(Player player){
        if(closed || player.getInstance()==null || !valid(player,player.getInstance()))return null;
        Owner owner=owners.get(player);if(owner!=null && owner.instance!=player.getInstance()){clear(player);owner=null;}
        if(owner==null){owner=new Owner(player);owners.put(player,owner);ensureTask();}return owner;
    }
    private void ensureTask(){if(task==null)task=MinecraftServer.getSchedulerManager().buildTask(this::advance).delay(TaskSchedule.tick(1)).repeat(TaskSchedule.tick(1)).schedule();}
    private List<Player> audience(Owner owner,Pos center){
        List<Player> viewers=new ArrayList<>();
        if(valid(owner.player,owner.instance) && owner.player.getPosition().distanceSquared(center)<=RADIUS_SQUARED)viewers.add(owner.player);
        for(Player viewer:owner.instance.getPlayers()) {
            if(viewer==owner.player || viewers.size()>=MAX_VIEWERS)continue;
            try {if(valid(viewer,owner.instance) && viewer.getPosition().distanceSquared(center)<=RADIUS_SQUARED && visible.test(viewer,owner.player))viewers.add(viewer);}
            catch(RuntimeException failure){report(failure);}
        }
        return viewers;
    }
    /** 2tick毎の描画。座標/たるみを受け取り、ゲーム判定へ値を返さない。 */
    public synchronized void castFrame(Player player,Pos physicalTip,Pos hook,double lineLength,boolean taut) {
        if(!finite(physicalTip) || !finite(hook) || !Double.isFinite(lineLength) || lineLength<=0)return;
        Owner owner=owner(player);if(owner==null)return;
        Pos tip=displayTip(player,false);if(!loaded(owner.instance,tip) || !loaded(owner.instance,hook)){clearRig(owner);return;}
        if(tip.distanceSquared(hook)<1e-10){clearRig(owner);return;}
        Vec delta=vector(hook).sub(vector(physicalTip));double horizontal=Math.hypot(delta.x(),delta.z());
        double sag=taut?0:Math.min(.35,Math.min(horizontal*.05,Math.max(0,lineLength-delta.length())*.5));
        Set<Player> viewers=new LinkedHashSet<>(audience(owner,tip));
        for(var iterator=owner.rigs.entrySet().iterator();iterator.hasNext();){var entry=iterator.next();if(!viewers.contains(entry.getKey())){destroyRig(owner,entry.getKey(),entry.getValue());iterator.remove();}}
        for(Player viewer:viewers) {
            Rig rig=owner.rigs.get(viewer);
            try {
                var mode=capabilities(viewer);
                if(rig!=null && !rig.mode.equals(mode)){destroyRig(owner,viewer,rig);owner.rigs.remove(viewer);rig=null;}
                if(rig==null){rig=new Rig(mode);owner.rigs.put(viewer,rig);}
                if(mode.client()==FishingViewCapabilities.Client.JAVA)javaFrame(viewer,owner,rig,tip,hook,sag);
                else if(mode.bedrockMarkers())bedrockFrame(viewer,owner,rig,tip,hook,sag);
                else fallbackLine(viewer,owner,rig,tip,hook,sag);
            } catch(RuntimeException failure){Rig current=owner.rigs.remove(viewer);if(current!=null)destroyRig(owner,viewer,current);if(rig!=null && rig!=current)destroyRig(owner,viewer,rig);report(failure);}
        }
    }
    private static boolean finite(Pos at){return Double.isFinite(at.x()) && Double.isFinite(at.y()) && Double.isFinite(at.z());}
    static Pos displayTip(Player player,boolean adjusted){
        Pos eye=player.getPosition().add(0,player.getEyeHeight(),0);boolean left=player.getSettings().mainHand()==MainHand.LEFT;
        double side=adjusted?(left?.315:.410):.375,up=adjusted?.305:-.23;
        double yaw=Math.toRadians(eye.yaw());Vec forward=eye.direction(),right=new Vec(-Math.cos(yaw),0,-Math.sin(yaw));
        Vec vertical=right.cross(forward);return eye.add(forward.mul(.8)).add(right.mul(left?-side:side)).add(vertical.mul(up));
    }
    private static Vec vector(Pos at){return new Vec(at.x(),at.y(),at.z());}
    private static Pos node(Pos tip,Pos hook,double sag,double progress){return tip.add(vector(hook).sub(vector(tip)).mul(progress)).add(0,-4*sag*progress*(1-progress)+progress*BOBBER_EYE,0);}
    private void javaFrame(Player viewer,Owner owner,Rig rig,Pos tip,Pos hook,double sag){
        while(rig.models.size()<11)rig.models.add(new Model(rig.models.isEmpty()?Material.TRIPWIRE_HOOK:Material.BLACK_CONCRETE,rig.models.isEmpty()?"fishing_hook":"fishing_line"));
        List<ServerPacket> packets=new ArrayList<>(rig.models.getFirst().frame(hook,new Vec(1,1,1),new float[]{0,0,0,1}));
        boolean adjusted=viewer==owner.player && rig.mode.javaRodTip();Vec correction=adjusted?vector(displayTip(owner.player,true)).sub(vector(tip)):Vec.ZERO;
        for(int index=0;index<10;index++){
            Pos start=node(tip,hook,sag,index/10d),end=node(tip,hook,sag,(index+1)/10d);float width=.025f;
            if(adjusted && index<3){start=start.add(correction.mul(weight(index)));end=end.add(correction.mul(weight(index+1)));width=new float[]{.009f,.013f,.018f}[index];}
            if(!loaded(owner.instance,start) || !loaded(owner.instance,end) || !loaded(owner.instance,start.add(vector(end).sub(vector(start)).mul(.5)))){destroyRig(owner,viewer,rig);owner.rigs.remove(viewer,rig);return;}
            Vec direction=vector(end).sub(vector(start));double length=direction.length();
            packets.addAll(rig.models.get(index+1).frame(start.add(direction.mul(.5)),new Vec(width,width,length+.01),rotation(direction)));
        }
        rig.required=rig.models.stream().map(model->model.position).toList();rigBundle(viewer,owner,rig,tip,packets);
    }
    private static double weight(int index){double progress=index/3d;return 1-progress*progress*(3-2*progress);}
    private static float[] rotation(Vec direction){
        if(direction.lengthSquared()<1e-10)return new float[]{0,0,0,1};Vec unit=direction.normalize();
        if(unit.z()<-.999999)return new float[]{0,1,0,0};double x=-unit.y(),y=unit.x(),w=1+unit.z(),length=Math.sqrt(x*x+y*y+w*w);
        return new float[]{(float)(x/length),(float)(y/length),0,(float)(w/length)};
    }
    private void bedrockFrame(Player viewer,Owner owner,Rig rig,Pos tip,Pos hook,double sag){
        Pos current=FishingGeyserMarkers.quantized(tip);
        if(!loaded(owner.instance,current)){destroyRig(owner,viewer,rig);owner.rigs.remove(viewer,rig);return;}
        long[] delta=rig.origin==null?new long[3]:FishingGeyserMarkers.delta(rig.origin,current);
        if(!FishingGeyserMarkers.fits(delta)){destroyRig(owner,viewer,rig);rig=new Rig(rig.mode);owner.rigs.put(viewer,rig);delta=new long[3];}
        rig.required=List.of(current,hook);
        List<ServerPacket> packets=new ArrayList<>();boolean fresh=rig.marker==0;
        if(fresh){rig.marker=Entity.generateId();packets.addAll(FishingGeyserMarkers.spawn(rig.marker,0,current));}
        else if(delta[0]!=0 || delta[1]!=0 || delta[2]!=0)packets.add(FishingGeyserMarkers.movement(rig.marker,delta));
        var pose=FishingGeyserMarkers.encode(current,hook,sag);if(fresh || !pose.equals(rig.pose))packets.addAll(FishingGeyserMarkers.pose(rig.marker,pose,current));
        if(!packets.isEmpty())rigBundle(viewer,owner,rig,tip,packets);rig.origin=current;rig.pose=pose;
    }
    private void fallbackLine(Player viewer,Owner owner,Rig rig,Pos tip,Pos hook,double sag){
        List<ServerPacket> packets=new ArrayList<>();
        for(int n=0;n<=10;n++){Pos at=node(tip,hook,sag,n/10d);if(loaded(owner.instance,at))packets.add(particle(LINE_PARTICLE,at,Vec.ZERO,1));}
        if(loaded(owner.instance,hook))packets.add(particle(Particle.DUST.withProperties(TextColor.color(0xff5050),.7f),hook,Vec.ZERO,1));
        rig.required=List.of(tip,hook);rigBundle(viewer,owner,rig,tip,packets);
    }
    /** 標準fallbackはサーバーpacketだけを検査でき、Geyser実表示は別途受入する。 */
    public synchronized void splash(Player player,Pos at){effect(player,at,1,10);}
    public synchronized void wake(Player player,Pos at){effect(player,at,2,6);}
    private void effect(Player player,Pos at,int style,int duration){
        if(!finite(at) || closed || owners.values().stream().mapToInt(o->o.effects.size()).sum()>=MAX_EFFECTS)return;
        Owner owner=owner(player);if(owner==null || !loaded(owner.instance,at))return;
        List<Player> viewers=audience(owner,at);if(viewers.isEmpty())return;
        Pos origin=at.add(0,.025,0);Effect effect=new Effect(origin,tick,duration);owner.effects.add(effect);
        for(Player viewer:viewers)try{
            var mode=capabilities(viewer);effect.tokens.put(viewer,new Token());effect.modes.put(viewer,mode);
            if(mode.client()==FishingViewCapabilities.Client.JAVA){Model model=new Model(Material.LIGHT_BLUE_CARPET,style==1?"fishing_splash":"fishing_wake");effect.models.put(viewer,model);effectBundle(viewer,owner,effect,model.frame(origin,new Vec(.45,1,.45),new float[]{0,0,0,1}));}
            else if(mode.bedrockMarkers()){int id=Entity.generateId();effect.markers.put(viewer,id);effectBundle(viewer,owner,effect,FishingGeyserMarkers.spawn(id,style,origin));}
            else effectBundle(viewer,owner,effect,List.of(particle(style==1?Particle.SPLASH:Particle.FISHING,origin,new Vec(.15,.02,.15),style==1?6:3)));
        }catch(RuntimeException failure){report(failure);}
    }
    private ParticlePacket particle(Particle particle,Pos at,Vec spread,int count){return new ParticlePacket(particle,at,spread,0,count);}
    private void rigBundle(Player viewer,Owner owner,Rig rig,Pos center,List<? extends ServerPacket> packets){
        enqueue(viewer,owner,rig.token,center,rig.mode,rig.required,packets,()->{destroyRig(owner,viewer,rig);owner.rigs.remove(viewer,rig);});
    }
    private void effectBundle(Player viewer,Owner owner,Effect effect,List<? extends ServerPacket> packets){
        enqueue(viewer,owner,effect.tokens.get(viewer),effect.origin,effect.modes.get(viewer),List.of(effect.origin),packets,()->removeEffectViewer(owner,effect,viewer));
    }
    private void enqueue(Player viewer,Owner owner,Token token,Pos center,FishingViewCapabilities mode,List<Pos> required,List<? extends ServerPacket> packets,Runnable invalid){
        if(packets.isEmpty())return;List<ServerPacket> snapshot=List.copyOf(packets);
        viewer.scheduler().scheduleNextTick(()->{synchronized(FishingPresentation.this){
            if(closed || !token.active)return;
            try {
                if(!valid(owner.player,owner.instance) || !valid(viewer,owner.instance) || viewer.getPosition().distanceSquared(center)>RADIUS_SQUARED
                        || viewer!=owner.player && !visible.test(viewer,owner.player) || !mode.equals(capabilities(viewer)) || !loaded(owner.instance,center) || !packetsLoaded(owner.instance,snapshot) || required.stream().anyMatch(at->!loaded(owner.instance,at))){invalid.run();return;}
                bundle(viewer,snapshot);
            } catch(RuntimeException failure){invalid.run();report(failure);}
        }});
    }
    private static boolean packetsLoaded(Instance instance,List<ServerPacket> packets){
        for(ServerPacket packet:packets){
            Pos at=packet instanceof SpawnEntityPacket spawn?spawn.position():packet instanceof EntityTeleportPacket move?move.position():packet instanceof ParticlePacket particle?new Pos(particle.x(),particle.y(),particle.z()):null;
            if(at!=null && !loaded(instance,at))return false;
        }
        return true;
    }
    private void bundle(Player viewer,List<? extends ServerPacket> packets){
        if(packets.isEmpty())return;
        synchronized(viewer.getPlayerConnection()){
            viewer.sendPacket(new BundlePacket());try{for(ServerPacket packet:packets)viewer.sendPacket(packet);}finally{viewer.sendPacket(new BundlePacket());}
        }
    }
    void failed(RuntimeException failure){report(failure);}
    private void report(RuntimeException failure){try{failures.accept(failure);}catch(RuntimeException ignored){ /* 診断も進行へ波及させない */ }}
    private void remove(Player viewer,Instance instance,List<Integer> ids){
        if(ids.isEmpty())return;List<Integer> snapshot=List.copyOf(ids);
        viewer.scheduler().scheduleNextTick(()->{if(viewer.isOnline())try{viewer.sendPacket(new DestroyEntitiesPacket(snapshot));}catch(RuntimeException failure){report(failure);}});
    }
    private void destroyRig(Owner owner,Player viewer,Rig rig){
        rig.token.active=false;
        // IDsはEntity.generateIdで全体に一意。同じ接続の旧instance表示も安全に削除する。
        List<Integer> ids=new ArrayList<>();for(Model model:rig.models)if(model.spawned)ids.add(model.id);if(rig.marker!=0)ids.add(rig.marker);remove(viewer,owner.instance,ids);
        rig.models.clear();rig.marker=0;rig.origin=null;rig.pose=null;
    }
    private void clearRig(Owner owner){owner.rigs.forEach((viewer,rig)->destroyRig(owner,viewer,rig));owner.rigs.clear();}
    private void removeEffectViewer(Owner owner,Effect effect,Player viewer){
        Token token=effect.tokens.remove(viewer);if(token!=null)token.active=false;effect.modes.remove(viewer);
        Model model=effect.models.remove(viewer);Integer marker=effect.markers.remove(viewer);List<Integer> ids=new ArrayList<>();
        if(model!=null && model.spawned)ids.add(model.id);if(marker!=null)ids.add(marker);remove(viewer,owner.instance,ids);
    }
    private void removeEffect(Owner owner,Effect effect){for(Player viewer:List.copyOf(effect.tokens.keySet()))removeEffectViewer(owner,effect,viewer);}
    public synchronized void clearWater(Player player){Owner owner=owners.get(player);if(owner!=null){for(Effect effect:owner.effects)removeEffect(owner,effect);owner.effects.clear();}}
    public synchronized void clear(Player player){Owner owner=owners.remove(player);if(owner!=null){clearRig(owner);for(Effect effect:owner.effects)removeEffect(owner,effect);}stopIdleTask();}
    private synchronized void advance(){
        tick++;
        for(Owner owner:List.copyOf(owners.values())){
            if(!valid(owner.player,owner.instance)){clear(owner.player);continue;}
            for(var iterator=owner.rigs.entrySet().iterator();iterator.hasNext();){var entry=iterator.next();Player viewer=entry.getKey();if(!valid(viewer,owner.instance)){destroyRig(owner,viewer,entry.getValue());iterator.remove();}}
            for(var iterator=owner.effects.iterator();iterator.hasNext();){Effect effect=iterator.next();int age=tick-effect.start;
                if(age>=effect.duration){removeEffect(owner,effect);iterator.remove();}
                else if(age==1)new LinkedHashMap<>(effect.models).forEach((viewer,model)->{if(valid(viewer,owner.instance))try{model.meta.setTransformationInterpolationDuration(effect.duration-1);effectBundle(viewer,owner,effect,model.frame(effect.origin,new Vec(1,1,1),new float[]{0,0,0,1}));}catch(RuntimeException failure){report(failure);}});
            }
            if(owner.rigs.isEmpty() && owner.effects.isEmpty())owners.remove(owner.player);
        }
        stopIdleTask();
    }
    private void stopIdleTask(){if(owners.isEmpty() && task!=null){task.cancel();task=null;}}
    public synchronized int activeOwners(){return owners.size();}
    public synchronized int activeEffects(){return owners.values().stream().mapToInt(owner->owner.effects.size()).sum();}
    public synchronized boolean scheduled(){return task!=null;}
    @Override public synchronized void close(){if(closed)return;closed=true;for(Player player:List.copyOf(owners.keySet()))clear(player);stopIdleTask();}
}
