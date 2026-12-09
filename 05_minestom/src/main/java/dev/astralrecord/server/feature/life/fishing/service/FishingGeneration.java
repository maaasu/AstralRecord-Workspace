package dev.astralrecord.server.feature.life.fishing.service;

import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Function;

/** Completes a fishing master read only when item and fishing data belong to one Seeder generation. */
public record FishingGeneration(String revision,FishingCatalog catalog) {
    public static FishingGeneration read(MasterData.Source source,RewardItems items) throws IOException {
        String before=MasterData.seedRevision(source);
        if(!before.equals(items.revision())) throw new IOException("釣りと報酬アイテムのマスター世代が一致しません");
        var catalog=FishingCatalog.load(source,items.lookup());
        if(!before.equals(MasterData.seedRevision(source))) throw new IOException("釣りマスターの読み取り中に世代が変更されました");
        return new FishingGeneration(before,catalog);
    }

    /** Use only an immutable item catalog from the caller's already-published master generation. */
    public record RewardItems(String revision,Function<String,JsonObject> lookup) {
        public RewardItems { Objects.requireNonNull(revision);Objects.requireNonNull(lookup); }
    }
}
