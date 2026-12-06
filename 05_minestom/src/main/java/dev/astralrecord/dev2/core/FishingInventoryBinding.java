package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingRewardLane;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.entity.Player;

/** 成立済み釣果を同じ所持品キュー内で確定し、確認できた待機記録だけを閉じる。 */
final class FishingInventoryBinding implements FishingRewardQueue.Handler {
    private final ExternalInventoryActions inventory;
    private final FishingRewardLane lane;
    private final FishingCatchOutbox outbox;
    @FunctionalInterface
    interface Reports {
        void observe(Player player, PlayerSessions.Session session, FishingCatchOutbox.CatchProof proof,
                     CompletableFuture<JsonObject> result);
    }

    private final Reports reports;

    FishingInventoryBinding(ExternalInventoryActions inventory, FishingRewardLane lane, FishingCatchOutbox outbox,
                            Reports reports) {
        this.inventory = Objects.requireNonNull(inventory);
        this.lane = Objects.requireNonNull(lane);
        this.outbox = Objects.requireNonNull(outbox);
        this.reports = Objects.requireNonNull(reports);
    }

    @Override public void resolve(Player player, PlayerSessions.Session session,
                                  FishingCatchOutbox.CatchProof proof) throws IOException {
        var persisted = outbox.read(proof.operation());
        if (!proof.equals(persisted)) throw new IOException("待機中の釣果の記録が一致しません");
        if (!proof.identity().lease().equals(session.leaseId)) throw new IOException("釣果を獲得した権限が失効しました");
        var result = inventory.applyOnConnectionQueue(player, session, proof.identity().character(), true,
                saved -> new FishingExternalRequest(lane, saved, proof, () -> session.leaseId))
                .thenApply(receipt -> {
                    // 確定結果を通知できても、記録の整理に失敗した場合は復旧対象として残す。
                    if (receipt.has("fishingReceipt")) {
                        try { outbox.releaseAfterConfirmation(lane.recover(proof.intent())); }
                        catch (IOException unavailable) { System.getLogger(FishingInventoryBinding.class.getName()).log(System.Logger.Level.WARNING, "釣果の待機記録を整理できませんでした"); }
                    }
                    return receipt;
                });
        reports.observe(player, session, proof, result);
    }
}
