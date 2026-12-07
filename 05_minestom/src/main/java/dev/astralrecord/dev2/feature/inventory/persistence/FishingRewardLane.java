package dev.astralrecord.dev2.feature.inventory.persistence;

import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/** 所持品用の直列キュー内で呼ぶ釣果確定処理。ゲーム起動時の組み込みは別に行う。 */
public final class FishingRewardLane {
    private final FishingSnapshotFiles plans;
    private final FishingSettlement settlement;

    public FishingRewardLane(FishingSnapshotFiles plans, FishingSettlement settlement) {
        this.plans = Objects.requireNonNull(plans);
        this.settlement = Objects.requireNonNull(settlement);
    }

    /** 再実行でもバッグを再計算せず、固定済み計画を先に優先する。 */
    public FishingSettlement.Entry accept(InventoryStore.View latest, FishingSettlement.Intent intent,
                                           CatchSource source, UUID activeLease) throws IOException {
        return acceptFrozen(latest, intent, () -> FishingCatchOutbox.capture(source.read()), activeLease);
    }

    public FishingSettlement.Entry acceptFrozen(InventoryStore.View latest, FishingSettlement.Intent intent,
                                                ProofSource source, UUID activeLease) throws IOException {
        if (!intent.account().equals(latest.accountId()))
            throw new IOException("釣果の保存先が一致しません");
        if (settlement.reserveIntent(intent).state() != FishingSettlement.State.NEW
                || plans.read(intent.operation()) != null || !Objects.equals(intent.lease(), activeLease))
            return settlement.advance(intent, activeLease);
        var caught = source.read();
        if (!intent.equals(caught.intent()))
            throw new IOException("釣果が保存要求と一致しません");
        var plan = FishingInventoryPlan.create(latest,caught);
        if (plan.accepted() == 0)
            return settlement.discardFullBag(intent,activeLease,plan.remainingBagSlots());
        plans.freeze(FishingInventorySnapshot.from(plan));
        return settlement.advance(intent, activeLease);
    }

    /** 既存操作の確定結果を照会する。バッグの変更計画は作り直さない。 */
    public FishingSettlement.Entry recover(FishingSettlement.Intent intent) throws IOException {
        return settlement.recover(intent);
    }

    @FunctionalInterface
    public interface ProofSource {
        FishingCatchOutbox.CatchProof read() throws IOException;
    }

    @FunctionalInterface public interface CatchSource {
        FishingSession.Catch read() throws IOException;
    }
}
