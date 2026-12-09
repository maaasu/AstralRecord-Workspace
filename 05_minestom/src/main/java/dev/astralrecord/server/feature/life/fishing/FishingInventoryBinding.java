package dev.astralrecord.server.feature.life.fishing;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.life.fishing.service.FishingCatch;
import dev.astralrecord.server.feature.inventory.persistence.FishingRewardLane;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.ExternalInventoryActions;

/** 成立した釣果ごとに一つの確定処理を作り、既存の所持品キューで処理する。 */
public final class FishingInventoryBinding implements FishingRewardQueue.Handler {
    private final ExternalInventoryActions inventory;
    private final Supplier<FishingRewardLane> lanes;
    @FunctionalInterface
    public interface Reports {
        void observe(Player player, PlayerSessions.Session session, FishingCatch.CatchProof proof,
                     CompletableFuture<JsonObject> result);
    }

    private final Reports reports;

    public FishingInventoryBinding(ExternalInventoryActions inventory, Supplier<FishingRewardLane> lanes,
                            Reports reports) {
        this.inventory = Objects.requireNonNull(inventory);
        this.lanes = Objects.requireNonNull(lanes);
        this.reports = Objects.requireNonNull(reports);
    }

    @Override public void resolve(Player player, PlayerSessions.Session session,
                                  FishingCatch.CatchProof proof) throws IOException {
        var lane = lanes.get();
        if (!proof.identity().lease().equals(session.leaseId)) throw new IOException("釣果を獲得した権限が失効しました");
        var result = inventory.applyOnConnectionQueue(player, session, proof.identity().character(), true,
                saved -> new FishingExternalRequest(lane, saved, proof, () -> session.leaseId));
        reports.observe(player, session, proof, result);
    }
}
