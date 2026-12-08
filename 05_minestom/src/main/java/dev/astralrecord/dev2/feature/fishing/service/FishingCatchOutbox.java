package dev.astralrecord.dev2.feature.fishing.service;

import dev.astralrecord.dev2.shared.persistence.LocalOperationRecords;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

/** 成立済み釣果の計画に必要な定義を固定し、保存キューがまだ実行できない間も保持する。 */
public final class FishingCatchOutbox {
    public record CatchProof(UUID operation, FishingSession.Identity identity,
                             String fish, String item, long amount, JsonObject itemDefinition) {
        public CatchProof {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(identity);
            if (fish == null || fish.isBlank() || item == null || item.isBlank() || amount <= 0) throw new IllegalArgumentException("Invalid fishing catch");
            FishingCatalog.rewardCategory(itemDefinition, item);
            FishingCatalog.validateStackLimit(itemDefinition, amount);
            itemDefinition = itemDefinition.deepCopy();
        }

        @Override public JsonObject itemDefinition() { return itemDefinition.deepCopy(); }

        public FishingSettlement.Intent intent() {
            return new FishingSettlement.Intent(operation, identity.character(), identity.lease(), item, amount);
        }
    }

    private final LocalOperationRecords<CatchProof> records;

    public FishingCatchOutbox(Path root) throws IOException {
        records = new LocalOperationRecords<>(root, CatchProof.class, "caught");
    }

    public static CatchProof capture(FishingSession.Catch caught) throws IOException {
        var fish = caught.fish();
        var catalog = caught.definition().catalog();
        if (!fish.equals(catalog.fish(fish.id()))) throw new IOException("釣果の魚と確定した定義が一致しません");
        try {
            return new CatchProof(caught.operation(), caught.identity(), fish.id(), fish.caughtItemId(),
                    fish.caughtAmount(), catalog.rewardItem(fish.caughtItemId()));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("釣果を確定するためのアイテム定義が不正です", invalid);
        }
    }

    public CatchProof reserve(FishingSession.Catch caught) throws IOException {
        var proof = capture(caught);
        return records.lock(proof.operation(), () -> {
            var existing = read(proof.operation());
            if (existing != null) {
                if (!existing.equals(proof)) throw new IOException("釣果の操作IDが別の内容で使用されています");
                return existing;
            }
            records.write(proof.operation(), proof);
            return proof;
        });
    }

    /** 確定受取または満杯による確定破棄後に限り、待機中の複製を片付ける。 */
    public boolean releaseAfterConfirmation(FishingSettlement.Entry entry) throws IOException {
        if (entry.state() != FishingSettlement.State.SAVED && entry.state() != FishingSettlement.State.DISCARDED)
            return false;
        var intent = entry.intent();
        return records.lock(intent.operation(), () -> {
            var proof = read(intent.operation());
            if (proof == null) return false;
            if (!proof.intent().equals(intent) || !intent.operation().equals(entry.receipt().operation()))
                throw new IOException("確定済みの釣果と待機中の記録が一致しません");
            return records.remove(intent.operation());
        });
    }

    public CatchProof read(UUID operation) throws IOException {
        var proof = records.read(operation);
        if (proof != null && !operation.equals(proof.operation()))
            throw new IOException("成立済み釣果の操作IDが一致しません");
        return proof;
    }
}
