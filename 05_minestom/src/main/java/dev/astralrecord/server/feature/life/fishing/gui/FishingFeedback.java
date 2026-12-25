package dev.astralrecord.server.feature.life.fishing.gui;

import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.life.fishing.service.*;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.feature.life.fishing.service.FishingEffects;
import dev.astralrecord.server.feature.life.fishing.service.FishingReceipt;
import dev.astralrecord.server.feature.life.fishing.service.FishingSession;

/** Paperの辞書と標準音を送信する。描画・聴取の実機合格は別に行う。 */
public final class FishingFeedback implements FishingEffects {
    private record Display(BossBar bar,FishingSession.Phase phase) {}
    private final FishingPresentation visuals;
    private final MessageCatalog messages;
    private final Function<Player,String> language;
    private final Map<Player,Display> displays=new ConcurrentHashMap<>();
    public FishingFeedback(Path root,Function<Player,String> language) throws IOException {this(root,language,new FishingPresentation());}
    public FishingFeedback(Path root,Function<Player,String> language,FishingPresentation visuals) throws IOException {
        this.visuals=Objects.requireNonNull(visuals);
        this.language=language;messages=MessageCatalog.load(root).requireKeys("P_9700","P_9707","P_9715","save_pending");
    }
    public Component text(Player player,String key,Object...values) {
        Component[] arguments=Arrays.stream(values)
                .map(value->value instanceof Component component?component:MessageCatalog.legacy(String.valueOf(value)))
                .toArray(Component[]::new);
        return messages.component(language.apply(player),key,arguments);
    }
    private void message(Player player,String key,Object...values) {try{messages.sendSystemBody(player,language.apply(player),text(player,key,values));}catch(RuntimeException failure){visuals.failed(failure);}}
    private void sound(Player owner,Pos at,String key,Sound.Source category,float volume,float pitch,boolean nearby) {
        Sound sound=Sound.sound(Key.key("minecraft:"+key),category,volume,pitch);
        if(!nearby) {if(owner.isOnline())play(owner,sound,at);return;}
        var instance=owner.getInstance();if(instance==null)return;
        for(Player viewer:instance.getPlayers())if(viewer.isOnline() && viewer.getPosition().distanceSquared(at)<=4096)
            play(viewer,sound,at);
    }
    private void play(Player player,Sound sound,Pos at){try{player.playSound(sound,at.x(),at.y(),at.z());}catch(RuntimeException failure){visuals.failed(failure);}}
    @Override public void failed(RuntimeException failure){visuals.failed(failure);}
    @Override public boolean ownsCastDisplay(){return true;}
    @Override public void castFrame(Player player,Pos tip,Pos hook,double length,boolean taut){visuals.castFrame(player,tip,hook,length,taut);}
    @Override public void castClosed(Player player){visuals.clear(player);}
    @Override public void clearWater(Player player){visuals.clearWater(player);}
    @Override public void wake(Player player,Pos at){visuals.wake(player,at);}
    @Override public void shutdown(){visuals.close();displays.forEach((player,display)->{try{player.hideBossBar(display.bar());}catch(RuntimeException failure){visuals.failed(failure);}});displays.clear();}
    @Override public void cast(Player player,Pos at){sound(player,at,"entity.fishing_bobber.throw",Sound.Source.PLAYER,.8f,1,false);}
    @Override public void retrieve(Player player,Pos at){sound(player,at,"entity.fishing_bobber.retrieve",Sound.Source.PLAYER,.8f,1,false);}
    @Override public void water(Player player,Pos at){visuals.splash(player,at);sound(player,at,"entity.fishing_bobber.splash",Sound.Source.PLAYER,.8f,1,true);}
    @Override public void nibble(Player player,Pos at){visuals.splash(player,at);sound(player,at,"entity.fishing_bobber.splash",Sound.Source.NEUTRAL,.5f,1.45f,false);}
    @Override public void reel(Player player,boolean landing){
        sound(player,player.getPosition(),"entity.fishing_bobber.retrieve",Sound.Source.PLAYER,.55f,1.35f,false);
        if(landing)sound(player,player.getPosition(),"entity.fishing_bobber.retrieve",Sound.Source.PLAYER,1,1.5f,false);
    }
    // 被弾音は CombatMob の MobHurtPresentation が魚種ごとに再生するため二重再生を避ける。
    @Override public void hurt(Player player,Pos at){}
    @Override public void flop(Player player,Pos at,boolean land){if(!land)visuals.splash(player,at);sound(player,at,"entity.cod.flop",Sound.Source.NEUTRAL,land?.8f:.3f,land?1:1.2f,true);}
    @Override public void released(Player player){visuals.clear(player);message(player,"P_9705");}
    @Override public void noArea(Player player){message(player,"P_9712");}
    @Override public void noWater(Player player){message(player,"P_9709");}
    @Override public void frame(Player player,FishingSession session,Pos at,double health,double maxHealth) {
        Display old=displays.get(player);boolean changed=old==null || old.phase()!=session.phase();
        BossBar bar=old==null?BossBar.bossBar(Component.empty(),0,BossBar.Color.BLUE,BossBar.Overlay.PROGRESS):old.bar();
        Component level=text(player,session.definition().rodLevel()==session.definition().range().minLevel()?"P_9713":"P_9714",
                session.definition().range().minLevel(),session.definition().rodLevel());
        if(changed)switch(session.phase()) {
            case WAITING -> message(player,"P_9700",level);
            case BATTLE -> {message(player,"P_9701");message(player,"P_9702");message(player,"P_9715");visuals.splash(player,at);sound(player,at,"entity.fishing_bobber.splash",Sound.Source.NEUTRAL,1,.9f,false);}
            case HANGING -> message(player,"P_9704");
            default -> {}
        }
        switch(session.phase()) {
            case BATTLE -> {bar.color(BossBar.Color.BLUE).progress((float)session.gauge()).name(level.append(Component.text(" | ")).append(text(player,"P_9702")).append(Component.text(" | ")).append(text(player,"P_9703",String.format(Locale.ROOT,"%.1f",session.distance()))));player.showBossBar(bar);}
            case HANGING -> {int remaining=Math.max(0,session.definition().rules().hangingTicks()-session.phaseTicks());bar.color(BossBar.Color.YELLOW).progress(remaining/(float)session.definition().rules().hangingTicks()).name(level.append(Component.text(" | ")).append(text(player,"P_9710",String.format(Locale.ROOT,"%.1f",remaining/20d))));player.showBossBar(bar);}
            case RELEASED -> {bar.color(BossBar.Color.RED).progress((float)Math.clamp(health/(Double.isFinite(maxHealth) && maxHealth>0?maxHealth:1),0,1)).name(level.append(Component.text(" | ")).append(text(player,"P_9708",(int)Math.ceil(health))));player.showBossBar(bar);}
            default -> player.hideBossBar(bar);
        }
        displays.put(player,new Display(bar,session.phase()));
    }
    @Override public void closed(Player player,FishingSession.Result result) {
        visuals.clearWater(player);
        Display display=displays.remove(player);if(display!=null)player.hideBossBar(display.bar());
        if(result==FishingSession.Result.ESCAPED)message(player,"P_9706");
    }
    private void deny(Player player){
        boolean custom=false;try{custom=visuals.capabilities(player).gameplaySounds();}catch(RuntimeException failure){visuals.failed(failure);}
        if(custom)play(player,Sound.sound(Key.key("astralrecord:gui.deny"),Sound.Source.PLAYER,.5f,1),player.getPosition());
        else sound(player,player.getPosition(),"block.note_block.bass",Sound.Source.PLAYER,.5f,.7f,false);
    }
    static boolean shouldWarnLowBagSpace(FishingReceipt receipt) {
        boolean discardedAtFull = receipt.discarded().values().stream().anyMatch(n -> n > 0)
                && receipt.remainingBagSlots() == 0;
        return !discardedAtFull
                && receipt.consumedBagSlot()
                && receipt.remainingBagSlots() >= 0
                && receipt.remainingBagSlots() <= InventoryActions.LOW_BAG_SPACE_THRESHOLD;
    }
    public void saved(Player player,FishingReceipt receipt) {
        message(player,"P_9707");
        if(receipt.discarded().values().stream().anyMatch(n->n>0) && receipt.remainingBagSlots()==0) {
            message(player,"fishing_inventory_full");deny(player);
        } else if(shouldWarnLowBagSpace(receipt)) {
            message(player,"P_5244",receipt.remainingBagSlots());deny(player);
        }
        if(receipt.accepted().values().stream().anyMatch(n->n>0))sound(player,player.getPosition(),"entity.item.pickup",Sound.Source.PLAYER,.45f,1.35f,false);
    }
    public void refreshFailed(Player player){message(player,"refresh_failed");}
    public void rejected(Player player){message(player,"save_rejected");}
    public void pending(Player player){message(player,"save_pending");}
}
