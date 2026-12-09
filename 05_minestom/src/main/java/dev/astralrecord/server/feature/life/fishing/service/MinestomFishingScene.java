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
    private static final class Swimmer {
        final Entity entity;
        final FishDefinition definition;
        List<Pos> path;
        int index, direction=-1, nibble, rest, flee;
        Swimmer(Entity entity,FishDefinition definition,List<Pos> path) {
            this.entity=entity;this.definition=definition;this.path=path;index=path.size()-1;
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
    private Vec escapeVelocity=Vec.ZERO;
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
            var swimmer=new Swimmer(fish,definition,path);swimmers.add(swimmer);
            world.spawn(fish,cell.center());chosen.add(cell.center());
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
            escapeVelocity=Vec.ZERO;health=effectiveMaxHealth=Math.max(1,selected.definition.maxHealth());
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
            case HANGING -> move(selected,hang(tip).add(0,Math.sin(session.phaseTicks()*.18)*.05,0));
            case RELEASED -> released();
            case FINISHED -> { }
        }
        if(++visualTicks%5==0 && session.phase()!=FishingSession.Phase.RELEASED && session.phase()!=FishingSession.Phase.FINISHED)for(var swimmer:swimmers)if(!swimmer.entity.isRemoved() && world.water(swimmer.entity.getPosition()))effects.wake(player,swimmer.entity.getPosition());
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
                if(!approach(f,hook,f.definition.swimSpeed())) continue;
                f.nibble++;
                if(f.nibble%rules.nibbleCycleTicks()==rules.nibbleCycleTicks()/2)effects.nibble(player,hook);
                if(f.nibble>=rules.nibbleTicks()) {
                    if(random.nextDouble(100)<f.definition.biteChancePercent()) {
                        selected=f;health=Math.max(1,f.definition.maxHealth());
                        for(var other:swimmers) if(other!=f) other.flee=20;
                        bite.accept(f.definition,player.getPosition().add(0,player.getEyeHeight(),0).distance(f.entity.getPosition()));return;
                    }
                    f.direction=1;f.nibble=0;
                }
            } else {
                int target=Math.max(0,Math.min(f.path.size()-1,f.index+f.direction));
                if(approach(f,f.path.get(target),f.definition.swimSpeed())) f.index=target;
                if(f.direction>0 && f.index>=Math.min(f.path.size()-1,4)) { f.direction=-1;f.rest=8; }
            }
        }
    }
    private boolean approach(Swimmer fish,Pos target,double speed) {
        Vec delta=LoadedFishingWorld.vector(target).sub(LoadedFishingWorld.vector(fish.entity.getPosition()));
        if(delta.lengthSquared()<1e-12) return true;
        Pos next=fish.entity.getPosition().add(delta.length()>speed?delta.normalize().mul(speed):delta);
        if(!world.water(next) || !move(fish,next)) return false;
        return next.distanceSquared(target)<1e-10;
    }
    private boolean move(Swimmer fish,Pos target) {
        return fish!=null && world.moveEntity(fish.entity,target);
    }
    private void flee() {
        for(var f:swimmers) if(f!=selected && !f.entity.isRemoved()) {
            if(!f.path.isEmpty()) approach(f,f.path.getLast(),f.definition.fleeSpeed());
            if(--f.flee<=0) f.entity.remove();
        }
    }
    private void battle(Pos tip,FishingSession session) {
        flee();if(session.phaseTicks()%12==0)effects.flop(player,hook,false);
        Pos current=selected.entity.getPosition();double surface=world.surface(current);
        if(!Double.isFinite(surface)) return;
        double y=current.y()+Math.clamp(surface-current.y(),-.1,.1);
        Vec radial=new Vec(current.x()-tip.x(),0,current.z()-tip.z());
        if(radial.lengthSquared()<1e-8) radial=new Vec(0,0,1);
        radial=radial.normalize();double horizontal=Math.sqrt(Math.max(0,session.distance()*session.distance()-(y-tip.y())*(y-tip.y())));
        Pos desired=new Pos(tip.x()+radial.x()*horizontal,y,tip.z()+radial.z()*horizontal);
        Vec delta=LoadedFishingWorld.vector(desired).sub(LoadedFishingWorld.vector(current));
        Pos next=current.add(delta.length()>.24?delta.normalize().mul(.24):delta);
        if(world.water(new Pos(next.x(),surface-.1,next.z()))) move(selected,next);
    }
    private Pos hang(Pos tip) {
        Vec direction=player.getPosition().direction();Vec forward=new Vec(direction.x(),0,direction.z());
        if(forward.lengthSquared()<1e-8) forward=new Vec(0,0,1);
        return tip.add(forward.normalize().mul(1.2)).add(0,-1.15,0);
    }
    private void landing(Pos tip,int ticks) {
        flee();double progress=Math.min(1,ticks/(double)launch.context().definition().rules().landingTicks());
        Pos end=hang(tip);Vec travel=LoadedFishingWorld.vector(end).sub(LoadedFishingWorld.vector(landingStart));
        Pos next=landingStart.add(travel.mul(progress)).add(0,Math.sin(Math.PI*progress)*1.3,0);
        landingClear=move(selected,next) && progress>=1;
    }
    private void released() {
        Pos current=selected.entity.getPosition();
        Vec target=new Vec(pathRoot.x()-current.x(),0,pathRoot.z()-current.z());
        if(target.lengthSquared()<1e-8) target=new Vec(0,0,1);
        double speed=selected.definition.landFleeSpeed();
        double vertical=Math.max(-.75,escapeVelocity.y()-.08);
        Vec movement=new Vec(target.normalize().x()*speed,vertical,target.normalize().z()*speed);
        int steps=Math.max(1,(int)Math.ceil(movement.length()/.04));boolean grounded=false;
        for(int n=0;n<steps;n++) {
            var step=world.advanceEntity(selected.entity,movement.div(steps));grounded|=step.grounded();
            if(world.touchesWater(step.position(),selected.entity.getBoundingBox())) { touchedWater=true;break; }
        }
        if(grounded)effects.flop(player,selected.entity.getPosition(),true);
        escapeVelocity=new Vec(0,grounded?selected.definition.hopSpeed()*(.75+random.nextDouble()*.5):vertical,0);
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
