package dev.astralrecord.server.feature.life.fishing.service;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/** 成立済み釣果の計画に必要な定義を固定し、保存キューがまだ実行できない間も保持する。 */
public final class FishingCatch {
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

    private FishingCatch() {}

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
}
