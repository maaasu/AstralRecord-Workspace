package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.life.fishing.service.FishingReceipt;
import dev.astralrecord.server.feature.life.fishing.service.FishingSettlement;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/** 固定した変更計画を同じ操作IDで保存し、共有APIの受領を照合する。 */
public final class FishingSnapshotTransport implements FishingSettlement.Transport {
    @FunctionalInterface public interface SavedPlans {
        /** 送出前に確定した計画のみ返す。バッグの再計算を行わない。 */
        FishingInventorySnapshot read(UUID operation) throws IOException;
    }

    interface Snapshots {
        boolean hasAuthority(UUID player, UUID account, UUID lease) throws IOException;
        JsonObject submit(UUID player, UUID account, UUID lease, UUID operation, JsonObject body) throws IOException;
        JsonObject find(UUID account, UUID operation) throws IOException;
    }

    private final SavedPlans plans;
    private final Snapshots api;

    public FishingSnapshotTransport(SavedPlans plans, AstralApi api) {
        this(plans, new Snapshots() {
            @Override public boolean hasAuthority(UUID player, UUID account, UUID lease) {
                return api.hasCharacterRuntime(player, account, lease);
            }
            @Override public JsonObject submit(UUID player, UUID account, UUID lease, UUID operation, JsonObject body)
                    throws IOException {
                return api.saveSettlementSnapshot(player, account, lease, operation, body);
            }
            @Override public JsonObject find(UUID account, UUID operation) throws IOException {
                return api.findInventorySnapshot(account, operation);
            }
        });
    }

    FishingSnapshotTransport(SavedPlans plans, Snapshots api) {
        this.plans = Objects.requireNonNull(plans);
        this.api = Objects.requireNonNull(api);
    }

    @Override public FishingSettlement.Reply submit(FishingSettlement.Intent intent) throws IOException {
        var plan = load(intent);
        if (!api.hasAuthority(plan.player(), intent.account(), intent.lease()))
            return new FishingSettlement.Reply(true, null);
        try {
            var ack = api.submit(plan.player(), intent.account(), intent.lease(), intent.operation(), plan.body());
            return new FishingSettlement.Reply(false, plan.confirm(ack));
        } catch (AstralApi.SnapshotConflict conflict) {
            if (!conflict.staleInventoryVersion()) throw conflict;
            // 競合した固定版は再計画しない。同じIDが直前に確定していれば、その応答を採用する。
            var receipt = find(intent);
            return new FishingSettlement.Reply(receipt == null, receipt);
        }
    }

    @Override public FishingReceipt find(FishingSettlement.Intent intent) throws IOException {
        var plan = load(intent);
        var ack = api.find(intent.account(), intent.operation());
        return ack == null ? null : plan.confirm(ack);
    }

    private FishingInventorySnapshot load(FishingSettlement.Intent intent) throws IOException {
        var plan = plans.read(intent.operation());
        if (plan == null || !intent.operation().equals(plan.operation()) || !intent.account().equals(plan.account())
                || !intent.lease().equals(plan.lease()) || !intent.item().equals(plan.item())
                || plan.accepted() > intent.amount() || plan.discarded() != intent.amount() - plan.accepted())
            throw new IOException("保存済みの釣果計画が一致しません");
        return plan;
    }
}
