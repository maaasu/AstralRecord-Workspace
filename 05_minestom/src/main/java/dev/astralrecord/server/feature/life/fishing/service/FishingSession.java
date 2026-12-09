package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.feature.life.fishing.model.FishingMasters.FishDefinition;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** 1キャストの決着。Minestomのinstance tickから呼び、HTTPや付与はコールバックへ委譲する。 */
public final class FishingSession implements AutoCloseable {
    public enum Phase { WAITING, BATTLE, LANDING, HANGING, RELEASED, FINISHED }
    public enum Result { NONE, CAUGHT, ESCAPED, CANCELLED }
    public record Identity(UUID player, UUID character, UUID connection, UUID lease, UUID rodInstance) {
        public Identity { Objects.requireNonNull(player); Objects.requireNonNull(character); Objects.requireNonNull(connection);
            Objects.requireNonNull(lease); }
    }
    public record Catch(UUID operation, Identity identity, FishingCatalog.Definition definition, FishDefinition fish) {}
    private static final int MAX_SESSION_TICKS = 72_000;
    private final Identity identity;
    private final FishingCatalog.Definition definition;
    private final double lineLength, attack;
    private final Consumer<Catch> onCaught;
    private final Runnable cleanup;
    private final UUID operation = UUID.randomUUID();
    private volatile Phase phase = Phase.WAITING;
    private volatile Result result = Result.NONE;
    private FishDefinition fish;
    private double distance;
    private int ticks, phaseTicks, lastReelTick = Integer.MIN_VALUE / 2;

    /** cleanupはタスク・魚・糸・バー・戦闘登録を破棄する。成功前に必ず一度実行する。 */
    public FishingSession(Identity identity, FishingCatalog.Definition definition, double lineLength, double attack,
                          Consumer<Catch> onCaught, Runnable cleanup) {
        this.identity = Objects.requireNonNull(identity); Objects.requireNonNull(identity.rodInstance()); this.definition = Objects.requireNonNull(definition);
        if (!Double.isFinite(lineLength) || lineLength <= 0 || !Double.isFinite(attack) || attack <= 0)
            throw new IllegalArgumentException("Invalid rod status");
        this.lineLength = lineLength; this.attack = attack;
        this.onCaught = Objects.requireNonNull(onCaught); this.cleanup = Objects.requireNonNull(cleanup);
    }

    public Phase phase() { return phase; }
    public Result result() { return result; }
    public double distance() { return distance; }
    public int phaseTicks() { return phaseTicks; }
    public FishDefinition fish() { return fish; }
    public boolean reservesInput() { return phase != Phase.RELEASED && phase != Phase.FINISHED; }
    public boolean hanging() { return phase == Phase.HANGING; }
    public Identity identity() { return identity; }
    public FishingCatalog.Definition definition() { return definition; }

    /** 水路を移動した魚の食いつきが確定した時だけ呼ぶ。範囲外・別世代の魚は受け付けない。 */
    public synchronized void bite(FishDefinition selected, double eyeDistance) {
        if (phase != Phase.WAITING) return;
        if (!Double.isFinite(eyeDistance) || eyeDistance < 0
                || definition.range().fish().stream().noneMatch(c -> c.fishId().equals(selected.id()))
                || !selected.equals(definition.catalog().fish(selected.id()))) throw new IllegalArgumentException("Invalid fishing bite");
        fish = selected; distance = Math.min(eyeDistance, lineLength * .65); transition(Phase.BATTLE);
    }

    /** 現在の接続・キャラクター・竿を照合する。解放後は竿の持ち替えを許す。 */
    public void tick(Identity current, boolean sameInstance, boolean alive, boolean hookInWater,
                     double movementAway, boolean fishTouchesWater) {
        tick(current, sameInstance, alive, hookInWater, movementAway, fishTouchesWater, true);
    }

    /** landingClearはSceneが釣り上げの最終位置までの衝突判定を通った場合だけtrue。 */
    public synchronized void tick(Identity current, boolean sameInstance, boolean alive, boolean hookInWater,
                     double movementAway, boolean fishTouchesWater, boolean landingClear) {
        if (phase == Phase.FINISHED) return;
        if (!currentOwner(current) || !sameInstance || !alive
                || phase != Phase.RELEASED && !identity.rodInstance().equals(current.rodInstance())) { close(); return; }
        if (!Double.isFinite(movementAway) || movementAway < 0) { close(); return; }
        ticks++; phaseTicks++;
        if (ticks >= MAX_SESSION_TICKS) { escape(); return; }
        var rules = definition.rules();
        switch (phase) {
            case WAITING -> { if (!hookInWater || phaseTicks >= rules.waitingTicks()) escape(); }
            case BATTLE -> {
                distance += movementAway + fish.pullPerTick();
                if (distance > lineLength + 1.0E-8) escape();
            }
            case LANDING -> { if (phaseTicks >= rules.landingTicks() && landingClear) transition(Phase.HANGING); }
            case HANGING -> { if (phaseTicks >= rules.hangingTicks()) transition(Phase.RELEASED); }
            case RELEASED -> { if (fishTouchesWater || phaseTicks >= rules.escapeTicks()) escape(); }
            case FINISHED -> { }
        }
    }

    public double gauge() {
        int attackTicks = definition.rules().attackTicks();
        int turn = phaseTicks % definition.rules().turnTicks();
        return turn >= attackTicks ? .01 : Math.max(0, 1 - Math.abs(turn - attackTicks / 2d) / (attackTicks / 2d));
    }

    /** Javaの左右クリックと統合版の攻撃/使うを同じクールダウンへ接続する。 */
    public synchronized boolean reel() {
        var rules = definition.rules();
        if (phase != Phase.BATTLE || phaseTicks % rules.turnTicks() >= rules.attackTicks()
                || ticks - lastReelTick < rules.reelCooldownTicks()) return false;
        lastReelTick = ticks;
        distance = Math.max(0, distance - rules.reelMultiplier() * attack * gauge());
        phaseTicks = phaseTicks / rules.turnTicks() * rules.turnTicks() + rules.attackTicks();
        if (distance <= 0) transition(Phase.LANDING);
        return true;
    }

    public synchronized void rightClick() {
        switch (phase) {
            case WAITING -> close();
            case BATTLE -> reel();
            case HANGING -> transition(Phase.RELEASED);
            default -> { }
        }
    }

    /** G5で確定した所有者/ペットによる撃破のみ。通常討伐クエスト/戦利品には再通知しない。 */
    public void defeated(Identity current, boolean sameInstance, boolean alive, boolean touchesWater) {
        Catch completed=null;
        try {
            synchronized(this) {
                if (phase != Phase.RELEASED) return;
                if (!currentOwner(current) || !sameInstance || !alive || touchesWater) { close(); return; }
                completed=new Catch(operation,identity,definition,fish);
                finish(Result.CAUGHT);
            }
        } finally {
            // 接続queueのロックを取る報酬通知は、engineのmonitorを解放してから呼ぶ。
            if(completed!=null)onCaught.accept(completed);
        }
    }

    private boolean currentOwner(Identity current) {
        return current != null && identity.player().equals(current.player()) && identity.character().equals(current.character())
                && identity.connection().equals(current.connection()) && identity.lease().equals(current.lease());
    }
    private void transition(Phase next) { phase = next; phaseTicks = 0; }
    private void escape() { finish(Result.ESCAPED); }
    private void finish(Result outcome) {
        if (phase == Phase.FINISHED) return;
        phase = Phase.FINISHED; result = outcome; cleanup.run();
    }
    @Override public synchronized void close() { finish(Result.CANCELLED); }
}
