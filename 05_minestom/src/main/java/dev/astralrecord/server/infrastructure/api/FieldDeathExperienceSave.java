package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.player.playerclass.FieldDeathExperience;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** 通常フィールドの死亡単位で、経験値の減算を版付きで確定する。 */
final class FieldDeathExperienceSave {
    enum Outcome { NO_LOSS, APPLIED, ALREADY_APPLIED, PROGRESS_REJECTED }

    private final AstralApi api;

    FieldDeathExperienceSave(AstralApi api) {
        this.api = api;
    }

    Outcome apply(UUID player, UUID account, UUID lease, UUID operation) throws IOException {
        return apply(player, account, lease, operation, () -> true);
    }

    Outcome apply(UUID player, UUID account, UUID lease, UUID operation, BooleanSupplier current) throws IOException {
        if (account == null || operation == null || operation.equals(new UUID(0L, 0L)))
            throw new IOException("死亡時の経験値保存条件が不正です");
        if (!current.getAsBoolean() || !api.hasCharacterRuntime(player, account, lease))
            throw new IOException("現在の参加セッションでは死亡時の経験値を保存できません");
        var existing = api.findInventorySnapshot(account, operation);
        if (existing != null) {
            requirePreviouslyApplied(existing);
            return Outcome.ALREADY_APPLIED;
        }
        var plan = FieldDeathExperience.plan(account, api.inventoryAccount(player, account));
        if (plan.isEmpty()) return Outcome.NO_LOSS;
        var progress = plan.orElseThrow();
        try {
            api.savePreparedFieldDeathExperience(player, account, lease, operation, progress, current);
        } catch (AstralApi.FieldDeathProgressRejected rejected) {
            return Outcome.PROGRESS_REJECTED;
        }
        return Outcome.APPLIED;
    }

    private static void requirePreviouslyApplied(JsonObject receipt) throws IOException {
        try {
            var progress = receipt.getAsJsonObject("accountProgress");
            var savedVersion = progress.getAsJsonPrimitive("progressVersion");
            var savedRevision = progress.getAsJsonPrimitive("clientRevision");
            if (savedVersion.isNumber() && savedRevision.isNumber()) {
                long version = savedVersion.getAsBigDecimal().longValueExact();
                long revision = savedRevision.getAsBigDecimal().longValueExact();
                if (version > 1 && version == revision) return;
            }
        } catch (RuntimeException invalid) {
            throw new IOException("既存の経験値保存結果を確認できません", invalid);
        }
        throw new IOException("既存の経験値保存結果を確認できません");
    }

}
