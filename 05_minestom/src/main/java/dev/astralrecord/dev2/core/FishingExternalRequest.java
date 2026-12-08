package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import dev.astralrecord.dev2.feature.inventory.persistence.FishingRewardLane;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** 既存の外部所持品処理へ、釣果固有の「結果不明では再送しない」規則を持ち込む。 */
final class FishingExternalRequest implements ExternalInventoryActions.Request {
    private static final Gson JSON = new Gson();
    private final FishingRewardLane lane;
    private final InventoryStore.View baseline;
    private final FishingCatchOutbox.CatchProof caught;
    private final FishingSettlement.Intent intent;
    private final Supplier<UUID> activeLease;

    FishingExternalRequest(FishingRewardLane lane, InventoryStore.View baseline,
                           FishingSession.Catch caught, Supplier<UUID> activeLease) throws IOException {
        this(lane, baseline, FishingCatchOutbox.capture(caught), activeLease);
    }

    FishingExternalRequest(FishingRewardLane lane, InventoryStore.View baseline,
                           FishingCatchOutbox.CatchProof caught, Supplier<UUID> activeLease) {
        this.lane = Objects.requireNonNull(lane);
        this.baseline = Objects.requireNonNull(baseline);
        this.caught = Objects.requireNonNull(caught);
        this.activeLease = Objects.requireNonNull(activeLease);
        intent = caught.intent();
    }

    @Override public JsonObject submit() throws IOException {
        UUID lease = activeLease.get();
        if (!intent.lease().equals(lease)) return status("STALE");
        var result = lane.acceptFrozen(baseline, intent, () -> caught, lease);
        var confirmed = terminal(result);
        if (confirmed == null) throw new IOException("釣果の確定結果を確認できません");
        return confirmed;
    }

    @Override public JsonObject findReceipt() throws IOException {
        return terminal(lane.recover(intent));
    }

    @Override public boolean readReceiptOnlyAfterUncertain() { return true; }

    private JsonObject terminal(FishingSettlement.Entry result) {
        return switch (result.state()) {
            case NEW, PENDING -> null;
            case REJECTED -> status("REJECTED");
            case DISCARDED, SAVED -> {
                var response = status(result.state() == FishingSettlement.State.SAVED ? "COMPLETED" : "DISCARDED");
                response.add("fishingReceipt", JSON.toJsonTree(result.receipt()));
                yield response;
            }
        };
    }

    private JsonObject status(String value) {
        var response = new JsonObject();
        response.addProperty("status", value);
        response.addProperty("operationId", intent.operation().toString());
        return response;
    }
}
