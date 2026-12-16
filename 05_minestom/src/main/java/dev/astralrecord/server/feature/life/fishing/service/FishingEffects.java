package dev.astralrecord.server.feature.life.fishing.service;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;

/** 表示・音の所有者。保存やダメージは実行しない。 */
public interface FishingEffects {
    /** 表示例外はゲーム判定へ戻さず、既存の診断経路へ送る。 */
    default void failed(RuntimeException failure){net.minestom.server.MinecraftServer.getExceptionManager().handleException(failure);}
    static FishingEffects safe(FishingEffects delegate){return delegate instanceof Guard?delegate:new Guard(java.util.Objects.requireNonNull(delegate));}
    final class Guard implements FishingEffects {
        private final FishingEffects delegate;private final boolean owns;
        Guard(FishingEffects delegate){this.delegate=delegate;boolean value=false;try{value=delegate.ownsCastDisplay();}catch(RuntimeException failure){failed(failure);}owns=value;}
        private void run(Runnable action){try{action.run();}catch(RuntimeException failure){failed(failure);}}
        @Override public void failed(RuntimeException failure){try{delegate.failed(failure);}catch(RuntimeException ignored){ /* 診断の二次例外は進行へ波及させない */ }}
        @Override public boolean ownsCastDisplay(){return owns;}
        @Override public void castFrame(Player p,Pos t,Pos h,double l,boolean taut){run(()->delegate.castFrame(p,t,h,l,taut));}
        @Override public void castClosed(Player p){run(()->delegate.castClosed(p));}
        @Override public void clearWater(Player p){run(()->delegate.clearWater(p));}
        @Override public void shutdown(){run(delegate::shutdown);}
        @Override public void wake(Player p,Pos at){run(()->delegate.wake(p,at));}
        @Override public void cast(Player p,Pos at){run(()->delegate.cast(p,at));}
        @Override public void retrieve(Player p,Pos at){run(()->delegate.retrieve(p,at));}
        @Override public void water(Player p,Pos at){run(()->delegate.water(p,at));}
        @Override public void nibble(Player p,Pos at){run(()->delegate.nibble(p,at));}
        @Override public void reel(Player p,boolean landing){run(()->delegate.reel(p,landing));}
        @Override public void hurt(Player p,Pos at){run(()->delegate.hurt(p,at));}
        @Override public void flop(Player p,Pos at,boolean land){run(()->delegate.flop(p,at,land));}
        @Override public void frame(Player p,FishingSession s,Pos at,double health){run(()->delegate.frame(p,s,at,health));}
        @Override public void frame(Player p,FishingSession s,Pos at,double health,double max){run(()->delegate.frame(p,s,at,health,max));}
        @Override public void closed(Player p,FishingSession.Result result){run(()->delegate.closed(p,result));}
        @Override public void released(Player p){run(()->delegate.released(p));}
        @Override public void noArea(Player p){run(()->delegate.noArea(p));}
        @Override public void noWater(Player p){run(()->delegate.noWater(p));}
    }
    FishingEffects NONE=new FishingEffects() {};
    default boolean ownsCastDisplay(){return false;}
    default void castFrame(Player player,Pos tip,Pos hook,double lineLength,boolean taut) {}
    default void castClosed(Player player) {}
    default void clearWater(Player player) {}
    default void shutdown() {}
    default void wake(Player player,Pos at) {}
    default void cast(Player player,Pos at) {}
    default void retrieve(Player player,Pos at) {}
    default void water(Player player,Pos at) {}
    default void nibble(Player player,Pos at) {}
    default void reel(Player player,boolean landing) {}
    default void hurt(Player player,Pos at) {}
    default void flop(Player player,Pos at,boolean landing) {}
    default void frame(Player player,FishingSession session,Pos at,double health) {}
    default void frame(Player player,FishingSession session,Pos at,double health,double maxHealth){frame(player,session,at,health);}
    default void closed(Player player,FishingSession.Result result) {}
    default void released(Player player) {}
    default void noArea(Player player) {}
    default void noWater(Player player) {}
}
