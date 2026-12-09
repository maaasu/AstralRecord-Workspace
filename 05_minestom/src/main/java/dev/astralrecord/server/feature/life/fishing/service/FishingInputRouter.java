package dev.astralrecord.server.feature.life.fishing.service;

import java.util.*;
import java.util.function.Function;
import net.minestom.server.entity.*;
import net.minestom.server.event.*;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.*;

/** U1の正規化済み物理入力を一度だけ選択する。独立EventNodeは本体登録の結合試験用。 */
public final class FishingInputRouter implements AutoCloseable {
    public enum Kind { RIGHT, LEFT }
    public enum Result { FISHING, FORWARDED, PASS, IN_FLIGHT }
    public record Input(Player player,UUID gesture,Kind kind,PlayerHand hand,Entity target) {
        public Input { Objects.requireNonNull(player);Objects.requireNonNull(gesture);Objects.requireNonNull(kind);Objects.requireNonNull(hand); }
    }
    /** U1が距離/優先順で選択した通常候補。最初のuse/swingにも同じ標的を渡す。 */
    @FunctionalInterface public interface Targets { Entity selected(Player player,Kind kind); }
    @FunctionalInterface public interface Tokens { UUID gesture(Player player,Kind kind); }
    private record Connection(UUID player,Player connection) {}
    private final FishingCastController fishing;
    private final Function<Input,Boolean> ordinary;
    private static final class History {
        final LinkedHashMap<UUID,Result> complete=new LinkedHashMap<>();
        final Set<UUID> inFlight=new HashSet<>();
    }
    private final Map<Connection,History> consumed=new java.util.concurrent.ConcurrentHashMap<>();
    private final EventNode<Event> events=EventNode.all("astral-fishing-input");
    private EventNode<Event> parent;
    private volatile boolean closed;
    /** ordinaryのtrueはCLAIM_AND_CANCEL。既に実行した通常候補をバニラへ重ねて渡さない。 */
    public FishingInputRouter(FishingCastController fishing,Function<Input,Boolean> ordinary) {
        this.fishing=Objects.requireNonNull(fishing);this.ordinary=Objects.requireNonNull(ordinary);
    }
    /** 同じ物理入力のuse/interaction/arm/attackに、U1は同一gestureを渡す。 */
    public Result route(Input input) {
        if(closed) return Result.PASS;
        var key=new Connection(input.player().getUuid(),input.player());
        var history=consumed.computeIfAbsent(key,ignored->new History());
        synchronized(history) {
            Result prior=history.complete.get(input.gesture());if(prior!=null) return prior;
            if(!history.inFlight.add(input.gesture())) return Result.IN_FLIGHT;
            try {
                boolean ordinaryTried=false,forwarded=false;
                if(input.kind()==Kind.RIGHT && input.target()!=null && !fishing.reservesInput(input.player())) {
                    ordinaryTried=true;forwarded=Boolean.TRUE.equals(ordinary.apply(input));
                }
                boolean claimed=!forwarded && (fishing.hanging(input.player()) || input.hand()==PlayerHand.MAIN)
                        && (input.kind()==Kind.RIGHT?fishing.rightClick(input.player()):fishing.leftClick(input.player()));
                Result result=forwarded?Result.FORWARDED:claimed?Result.FISHING:
                        !ordinaryTried && Boolean.TRUE.equals(ordinary.apply(input))?Result.FORWARDED:Result.PASS;
                if(result!=Result.PASS) history.complete.put(input.gesture(),result);
                return result;
            } catch(RuntimeException failure) {
                // 副作用の有無が分からない同じ物理入力を、例外後に再実行しない。
                history.complete.put(input.gesture(),Result.FISHING);throw failure;
            } finally {
                history.inFlight.remove(input.gesture());
                while(history.complete.size()>64) history.complete.remove(history.complete.keySet().iterator().next());
            }
        }
    }
    /** 本体では既存NPC/通常攻撃をordinaryへ集約する。このnodeを既存listenerへ重ねて登録しない。 */
    public void register(EventNode<Event> parent,Tokens tokens,Targets targets) {register(parent,tokens,targets,true);}
    public void register(EventNode<Event> parent,Tokens tokens,Targets targets,boolean useItem) {
        if(this.parent!=null || closed) throw new IllegalStateException("Input router already registered");
        Objects.requireNonNull(tokens);Objects.requireNonNull(targets);
        if(useItem)events.addListener(PlayerUseItemEvent.class,event->{
            if(event.isCancelled()) return;
            try {
                var result=route(new Input(event.getPlayer(),tokens.gesture(event.getPlayer(),Kind.RIGHT),Kind.RIGHT,event.getHand(),targets.selected(event.getPlayer(),Kind.RIGHT)));
                if(result!=Result.PASS) event.setCancelled(true);
            } catch(RuntimeException failure) {event.setCancelled(true);throw failure;}
        });
        events.addListener(PlayerUseItemOnBlockEvent.class,event->route(new Input(event.getPlayer(),tokens.gesture(event.getPlayer(),Kind.RIGHT),Kind.RIGHT,event.getHand(),targets.selected(event.getPlayer(),Kind.RIGHT))));
        events.addListener(PlayerEntityInteractEvent.class,event->route(new Input(event.getPlayer(),tokens.gesture(event.getPlayer(),Kind.RIGHT),Kind.RIGHT,event.getHand(),event.getTarget())));
        events.addListener(PlayerHandAnimationEvent.class,event->{
            if(event.isCancelled()) return;
            try {
                var result=route(new Input(event.getPlayer(),tokens.gesture(event.getPlayer(),Kind.LEFT),Kind.LEFT,event.getHand(),targets.selected(event.getPlayer(),Kind.LEFT)));
                if(result!=Result.PASS) event.setCancelled(true);
            } catch(RuntimeException failure) {event.setCancelled(true);throw failure;}
        });
        events.addListener(EntityAttackEvent.class,event->{
            if(event.getEntity() instanceof Player player) route(new Input(player,tokens.gesture(player,Kind.LEFT),Kind.LEFT,PlayerHand.MAIN,event.getTarget()));
        });
        events.addListener(PlayerDisconnectEvent.class,event->{
            fishing.cancel(event.getPlayer());consumed.remove(new Connection(event.getPlayer().getUuid(),event.getPlayer()));
        });
        this.parent=Objects.requireNonNull(parent);parent.addChild(events);
    }
    @Override public void close() { closed=true;try { fishing.close(); } finally { consumed.clear();if(parent!=null) parent.removeChild(events); } }
}
