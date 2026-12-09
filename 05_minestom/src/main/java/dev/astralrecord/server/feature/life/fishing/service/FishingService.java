package dev.astralrecord.server.feature.life.fishing.service;

import java.util.*;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.*;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** U1/G5/U3の契約を渡してから一度だけ登録するMinestom着水後入口。HTTPはこのtick内で行わない。 */
public final class FishingService implements AutoCloseable {
    public record Context(FishingSession.Identity identity, FishingCatalog.Definition definition,
                          double castDistance, double rodAttack, boolean canCast) {
        public Context { Objects.requireNonNull(identity); }
    }
    /** 投擲時に作る一回限りの票。所有者・竿・instance・定義世代は着水まで差し替えない。 */
    public static final class Launch {
        private final FishingService owner;
        private final Context context;
        private final Instance instance;
        private final Player recipient;
        private final java.util.concurrent.atomic.AtomicBoolean retired = new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicBoolean used = new java.util.concurrent.atomic.AtomicBoolean();
        private Launch(FishingService owner, Player recipient, Context context, Instance instance) {
            this.owner = owner; this.recipient = recipient; this.context = context; this.instance = instance;
        }
        public Context context() { return context; }
        public Instance instance() { return instance; }
    }

    public record Observation(boolean sameInstance, boolean hookInWater, double movementAway,
                              boolean fishTouchesWater, boolean landingClear) {}
    /** 使用中のロッド・選択キャラクター・leaseを、読み込み済み状態から解決する。 */
    @FunctionalInterface public interface Contexts {
        Context current(Player player);
        default Context live(Player player,Launch launch) {return current(player);}
    }
    /** G5の所有者/ペット撃破とU3の両版表示を所有するscene。全callbackはplayer.schedulerの同じlaneへ渡す。closeはタスク外のentityも全回収する。 */
    public interface Scene extends AutoCloseable {
        void tick(FishingSession session);
        Observation observe();
        default void synchronize(FishingSession session) {}
        default void onReel(boolean landing) {}
        void onDefeated(Runnable callback);
        void onBite(java.util.function.BiConsumer<dev.astralrecord.server.feature.life.fishing.model.FishingMasters.FishDefinition, Double> callback);
        @Override void close();
    }
    /** 仮想キャストが着水した後にsceneを作る。飛行/回収入力はU1のキャスト側が所有する。 */
    @FunctionalInterface public interface Scenes { Scene open(Player player, Context context); }
    private final Contexts contexts;
    private final Scenes scenes;
    private final java.util.function.BiConsumer<Player, FishingSession.Catch> catches;
    private final EventNode<Event> events = EventNode.all("astral-fishing");
    private final Map<Player, Active> active = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Player,Set<Launch>> launches = new java.util.concurrent.ConcurrentHashMap<>();
    private EventNode<Event> parent;
    private volatile boolean closed;

    private static final class Active {
        final Instance instance;
        final Context context;
        final Launch launch;
        Scene scene;
        FishingSession session;
        Task task;
        Active(Player player, Context context,Launch launch) { this.instance=player.getInstance();this.context=context;this.launch=launch; }
        private boolean disposed;
        synchronized void install(Task task) { this.task = task; if (disposed) task.cancel(); }
        void close() {
            Task pending;
            synchronized (this) { if (disposed) return; disposed = true; pending = task; }
            try { if (pending != null) pending.cancel(); }
            finally { if (scene != null) scene.close(); }
        }
    }

    /** catchesはPlayerSessionsの直列キューへ保存を予約する。別キャラへ結果を配信しない。 */
    public FishingService(Contexts contexts, Scenes scenes,
                          java.util.function.BiConsumer<Player, FishingSession.Catch> catches) {
        this.contexts = Objects.requireNonNull(contexts); this.scenes = Objects.requireNonNull(scenes);
        this.catches = Objects.requireNonNull(catches);
        events.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            if (event.isCancelled() || event.getOldSlot() == event.getNewSlot()) return;
            var value = active.get(event.getPlayer());
            if (value != null && value.session.hanging()) event.setCancelled(true);
        });
        events.addListener(PlayerDisconnectEvent.class, event -> cancel(event.getPlayer()));
        events.addListener(PlayerMoveEvent.class, event -> {
            var value = active.get(event.getPlayer());
            // 通常移動は糸の張力としてSceneへ渡す。瞬間移動/instance変更はホストからcancelも呼ぶ。
            if (value != null && event.getPlayer().getInstance() != value.instance) cancel(event.getPlayer());
        });
    }

    /** U1は釣り入力の消費結果を先に見てNPC/武器へ渡す。二重登録は禁止。 */
    public void register(EventNode<Event> parent) {
        if (this.parent != null || closed) throw new IllegalStateException("Fishing already registered or closed");
        this.parent = Objects.requireNonNull(parent); parent.addChild(events);
    }

    /** U1から1回だけ渡す。非進行中の入力は消費せず、仮想キャスト側へ戻す。 */
    public boolean rightClick(Player player) {
        if (closed) return false;
        Active current = active.get(player);
        if (current == null) return false;
        if (!validInput(player, current)) { cancel(player); return true; }
        boolean consumed = current.session.reservesInput();
        try {
            boolean reeled=current.session.phase()==FishingSession.Phase.BATTLE && current.session.reel();
            if(!reeled && current.session.phase()!=FishingSession.Phase.BATTLE)current.session.rightClick();
            if(reeled)current.scene.onReel(current.session.phase()==FishingSession.Phase.LANDING);
            if(current.session.phase()!=FishingSession.Phase.FINISHED) current.scene.synchronize(current.session);
            return consumed;
        } catch (RuntimeException failure) { current.session.close(); throw failure; }
    }

    /** 通常の竿入力の投擲時に取得する。着水時にcurrentから定義を選び直さない。 */
    public Launch capture(Player player) {
        Context context = contexts.current(player);
        if (closed || context == null || !context.canCast()
                || !Double.isFinite(context.castDistance()) || context.castDistance() <= 0
                || !Double.isFinite(context.rodAttack()) || context.rodAttack() <= 0
                || context.identity().rodInstance() == null || player.getInstance() == null || !player.isOnline()
                || player.isDead() || !player.getUuid().equals(context.identity().player())) return null;
        var launch = new Launch(this, player, context, player.getInstance());
        launches.computeIfAbsent(player, ignored -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(launch);
        if(closed) { retire(launch);return null; }
        return launch;
    }

    /** 定義の更新は許すが、投擲時と別の竿・キャラ・接続・lease・instanceへの引継ぎは拒否する。 */
    public boolean matches(Player player, Launch launch) {
        if (launch == null || launch.owner != this || launch.recipient != player || launch.retired.get() || closed || player.getInstance() != launch.instance
                || !player.isOnline() || player.isDead()) return false;
        Context now = contexts.live(player,launch);
        return now != null && now.canCast() && launch.context.identity().equals(now.identity());
    }

    public boolean startSubmerged(Player player, Launch launch) {
        if (active.containsKey(player) || !matches(player, launch) || launch.context.definition()==null || launch.used.get()) return false;
        return startSubmerged(player, launch, scenes.open(player, launch.context));
    }

    /** キャストで保持した票と具体Sceneを使う。失敗時も渡されたSceneは必ず回収する。 */
    public boolean startSubmerged(Player player, Launch launch, Scene scene) {
        Objects.requireNonNull(scene);
        boolean accepted;
        try { accepted=matches(player,launch) && launch.context.definition()!=null && !active.containsKey(player) && launch.used.compareAndSet(false,true); }
        catch(RuntimeException failure) { try {scene.close();}catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}throw failure; }
        if(!accepted) {scene.close();return false;}
        Context context = launch.context;
        Active value = new Active(player, context,launch);
        try {
            value.scene = scene;
            value.session = new FishingSession(context.identity(), context.definition(), context.castDistance(), context.rodAttack(),
                    caught -> catches.accept(player, caught), () -> { active.remove(player, value); value.close(); });
            if (active.putIfAbsent(player, value) != null) { value.session.close(); return false; }
            if (closed) { value.session.close(); return false; }
            value.scene.onBite((fish, distance) -> {
                if (active.get(player) == value) value.session.bite(fish, distance);
            });
            // Scene/G5はplayerの同じlaneで確定時に直接通知する。翌tickへ遅延させない。
            value.scene.onDefeated(() -> {
                if (active.get(player) != value || value.session.phase() != FishingSession.Phase.RELEASED) return;
                Context now = contexts.live(player,value.launch);
                var observed = value.scene.observe();
                value.session.defeated(now == null ? null : now.identity(), observed.sameInstance() && player.getInstance() == value.instance,
                        player.isOnline() && !player.isDead(), observed.fishTouchesWater());
            });
            value.install(player.scheduler().buildTask(() -> tick(player, value)).delay(TaskSchedule.tick(1))
                    .repeat(TaskSchedule.tick(1)).schedule());
            return true;
        } catch (RuntimeException failure) {
            active.remove(player, value);
            if (value.session != null) value.session.close(); else value.close();
            throw failure;
        }
    }

    public boolean leftClick(Player player) {
        Active value = active.get(player);
        if (value == null || !value.session.reservesInput()) return false;
        if (!validInput(player, value)) cancel(player);
        else try { if(value.session.reel())value.scene.onReel(value.session.phase()==FishingSession.Phase.LANDING);value.scene.synchronize(value.session); }
        catch (RuntimeException failure) { value.session.close(); throw failure; }
        return true;
    }
    public FishingSession.Phase phase(Player player) { Active value=active.get(player);return value==null?null:value.session.phase(); }
    public boolean hanging(Player player) { Active value = active.get(player); return value != null && value.session.hanging(); }
    public boolean reservesInput(Player player) { Active value = active.get(player); return value != null && value.session.reservesInput(); }

    private boolean validInput(Player player, Active value) {
        Context now = contexts.live(player,value.launch);
        if (now == null || !player.isOnline() || player.isDead() || player.getInstance() != value.instance) return false;
        var expected = value.context.identity(); var actual = now.identity();
        return expected.player().equals(actual.player()) && expected.character().equals(actual.character())
                && expected.connection().equals(actual.connection()) && expected.lease().equals(actual.lease())
                && (value.session.phase() == FishingSession.Phase.RELEASED || expected.rodInstance().equals(actual.rodInstance()));
    }

    private void tick(Player player, Active value) {
        if (active.get(player) != value) return;
        try {
            Context now = contexts.live(player,value.launch);
            var observed = value.scene.observe();
            value.session.tick(now == null ? null : now.identity(), observed.sameInstance() && player.getInstance() == value.instance,
                    player.isOnline() && !player.isDead(), observed.hookInWater(), observed.movementAway(), observed.fishTouchesWater(), observed.landingClear());
            if (value.session.phase() != FishingSession.Phase.FINISHED) value.scene.tick(value.session);
        } catch (RuntimeException failure) {
            value.session.close(); throw failure;
        }
    }

    /** キャラクター切替・テレポート・転送開始の前にもホストから呼ぶ。終了で釣果は付けない。 */
    public void retire(Launch launch) {
        if(launch==null || launch.owner!=this) return;
        launch.retired.set(true);
        var issued=launches.get(launch.recipient);if(issued!=null) { issued.remove(launch);if(issued.isEmpty()) launches.remove(launch.recipient,issued); }
    }
    public void cancel(Player player) {
        var issued=launches.remove(player);if(issued!=null) issued.forEach(launch->launch.retired.set(true));
        Active value=active.get(player);if(value!=null) value.session.close();
    }
    public int launchCount(Player player) {var issued=launches.get(player);return issued==null?0:issued.size();}
    public int activeCount() { return active.size(); }
    @Override public void close() {
        if (closed) return;
        closed = true;
        launches.values().forEach(issued->issued.forEach(launch->launch.retired.set(true)));launches.clear();
        RuntimeException failure = null;
        try {
            for (var value : List.copyOf(active.values())) {
                try { value.session.close(); }
                catch (RuntimeException error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
            }
        } finally { if (parent != null) parent.removeChild(events); }
        if (failure != null) throw failure;
    }
}
