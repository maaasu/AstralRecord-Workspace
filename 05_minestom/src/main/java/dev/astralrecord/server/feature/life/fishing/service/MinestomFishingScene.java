package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.feature.life.fishing.model.FishingMasters.*;
import java.util.*;
import java.util.function.*;
import java.util.random.RandomGenerator;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;

/** 読込済みの水路と実魚Entityを動かすScene。ダメージ計算はG5の確定通知だけを使う。 */
public final class MinestomFishingScene implements FishingService.Scene {
    public interface Combat {
        interface Handle extends AutoCloseable { @Override void close(); default double maxHealth(){return Double.NaN;} }
        default Entity create(Player owner, FishDefinition definition, Pos home) {
            return new Entity(definition.entityType());
        }
        /** hittableを与ダメ確定前に検証し、owner/petの正規撃破だけを同じlaneで通知する。通知前の魚破棄は許す。 */
        Handle register(Player owner, Entity fish, FishDefinition definition, BooleanSupplier hittable,
                        DoubleConsumer health, Runnable defeated);
    }
    private static final double HEADING_SPREAD=Math.toRadians(55.0);
    private static final double WALL_PROBE=0.6;
    private static final class Swimmer {
        final Entity entity;
        final FishDefinition definition;
        final double phaseOffset;
        List<Pos> path;
        int index, direction=-1, nibble, rest, flee;
        float yaw;
        Vec lastMove=Vec.ZERO;
        Swimmer(Entity entity,FishDefinition definition,List<Pos> path,int rest,double phaseOffset,float yaw) {
            this.entity=entity;this.definition=definition;this.path=path;index=path.size()-1;
            this.rest=rest;this.phaseOffset=phaseOffset;this.yaw=yaw;
        }
    }
    private final Player player;
    private final FishingService.Launch launch;
    private final LoadedFishingWorld world;
    private final RandomGenerator random;
    private final Combat combat;
    private final Runnable onClose;
    private final FishingEffects effects;
    private final List<Swimmer> swimmers=new ArrayList<>();
    private BiConsumer<FishDefinition,Double> bite;
    private Runnable defeated;
    private Combat.Handle combatHandle;
    private Swimmer selected;
    private FishingSession session;
    private FishingSession.Phase previous;
    private Pos hook,previousTip,landingStart,pathRoot;
    private double escapeVelocityY,escapeHeadingX,escapeHeadingZ;
    private int detourHops;
    private boolean detouring;
    private boolean closed,landingClear,touchedWater,confirmedDefeat;
    private int settle,visualTicks;
    private double health,effectiveMaxHealth;

    public MinestomFishingScene(Player player,FishingService.Launch launch,Pos hook,RandomGenerator random,
                                Combat combat,Runnable onClose) {
        this(player,launch,hook,random,combat,onClose,FishingEffects.NONE);
    }
    public MinestomFishingScene(Player player,FishingService.Launch launch,Pos hook,RandomGenerator random,
                                Combat combat,Runnable onClose,FishingEffects effects) {
        this.effects=FishingEffects.safe(effects);
        this.player=Objects.requireNonNull(player);this.launch=Objects.requireNonNull(launch);
        this.world=new LoadedFishingWorld(launch.instance());this.hook=hook;this.pathRoot=hook;
        this.random=Objects.requireNonNull(random);this.combat=Objects.requireNonNull(combat);this.onClose=Objects.requireNonNull(onClose);
        this.previousTip=FishingCastController.rodTip(player);
        try { spawn(); } catch(RuntimeException failure) {try {if(failure instanceof InsufficientWater)effects.noWater(player);}finally {close();}throw failure;}
    }
    public static final class InsufficientWater extends IllegalStateException {}
    @Override public void onReel(boolean landing){player.swingMainHand();effects.reel(player,landing);}
    private void spawn() {
        Rules rules=launch.context().definition().rules();
        var parents=world.paths(hook,rules.searchRadius());
        List<LoadedFishingWorld.Cell> candidates=new ArrayList<>(parents.keySet());
        candidates.removeIf(cell->cell.center().distanceSquared(hook)<5);
        for(int n=candidates.size()-1;n>0;n--) Collections.swap(candidates,n,random.nextInt(n+1));
        List<Pos> chosen=new ArrayList<>();
        int wanted=random.nextInt(rules.fishCountMin(),rules.fishCountMax()+1);
        for(var cell:candidates) {
            if(chosen.stream().anyMatch(at->at.distanceSquared(cell.center())<3)) continue;
            var definition=launch.context().definition().draw(random.nextDouble(100));
            Entity fish=combat.create(player,definition,cell.center());fish.setNoGravity(true);fish.setHasPhysics(false);
            var path=LoadedFishingWorld.path(hook,cell,parents);
            if(!world.clear(cell.center(),cell.center(),fish.getBoundingBox())) { fish.remove();continue; }
            Vec initialDir=path.size()>=2?LoadedFishingWorld.vector(path.get(Math.max(0,path.size()-2))).sub(LoadedFishingWorld.vector(cell.center()))
                    :LoadedFishingWorld.vector(hook).sub(LoadedFishingWorld.vector(cell.center()));
            float initialYaw=yawFrom(initialDir,0f);
            Pos start=cell.center().withView(initialYaw,0f);
            var swimmer=new Swimmer(fish,definition,path,random.nextInt(10,35),random.nextDouble(Math.PI*2),initialYaw);
            swimmers.add(swimmer);
            world.spawn(fish,start);chosen.add(cell.center());
            if(chosen.size()==wanted) break;
        }
        if(chosen.size()<rules.fishCountMin()) throw new InsufficientWater();
    }
    public Entity fish() { return selected==null?null:selected.entity; }
    public Pos hook() { return hook; }
    public FishingSession.Phase phase() { return session==null?FishingSession.Phase.WAITING:session.phase(); }
    public double gauge() { return session==null?0:session.gauge(); }
    public double distance() {return session==null?0:session.distance();}
    public double health() { return health; }
    public boolean closed() { return closed; }
    public int fishCount() { return (int)swimmers.stream().filter(f->!f.entity.isRemoved()).count(); }
    @Override public void onBite(BiConsumer<FishDefinition,Double> callback) { bite=Objects.requireNonNull(callback); }
    @Override public void onDefeated(Runnable callback) { defeated=Objects.requireNonNull(callback); }

    @Override public FishingService.Observation observe() {
        Pos tip=FishingCastController.rodTip(player);
        double away=selected==null?0:Math.max(0,tip.distance(selected.entity.getPosition())-previousTip.distance(selected.entity.getPosition()));
        boolean same=player.getInstance()==launch.instance() && (selected==null
                ?swimmers.stream().anyMatch(f->!f.entity.isRemoved()):confirmedDefeat || !selected.entity.isRemoved())
                && swimmers.stream().filter(f->!f.entity.isRemoved()).allMatch(f->f.entity.getInstance()==launch.instance()
                        && world.space(f.entity.getPosition(),f.entity.getBoundingBox()));
        boolean wet=touchedWater || selected!=null && world.touchesWater(selected.entity.getPosition(),selected.entity.getBoundingBox());
        return new FishingService.Observation(same,world.water(hook),away,wet,landingClear);
    }
    @Override public void synchronize(FishingSession session) {
        this.session=session;
        if(closed || previous==session.phase()) return;
        previous=session.phase();
        if(previous==FishingSession.Phase.LANDING) { landingStart=selected.entity.getPosition();landingClear=false; }
        if(previous==FishingSession.Phase.RELEASED) {
            initEscape(selected.entity.getPosition());
            health=effectiveMaxHealth=Math.max(1,selected.definition.maxHealth());
            effects.released(player);
            boolean[] supplied={false},installing={true};
            Combat.Handle handle=combat.register(player,selected.entity,selected.definition,this::hittable,
                    value->{if(Double.isFinite(value) && value>=0){double prior=health;health=value;supplied[0]=true;if(!installing[0] && health>0 && health<prior)effects.hurt(player,selected.entity.getPosition());}},()->{
                        if(!closed && session.phase()==FishingSession.Phase.RELEASED && player.getInstance()==launch.instance()
                                && player.isOnline() && !player.isDead() && !touchedWater
                                && world.space(selected.entity.getPosition(),selected.entity.getBoundingBox())
                                && !world.touchesWater(selected.entity.getPosition(),selected.entity.getBoundingBox())) {
                            confirmedDefeat=true;defeated.run();
                        }
                    });
            installing[0]=false;
            if(closed) handle.close();else {combatHandle=handle;double max=handle.maxHealth();if(Double.isFinite(max) && max>0)effectiveMaxHealth=max;if(!supplied[0])health=effectiveMaxHealth;effects.frame(player,session,hook,health,effectiveMaxHealth);}
        }
    }
    private boolean hittable() {
        return !closed && session!=null && session.phase()==FishingSession.Phase.RELEASED && selected!=null
                && !selected.entity.isRemoved() && selected.entity.getInstance()==launch.instance()
                && player.getInstance()==launch.instance() && player.isOnline() && !player.isDead()
                && !touchedWater && world.space(selected.entity.getPosition(),selected.entity.getBoundingBox())
                && !world.touchesWater(selected.entity.getPosition(),selected.entity.getBoundingBox());
    }
    @Override public void tick(FishingSession session) {
        if(closed) return;
        synchronize(session);if(closed)return;
        Pos tip=FishingCastController.rodTip(player);
        switch(session.phase()) {
            case WAITING -> waiting(tip);
            case BATTLE -> battle(tip,session);
            case LANDING -> landing(tip,session.phaseTicks());
            case HANGING -> {
                Pos target=hang(tip).add(0,Math.sin(session.phaseTicks()*.18)*.05,0);
                float baseYaw=yawFrom(LoadedFishingWorld.vector(player.getPosition()).sub(LoadedFishingWorld.vector(target)),selected.yaw);
                float hangYaw=baseYaw+(float)(Math.sin(session.phaseTicks()*.22)*18.0);
                move(selected,target.withView(hangYaw,(float)(Math.sin(session.phaseTicks()*.30)*12.0)),baseYaw);
            }
            case RELEASED -> released();
            case FINISHED -> { }
        }
        visualTicks++;
        if(visualTicks%5==0 && session.phase()!=FishingSession.Phase.RELEASED && session.phase()!=FishingSession.Phase.FINISHED) {
            for(var swimmer:swimmers) {
                if(!swimmer.entity.isRemoved() && world.water(swimmer.entity.getPosition()))
                    effects.wake(player,swimmer.entity.getPosition());
            }
        }
        if(visualTicks%3==0 && (session.phase()==FishingSession.Phase.BATTLE || session.phase()==FishingSession.Phase.LANDING || session.phase()==FishingSession.Phase.HANGING)) {
            for(var swimmer:swimmers) {
                if(swimmer!=selected && !swimmer.entity.isRemoved() && world.water(swimmer.entity.getPosition()))
                    effects.wake(player,swimmer.entity.getPosition());
            }
        }
        previousTip=tip;
        if(selected!=null) hook=selected.entity.getPosition();
        effects.frame(player,session,hook,health,effectiveMaxHealth);
    }
    private void waiting(Pos tip) {
        double excess=tip.distance(hook)-launch.context().castDistance();
        if(excess>1e-8) {
            Vec toward=LoadedFishingWorld.vector(tip).sub(LoadedFishingWorld.vector(hook)).normalize().mul(Math.min(.65,excess));
            Pos next=world.move(hook,toward,new net.minestom.server.collision.BoundingBox(.02,.02,.02)).position();
            if(next.distanceSquared(hook)>1e-16) { hook=next;settle=5; }
            return;
        }
        if(settle>0 && --settle>0) return;
        if(pathRoot.distanceSquared(hook)>1e-16) {
            pathRoot=hook;var parents=world.paths(hook,launch.context().definition().rules().searchRadius());
            for(var f:swimmers) {
                f.path=LoadedFishingWorld.path(hook,LoadedFishingWorld.Cell.at(f.entity.getPosition()),parents);
                f.index=f.path.size()-1;f.direction=-1;f.nibble=0;f.rest=0;
            }
        }
        Rules rules=launch.context().definition().rules();
        for(var f:swimmers) {
            if(f.entity.isRemoved() || f.path.isEmpty()) continue;
            if(f.rest>0) { f.rest--;continue; }
            if(f.index==0 && f.direction<0) {
                if(f.nibble==0 && !approach(f,hook,f.definition.swimSpeed(),14f)) { f.direction=1;f.rest=6;continue; }
                f.nibble++;
                nibble(f,rules);
                if(f.nibble%rules.nibbleCycleTicks()==rules.nibbleCycleTicks()/2)effects.nibble(player,hook);
                if(f.nibble>=rules.nibbleTicks()) {
                    if(random.nextDouble(100)<f.definition.biteChancePercent()) {
                        selected=f;health=Math.max(1,f.definition.maxHealth());
                        for(var other:swimmers) if(other!=f) { other.flee=20;other.direction=1; }
                        bite.accept(f.definition,player.getPosition().add(0,player.getEyeHeight(),0).distance(f.entity.getPosition()));return;
                    }
                    f.direction=1;f.nibble=0;
                }
            } else {
                int target=Math.max(0,Math.min(f.path.size()-1,f.index+f.direction));
                if(target==f.index) { f.direction=-f.direction;f.rest=8;continue; }
                float wobble=(float)(Math.sin(visualTicks*.35+f.phaseOffset)*14.0);
                if(approach(f,f.path.get(target),f.definition.swimSpeed(),wobble)) f.index=target;
                else if(f.direction<0) { f.direction=1;f.rest=6; }
                else { f.direction=-1;f.rest=6; }
                if(f.direction>0 && f.index>=Math.min(f.path.size()-1,4)) { f.direction=-1;f.rest=8; }
            }
        }
    }
    /** 針の周りでつつく往復アニメーションと向き更新を行う。 */
    private void nibble(Swimmer fish,Rules rules) {
        if(fish.path.size()<2) return;
        Vec outward=LoadedFishingWorld.vector(fish.path.get(1)).sub(LoadedFishingWorld.vector(hook));
        if(outward.lengthSquared()<1e-6) return;
        double phase=(fish.nibble%rules.nibbleCycleTicks())/(double)rules.nibbleCycleTicks();
        double offset=rules.nibbleDistance()*(1.0+Math.cos(2.0*Math.PI*phase))*0.5;
        Pos current=fish.entity.getPosition();
        Pos next=hook.add(outward.normalize().mul(offset));
        if(!world.water(next)) return;
        Vec motion=LoadedFishingWorld.vector(next).sub(LoadedFishingWorld.vector(current));
        Vec facing=motion.lengthSquared()>1e-8?motion:outward.mul(-1);
        float baseYaw=yawFrom(facing,fish.yaw);
        float wobble=(float)(Math.sin(visualTicks*.55+fish.phaseOffset)*10.0);
        move(fish,orient(next,facing,fish.yaw,wobble,true),baseYaw);
    }
    private boolean approach(Swimmer fish,Pos target,double speed,float wobbleYaw) {
        Pos current=fish.entity.getPosition();
        Vec delta=LoadedFishingWorld.vector(target).sub(LoadedFishingWorld.vector(current));
        if(delta.lengthSquared()<1e-12) return true;
        Vec step=delta.length()>speed?delta.normalize().mul(speed):delta;
        float baseYaw=yawFrom(delta,fish.yaw);
        Pos next=orient(current.add(step),delta,fish.yaw,wobbleYaw,true);
        if(!world.water(next) || !move(fish,next,baseYaw)) return false;
        fish.lastMove=step;
        return next.distanceSquared(target)<Math.max(1e-6,speed*speed*.25);
    }
    private boolean move(Swimmer fish,Pos target,float baseYaw) {
        if(fish==null || !world.moveEntity(fish.entity,target)) return false;
        // 揺れ(wobbleYaw)を含まない基準向きを保持し、垂直移動時のドリフトを防ぐ。
        fish.yaw=baseYaw;
        return true;
    }
    private static Pos orient(Pos target,Vec direction,float fallbackYaw,float wobbleYaw,boolean includePitch) {
        float yaw=yawFrom(direction,fallbackYaw)+wobbleYaw;
        float pitch=0f;
        if(includePitch) {
            double horiz=Math.hypot(direction.x(),direction.z());
            if(horiz>1e-5 || Math.abs(direction.y())>1e-5) {
                pitch=(float)Math.clamp(Math.toDegrees(-Math.atan2(direction.y(),horiz)),-45.0,45.0);
            }
        }
        return target.withView(yaw,pitch);
    }
    private static float yawFrom(Vec direction,float fallbackYaw) {
        if(direction.x()*direction.x()+direction.z()*direction.z()<1e-10) return fallbackYaw;
        return Pos.fixYaw((float)Math.toDegrees(Math.atan2(-direction.x(),direction.z())));
    }
    private void flee() {
        for(var f:swimmers) if(f!=selected && !f.entity.isRemoved()) {
            float wobble=(float)(Math.sin(visualTicks*.70+f.phaseOffset)*22.0);
            if(!f.path.isEmpty() && f.index<f.path.size()-1) {
                int nextIndex=Math.min(f.path.size()-1,f.index+1);
                Pos target=f.path.get(nextIndex);
                if(!world.water(target)) { f.entity.remove();continue; }
                if(approach(f,target,f.definition.fleeSpeed(),wobble)) f.index=nextIndex;
            } else {
                // 水路の端に着いた後も、進行方向に水がある限り外へ泳ぎ続ける。
                Vec dir=f.lastMove.lengthSquared()>1e-8?f.lastMove.normalize()
                        :LoadedFishingWorld.vector(f.entity.getPosition()).sub(LoadedFishingWorld.vector(hook)).withY(0);
                if(dir.lengthSquared()>1e-8) {
                    Vec step=dir.normalize().mul(f.definition.fleeSpeed());
                    float baseYaw=yawFrom(step,f.yaw);
                    Pos next=orient(f.entity.getPosition().add(step),step,f.yaw,wobble,true);
                    if(world.water(next) && move(f,next,baseYaw)) f.lastMove=step;
                }
            }
            if(--f.flee<=0) f.entity.remove();
        }
    }
    private void battle(Pos tip,FishingSession session) {
        flee();if(session.phaseTicks()%12==0)effects.flop(player,hook,false);
        Pos current=selected.entity.getPosition();double surface=world.surface(current);
        if(!Double.isFinite(surface)) return;
        double vertical=Math.clamp(surface-current.y(),-.1,.1);
        if(Math.abs(vertical)>1e-4) {
            Pos risen=current.add(0,vertical,0);
            Vec riseDir=new Vec(0,vertical,0);
            if(move(selected,orient(risen,riseDir,selected.yaw,(float)(Math.sin(session.phaseTicks()*.55)*22.0),true),selected.yaw)) {
                current=selected.entity.getPosition();
            }
        }
        if(current.y()<surface-.25) return;
        Vec radial=new Vec(current.x()-tip.x(),0,current.z()-tip.z());
        if(radial.lengthSquared()<1e-6) {
            Vec eyeDir=player.getPosition().direction();
            radial=new Vec(eyeDir.x(),0,eyeDir.z());
        }
        if(radial.lengthSquared()<1e-6) radial=new Vec(0,0,1);
        radial=radial.normalize();
        Vec lateral=radial.cross(new Vec(0,1,0)).normalize();
        double height=current.y()-tip.y();
        double horizontal=Math.sqrt(Math.max(0,session.distance()*session.distance()-height*height));
        Pos desired=new Pos(
                tip.x()+radial.x()*horizontal+lateral.x()*Math.sin(session.phaseTicks()*.25)*.18,
                current.y(),
                tip.z()+radial.z()*horizontal+lateral.z()*Math.sin(session.phaseTicks()*.25)*.18);
        if(!moveOnSurface(current,desired,surface,session.phaseTicks())) {
            Pos side=current.add(lateral.mul(Math.sin(session.phaseTicks()*.35)*.13));
            moveOnSurface(current,side,surface,session.phaseTicks());
        }
    }
    private boolean moveOnSurface(Pos current,Pos desired,double surface,int ticks) {
        Vec delta=LoadedFishingWorld.vector(desired).sub(LoadedFishingWorld.vector(current));
        if(delta.lengthSquared()<1e-6) return false;
        Vec motion=delta.length()>.24?delta.normalize().mul(.24):delta;
        float baseYaw=yawFrom(motion,selected.yaw);
        float wobble=(float)(Math.sin(ticks*.60)*24.0);
        Pos next=orient(current.add(motion),motion,selected.yaw,wobble,true);
        if(!world.water(new Pos(next.x(),surface-.1,next.z()))) return false;
        return move(selected,next,baseYaw);
    }
    private Pos hang(Pos tip) {
        Vec direction=player.getPosition().direction();Vec forward=new Vec(direction.x(),0,direction.z());
        if(forward.lengthSquared()<1e-8) forward=new Vec(0,0,1);
        return tip.add(forward.normalize().mul(1.2)).add(0,-1.15,0);
    }
    private void landing(Pos tip,int ticks) {
        flee();double progress=Math.min(1,ticks/(double)launch.context().definition().rules().landingTicks());
        Pos end=hang(tip);Vec travel=LoadedFishingWorld.vector(end).sub(LoadedFishingWorld.vector(landingStart));
        Pos current=selected.entity.getPosition();
        Pos rawNext=landingStart.add(travel.mul(progress)).add(0,Math.sin(Math.PI*progress)*1.3,0);
        Vec motion=LoadedFishingWorld.vector(rawNext).sub(LoadedFishingWorld.vector(current));
        float baseYaw=yawFrom(motion,selected.yaw);
        Pos next=orient(rawNext,motion,selected.yaw,(float)(Math.sin(ticks*.5)*16.0),true);
        landingClear=move(selected,next,baseYaw) && progress>=1;
    }
    private void initEscape(Pos start) {
        escapeVelocityY=0;
        detourHops=0;
        detouring=false;
        chooseEscapeHeading(start,selected.definition.landFleeSpeed());
    }
    private void chooseEscapeHeading(Pos position,double speed) {
        double dx=pathRoot.x()-position.x(),dz=pathRoot.z()-position.z();
        double heading=Math.hypot(dx,dz)>1e-5
                ?Math.atan2(dz,dx)+random.nextDouble(-HEADING_SPREAD,HEADING_SPREAD)
                :random.nextDouble(Math.PI*2.0);
        setEscapeHeading(Math.cos(heading),Math.sin(heading),speed);
    }
    private void setEscapeHeading(double dx,double dz,double speed) {
        double length=Math.hypot(dx,dz);
        if(length<=1e-5) return;
        escapeHeadingX=dx/length*speed;
        escapeHeadingZ=dz/length*speed;
    }
    private void avoidEscapeWall(Pos position,double hitX,double hitZ) {
        double speed=Math.hypot(escapeHeadingX,escapeHeadingZ);
        double nx=hitX!=0?-Math.signum(escapeHeadingX):0,nz=hitZ!=0?-Math.signum(escapeHeadingZ):0;
        double length=Math.hypot(nx,nz);
        if(length<=1e-5) return;
        nx/=length;nz/=length;
        double side=random.nextBoolean()?1:-1;
        double tx=-nz*side,tz=nx*side;
        double[][] candidates={{nx*.35+tx,nz*.35+tz},{nx*.35-tx,nz*.35-tz},{nx,nz}};
        double bestScore=-1,bestX=nx,bestZ=nz;
        Vec toWater=new Vec(pathRoot.x()-position.x(),0,pathRoot.z()-position.z());
        if(toWater.lengthSquared()>1e-8) toWater=toWater.normalize();
        var box=selected.entity.getBoundingBox();
        for(double[] candidate:candidates) {
            double scale=WALL_PROBE/Math.hypot(candidate[0],candidate[1]);
            var moved=world.move(position,new Vec(candidate[0]*scale,0,candidate[1]*scale),box);
            Vec delta=LoadedFishingWorld.vector(moved.position()).sub(LoadedFishingWorld.vector(position));
            double score=delta.x()*delta.x()+delta.z()*delta.z()+.01*(delta.x()*toWater.x()+delta.z()*toWater.z());
            if(score>bestScore+1e-5) { bestScore=score;bestX=candidate[0];bestZ=candidate[1]; }
        }
        setEscapeHeading(bestX,bestZ,speed);
        detourHops=2;
        detouring=true;
    }
    private boolean clearHeadingToWater(Pos current) {
        Vec travel=new Vec(pathRoot.x()-current.x(),0,pathRoot.z()-current.z());
        double distance=travel.length();
        if(distance<=1e-5) return true;
        double checked=Math.min(distance,16.0);
        int steps=Math.max(1,(int)Math.ceil(checked/.25));
        travel=travel.mul(checked/distance);
        var box=selected.entity.getBoundingBox();
        for(int i=1;i<=steps;i++) {
            if(!world.space(current.add(travel.mul(i/(double)steps)),box)) return false;
        }
        return true;
    }
    private Pos recoverFromSolid(Pos current) {
        var box=selected.entity.getBoundingBox();
        double[][] offsets={{.35,0,0},{-.35,0,0},{0,.5,0},{0,0,.35},{0,0,-.35},{0,1,0}};
        for(double[] offset:offsets) {
            Pos candidate=current.add(offset[0],offset[1],offset[2]);
            if(world.space(candidate,box)) return candidate;
        }
        return null;
    }
    private void released() {
        Pos current=selected.entity.getPosition();
        var box=selected.entity.getBoundingBox();
        if(world.touchesWater(current,box)) { touchedWater=true;return; }
        if(!world.space(current,box)) {
            Pos recovered=recoverFromSolid(current);
            if(recovered==null) return;
            escapeVelocityY=0;
            world.placeEntity(selected.entity,recovered.withView(selected.yaw,0f));
            if(world.touchesWater(recovered,box)) touchedWater=true;
            return;
        }
        boolean onGround=world.blockedBelow(current,box);
        boolean bounced=onGround && escapeVelocityY<=0;
        if(bounced) {
            escapeVelocityY=Math.min(1.0,selected.definition.hopSpeed()*random.nextDouble(.75,1.25));
            double speed=Math.min(1.0,selected.definition.landFleeSpeed()*random.nextDouble(.75,1.25));
            if(detouring && (detourHops>0 || !clearHeadingToWater(current))) {
                detourHops=Math.max(0,detourHops-1);
                setEscapeHeading(escapeHeadingX,escapeHeadingZ,speed);
            } else {
                detouring=false;
                chooseEscapeHeading(current,speed);
            }
        }
        escapeVelocityY=Math.max(-.75,escapeVelocityY-.08);
        Vec movement=new Vec(escapeHeadingX,escapeVelocityY,escapeHeadingZ);
        int steps=Math.max(1,(int)Math.ceil(movement.length()/.04));
        double sx=escapeHeadingX/steps,sy=escapeVelocityY/steps,sz=escapeHeadingZ/steps;
        Pos cursor=current;
        boolean hitX=false,hitZ=false;
        for(int n=0;n<steps;n++) {
            if(sy!=0) {
                var yStep=world.move(cursor,new Vec(0,sy,0),box);
                cursor=yStep.position();
                if(world.touchesWater(cursor,box)) { touchedWater=true;break; }
                // 下降着地または上昇中の天井衝突だけ垂直速度を止める（跳躍直後の接地判定で潰さない）。
                if(yStep.blocked()) {
                    escapeVelocityY=0;
                    sy=0;
                }
            }
            var xStep=world.move(cursor,new Vec(sx,0,0),box);
            if(xStep.blocked() && Math.abs(sx)>1e-6) hitX=true;
            cursor=xStep.position();
            if(world.touchesWater(cursor,box)) { touchedWater=true;break; }
            var zStep=world.move(cursor,new Vec(0,0,sz),box);
            if(zStep.blocked() && Math.abs(sz)>1e-6) hitZ=true;
            cursor=zStep.position();
            if(world.touchesWater(cursor,box)) { touchedWater=true;break; }
        }
        if(hitX || hitZ) avoidEscapeWall(cursor,hitX?escapeHeadingX:0,hitZ?escapeHeadingZ:0);
        Vec displacement=LoadedFishingWorld.vector(cursor).sub(LoadedFishingWorld.vector(current));
        Pos finalPos=displacement.lengthSquared()>1e-8?orient(cursor,displacement,selected.yaw,0f,true):cursor.withView(selected.yaw,0f);
        if(world.placeEntity(selected.entity,finalPos)) selected.yaw=finalPos.yaw();
        if(bounced && !touchedWater) effects.flop(player,finalPos,true);
    }
    @Override public void close() {
        if(closed) return;closed=true;
        try { if(combatHandle!=null) combatHandle.close(); }
        finally {
            try { for(var fish:swimmers) fish.entity.remove();swimmers.clear(); }
            finally {try {if(session!=null)effects.closed(player,session.result());}finally {onClose.run();}}
        }
    }
}
