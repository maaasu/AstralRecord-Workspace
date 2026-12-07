package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.playerclass.FieldDeathExperience;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** 隔離検証用。ゲームイベントやログインには接続しない。 */
final class FieldDeathExperienceSave {
    enum Outcome { NO_LOSS, PENDING, APPLIED, ALREADY_APPLIED, PROGRESS_REJECTED }

    private final AstralApi api;
    private final FieldDeathExperienceJournal journal;

    FieldDeathExperienceSave(AstralApi api, FieldDeathExperienceJournal journal) {
        this.api = api;
        this.journal = journal;
    }

    Outcome apply(UUID player, UUID account, UUID lease, UUID operation) throws IOException {
        return apply(player, account, lease, operation, () -> true);
    }

    Outcome apply(UUID player, UUID account, UUID lease, UUID operation, BooleanSupplier current) throws IOException {
        if (account == null || operation == null || operation.equals(new UUID(0L, 0L)))
            throw new IOException("死亡時の経験値保存条件が不正です");
        if (journal.read(account).isPresent()) return Outcome.PENDING;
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
        var pending = new FieldDeathExperienceJournal.Pending(1, account, operation,
                progress.get("expectedProgressVersion").getAsInt(), progress.get("clientRevision").getAsLong());
        // Validation and the original authority proof precede reservation; reservation precedes POST.
        try {
            api.savePreparedFieldDeathExperience(player, account, lease, operation, progress, () -> {
                if (!current.getAsBoolean()) throw new IOException("死亡時のキャラクターが変更されました");
                journal.reserve(pending);
            });
        } catch (AstralApi.FieldDeathProgressRejected rejected) {
            // The API already checked the operation ID before rejecting its account progress section.
            journal.release(pending);
            return Outcome.PROGRESS_REJECTED;
        }
        journal.release(pending);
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

    FieldDeathExperienceJournal.Recovery recover(UUID account) throws IOException {
        return journal.recover(account, api::findFieldDeathExperienceCommit);
    }
}
