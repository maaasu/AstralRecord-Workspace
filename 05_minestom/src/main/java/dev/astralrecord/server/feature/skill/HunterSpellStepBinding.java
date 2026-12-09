package dev.astralrecord.server.feature.skill;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.scripting.HunterSpellStepPublication;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.DoublePredicate;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** 隔離候補。状態はプレイヤーの所有スレッドだけで読む。ゲストや通信を戦闘経路から実行しない。 */
public final class HunterSpellStepBinding {
    public enum Dodge { DENIED, STANDARD, FREE }

    /** Player・Instance・Runtime は参照同一性で照合する。UUID やキャラ枠だけでは区別しない。 */
    public record Owner(Player player, Instance instance, Object runtime, long characterGeneration, long activity) {
        public Owner {
            Objects.requireNonNull(player);
            Objects.requireNonNull(instance);
            Objects.requireNonNull(runtime);
        }

        public boolean present() {
            return player.isOnline() && !player.isDead() && player.getInstance() == instance;
        }

        public boolean same(Owner current) {
            return current != null && player == current.player && instance == current.instance && runtime == current.runtime
                    && characterGeneration == current.characterGeneration && activity == current.activity;
        }
    }

    private final BooleanSupplier owningThread;
    private final long legacyWindowFallback;
    private Grant pending;

    public HunterSpellStepBinding(BooleanSupplier owningThread, long legacyWindowFallback) {
        this.owningThread = Objects.requireNonNull(owningThread);
        this.legacyWindowFallback = legacyWindowFallback;
    }

    private record Grant(Admission source, Long expires) {}
    public record Admission(Owner owner, HunterSpellStepPublication publication, BooleanSupplier sourcePresent) {}

    public Admission admit(Owner owner, HunterSpellStepPublication publication, BooleanSupplier sourcePresent) {
        requireOwnerThread();
        Objects.requireNonNull(sourcePresent);
        return owner == null || publication == null || !owner.present() ? null : new Admission(owner, publication, sourcePresent);
    }

    /**
     * 詠唱が成功した同じ呼び出し内だけで実行する。古い成功通知は新しい待機状態を上書きしない。
     * boundParams は現在の選択セットのバインド・職業・装備条件を同じマスターで解決した値。
     */
    public void accept(Admission captured, Owner current, HunterSpellStepPublication currentPublication, JsonObject boundParams,
                boolean accepted, boolean ranged, long now) {
        requireOwnerThread();
        if (!accepted || !ranged || boundParams == null || captured == null || currentPublication == null
                || captured.publication != currentPublication || !captured.owner.same(current)
                || !current.present() || !captured.sourcePresent.getAsBoolean()) return;
        var deadline = currentPublication.program().armExpiry(now, true, true, true, true, boundParams, legacyWindowFallback);
        if (deadline != null) pending = new Grant(captured, deadline);
    }

    /**
     * 生産側は直前に承認世代を一度だけ読む。既存のローカル spend を同期実行し、その同じ決定で消費する。
     * callback に待機・I/O・別スレッド・再入を許さない。音や移動はこの結果を受けてホスト側で一回だけ行う。
     */
    public Dodge groundDodge(Owner owner, HunterSpellStepPublication publication, boolean bound, long now,
                      double baseEnergy, DoublePredicate spend) {
        requireOwnerThread();
        if (owner == null || !owner.present()) {
            pending = null;
            return Dodge.DENIED;
        }
        var grant = currentGrant(owner, publication, now);
        var program = publication == null ? null : publication.program();
        boolean free = grant != null && program.quoteFree(grant.expires, now, bound, true,
                grant.source.sourcePresent.getAsBoolean());
        if (!spend.test(free ? 0d : baseEnergy)) return Dodge.DENIED;
        if (!free) return Dodge.STANDARD;
        // Local charge/ENG spend cannot change eligibility or the owner. Compare the grant
        // reference as well so a replacement can never be consumed by this invocation.
        if (pending == grant && program.consumeFree(grant.expires, now, bound, true, true, true, true)) pending = null;
        return Dodge.FREE;
    }

    private Grant currentGrant(Owner owner, HunterSpellStepPublication publication, long now) {
        var grant = pending;
        if (grant != null && (grant.source.publication != publication || !grant.source.owner.same(owner) || grant.expires <= now)) {
            pending = null;
            return null;
        }
        return grant;
    }

    public void clear() {
        requireOwnerThread();
        pending = null;
    }

    private void requireOwnerThread() {
        if (!owningThread.getAsBoolean()) throw new IllegalStateException("Spell Step requires the owning thread");
    }
}
