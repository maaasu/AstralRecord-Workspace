package dev.astralrecord.server.feature.life.fishing.service;

import java.util.*;
import java.util.random.RandomGenerator;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.*;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.*;

/** 通常の主手竿の投擲から、固定票で着水後Sceneを開く仮想キャスト。ゲームplayのlaneから呼ぶ。 */
public final class FishingCastController implements AutoCloseable {
    public enum Phase { OUTBOUND, SINKING, GROUNDED, RETRACTING, SESSION }
    private static final BoundingBox HOOK_BOX=new BoundingBox(.02,.02,.02);
    private static final Tag<String> INSTANCE=Tag.String("astralrecord.instance");
    private static final class Cast {
        final FishingService.Launch launch;
        final LoadedFishingWorld world;
        final Entity display=new Entity(EntityType.ITEM_DISPLAY);
        Pos hook;
        Vec velocity;
        Phase phase=Phase.OUTBOUND;
        MinestomFishingScene scene;
        Task task;final Runnable visualClose;int renderTicks;
        boolean attempted,closed;
        Cast(FishingService.Launch launch,Pos hook,Vec velocity,Runnable visualClose) {
            this.visualClose=visualClose;
            this.launch=launch;this.world=new LoadedFishingWorld(launch.instance());this.hook=hook;this.velocity=velocity;
        }
        void close() { if(closed) return;closed=true;try { if(task!=null) task.cancel(); } finally {try{display.remove();}finally{visualClose.run();}} }
    }
    private final FishingService service;
    private final MinestomFishingScene.Combat combat;
    private final RandomGenerator random;
    private final FishingEffects effects;
    private final Map<Player,Cast> casts=new java.util.concurrent.ConcurrentHashMap<>();
    private boolean closed;
    public FishingCastController(FishingService service,MinestomFishingScene.Combat combat,RandomGenerator random) {
        this(service,combat,random,FishingEffects.NONE);
    }
    public FishingCastController(FishingService service,MinestomFishingScene.Combat combat,RandomGenerator random,FishingEffects effects) {
        this.effects=FishingEffects.safe(effects);
        this.service=Objects.requireNonNull(service);this.combat=Objects.requireNonNull(combat);this.random=Objects.requireNonNull(random);
    }
    public boolean casting(Player player) { return casts.containsKey(player); }
    public Phase phase(Player player) { Cast cast=casts.get(player);return cast==null?null:cast.phase; }
    public Pos hook(Player player) { Cast cast=casts.get(player);return cast==null?null:cast.hook; }
    public MinestomFishingScene scene(Player player) { Cast cast=casts.get(player);return cast==null?null:cast.scene; }
    public FishingService.Launch launch(Player player) { Cast cast=casts.get(player);return cast==null?null:cast.launch; }
    public boolean hanging(Player player) { return service.hanging(player); }
    public boolean reservesInput(Player player) { return service.reservesInput(player); }

    /** 着水前でも、飛んでいる針を回収する使用入力は新しい投擲ではない。 */
    public boolean ownsRightClick(Player player) {
        var current=casts.get(player);
        return service.reservesInput(player) || current!=null && !current.closed && current.phase!=Phase.SESSION;
    }

    /** 釣り専有入力だけtrue。解放後は通常の武器・NPC候補へ渡す。 */
    public boolean rightClick(Player player) {
        if(closed) return false;
        if(service.reservesInput(player)) {
            boolean waiting=service.phase(player)==FishingSession.Phase.WAITING;
            service.rightClick(player);
            if(waiting){effects.clearWater(player);effects.retrieve(player,player.getPosition());}
            Cast cast=casts.get(player);
            if(waiting && cast!=null && cast.phase!=Phase.SESSION) cast.phase=Phase.RETRACTING;
            if(cast!=null && service.phase(player)==FishingSession.Phase.RELEASED) cast.display.remove();
            return true;
        }
        Cast active=casts.get(player);
        if(active!=null) {
            if(active.phase==Phase.SESSION) return false;
            if(!valid(player,active)) { cancel(player);return true; }
            if(active.phase!=Phase.RETRACTING)effects.retrieve(player,player.getPosition());
            active.phase=Phase.RETRACTING;active.velocity=Vec.ZERO;return true;
        }
        var launch=service.capture(player);
        if(launch==null) return false;
        if(!holdingRod(player,launch)) { service.retire(launch);return false; }
        Pos tip=rodTip(player);var cast=new Cast(launch,tip,player.getPosition().direction().mul(1.5),()->effects.castClosed(player));
        casts.put(player,cast);
        try {
            cast.display.setNoGravity(true);cast.display.setHasPhysics(false);cast.display.setAutoViewable(false);
            var meta=(ItemDisplayMeta)cast.display.getEntityMeta();
            meta.setItemStack(ItemStack.of(Material.TRIPWIRE_HOOK).with(DataComponents.CUSTOM_MODEL_DATA,
                    new CustomModelData(List.of(),List.of(),List.of("fishing_hook"),List.of())));
            if(!effects.ownsCastDisplay()){cast.world.spawn(cast.display,tip);cast.display.addViewer(player);}
            render(player,cast);effects.cast(player,player.getPosition());
            cast.task=player.scheduler().buildTask(()->tick(player,cast)).delay(TaskSchedule.tick(1)).repeat(TaskSchedule.tick(1)).schedule();
            return true;
        } catch(RuntimeException failure) { cancel(player);throw failure; }
    }
    public boolean leftClick(Player player) {
        return service.leftClick(player);
    }
    private static boolean holdingRod(Player player,FishingService.Launch launch) {
        ItemStack stack=player.getItemInMainHand();
        return stack.material()==Material.FISHING_ROD && launch.context().identity().rodInstance().toString().equalsIgnoreCase(stack.getTag(INSTANCE));
    }
    private boolean valid(Player player,Cast cast) { return service.matches(player,cast.launch) && holdingRod(player,cast.launch); }

    private void tick(Player player,Cast cast) {
        if(casts.get(player)!=cast || cast.closed) return;
        try {
            if(cast.phase==Phase.SESSION) {
                if(service.phase(player)==FishingSession.Phase.RELEASED) cast.display.remove();
                else if(cast.scene!=null && !cast.scene.closed()) {
                    cast.hook=cast.scene.hook();if(!place(cast)) cancel(player);
                }
                return;
            }
            if(!valid(player,cast)) { cancel(player);return; }
            Pos tip=rodTip(player);
            if(cast.phase==Phase.RETRACTING) {
                Vec delta=LoadedFishingWorld.vector(tip).sub(LoadedFishingWorld.vector(cast.hook));
                if(delta.length()<=2) { cancel(player);return; }
                // 回収はPaper同様に直線。読み込み済み範囲からは出さない。
                Pos next=cast.world.move(cast.hook,delta.normalize().mul(2),HOOK_BOX).position();
                if(next.distanceSquared(cast.hook)<1e-10) { cancel(player);return; }
                cast.hook=next;if(!place(cast)) cancel(player);return;
            }
            double excess=tip.distance(cast.hook)-cast.launch.context().castDistance();
            if(excess>1e-8) {
                Vec pull=LoadedFishingWorld.vector(tip).sub(LoadedFishingWorld.vector(cast.hook)).normalize().mul(Math.min(.65,excess));
                cast.hook=cast.world.move(cast.hook,pull,HOOK_BOX).position();
            } else if(cast.phase!=Phase.GROUNDED) {
                if(cast.phase==Phase.SINKING) cast.velocity=new Vec(0,-.08,0);
                else cast.velocity=cast.velocity.add(0,-.05,0);
                Pos desired=cast.hook.add(cast.velocity);
                Vec radial=LoadedFishingWorld.vector(desired).sub(LoadedFishingWorld.vector(tip));
                if(radial.length()>cast.launch.context().castDistance()) {
                    desired=tip.add(radial.normalize().mul(Math.nextDown(cast.launch.context().castDistance())));
                    double outward=cast.velocity.dot(radial.normalize());
                    if(outward>0) cast.velocity=cast.velocity.sub(radial.normalize().mul(outward));
                }
                // 水と固体を同じ線分上で順に調べ、水面を飛び越えない。
                Vec movement=LoadedFishingWorld.vector(desired).sub(LoadedFishingWorld.vector(cast.hook));
                int steps=Math.max(1,(int)Math.ceil(movement.length()/.04));
                for(int n=0;n<steps;n++) {
                    var moved=cast.world.move(cast.hook,movement.div(steps),HOOK_BOX);cast.hook=moved.position();
                    if(moved.blocked()) { cast.velocity=Vec.ZERO;cast.phase=Phase.GROUNDED;break; }
                    if(cast.world.submerged(cast.hook)) { cast.velocity=Vec.ZERO;cast.phase=Phase.SINKING;break; }
                }
            }
            if(!place(cast)) { cancel(player);return; }
            if(cast.world.submerged(cast.hook) && !cast.attempted && tip.distance(cast.hook)<=cast.launch.context().castDistance()+1e-8) {
                cast.attempted=true;
                // 最終比較もキャスト票を使う。現在の定義へ交換しない。
                if(!valid(player,cast)) { cancel(player);return; }
                effects.water(player,cast.hook);
                if(cast.launch.context().definition()==null){effects.noArea(player);return;}
                MinestomFishingScene scene;
                try {
                    scene=new MinestomFishingScene(player,cast.launch,cast.hook,random,combat,()->sceneClosed(player,cast),effects);
                    cast.scene=scene;
                } catch(MinestomFishingScene.InsufficientWater insufficientWater) { return; }
                cast.scene=scene;
                if(service.startSubmerged(player,cast.launch,scene)) cast.phase=Phase.SESSION;
                else cancel(player);
            }
        } catch(RuntimeException failure) { cancel(player);throw failure; }
        finally {if(casts.get(player)==cast && !cast.closed)render(player,cast);}
    }
    private boolean place(Cast cast){return effects.ownsCastDisplay()?cast.world.block(cast.hook.blockX(),cast.hook.blockY(),cast.hook.blockZ())!=null:cast.world.place(cast.display,cast.hook);}
    private void render(Player player,Cast cast){
        var phase=service.phase(player);if(phase==FishingSession.Phase.RELEASED)return;
        if(cast.renderTicks++%2==0)effects.castFrame(player,rodTip(player),cast.hook,cast.launch.context().castDistance(),phase==FishingSession.Phase.BATTLE || phase==FishingSession.Phase.LANDING || phase==FishingSession.Phase.HANGING);
    }
    private void sceneClosed(Player player,Cast cast) {
        if(casts.get(player)!=cast) return;
        boolean beforeBite=cast.scene==null || cast.scene.fish()==null;
        if(beforeBite && valid(player,cast)) {
            cast.phase=cast.world.submerged(cast.hook)?Phase.SINKING:Phase.GROUNDED;
        } else { casts.remove(player,cast);service.retire(cast.launch);cast.close(); }
    }
    public void cancel(Player player) {
        Cast cast=casts.remove(player);
        try { service.cancel(player); }
        finally { if(cast!=null) try { if(cast.scene!=null) cast.scene.close(); } finally { service.retire(cast.launch);cast.close(); } }
    }
    public static Pos rodTip(Player player) {
        Vec direction=player.getPosition().direction();
        Vec right=new Vec(direction.z(),0,-direction.x());
        if(right.lengthSquared()<1e-8) right=new Vec(1,0,0);
        double side=player.getSettings().mainHand()==MainHand.LEFT?-.35:.35;
        return player.getPosition().add(0,player.getEyeHeight()+.20,0).add(right.normalize().mul(side)).add(direction.mul(.35));
    }
    @Override public void close() {
        if(closed) return;closed=true;RuntimeException failure=null;
        for(Player player:List.copyOf(casts.keySet())) try { cancel(player); }
        catch(RuntimeException error) { if(failure==null) failure=error;else failure.addSuppressed(error); }
        try { service.close(); } catch(RuntimeException error) { if(failure==null) failure=error;else failure.addSuppressed(error); }
        try{effects.shutdown();}catch(RuntimeException error){if(failure==null)failure=error;else failure.addSuppressed(error);}
        if(failure!=null) throw failure;
    }
}
