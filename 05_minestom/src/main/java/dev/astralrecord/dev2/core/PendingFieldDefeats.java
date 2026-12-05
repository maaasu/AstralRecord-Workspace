package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.FieldDefeatRewards.Defeat;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minestom.server.entity.Player;

/** 通常討伐の報酬を、戦利品表を抽選できるまでメモリ上に保持する。 */
final class PendingFieldDefeats {
    private static final System.Logger LOG = System.getLogger(PendingFieldDefeats.class.getName());

    record Catalog(ChallengeCatalog value, String appliedRevision) {
        ChallengeCatalog atRevision(String masterRevision) {
            return appliedRevision != null && appliedRevision.equals(masterRevision) ? value : null;
        }
    }

    private final ConcurrentLinkedQueue<Defeat> pending = new ConcurrentLinkedQueue<>();
    private final Supplier<ChallengeCatalog> readyCatalog;
    private final Function<Player, UUID> selectedAccount;
    private final Function<Player, UUID> readyAccount;
    private final BiConsumer<Defeat, List<Reward>> record;

    PendingFieldDefeats(Supplier<ChallengeCatalog> readyCatalog, Function<Player, UUID> selectedAccount,
                        Function<Player, UUID> readyAccount, BiConsumer<Defeat, List<Reward>> record) {
        this.readyCatalog = readyCatalog;
        this.selectedAccount = selectedAccount;
        this.readyAccount = readyAccount;
        this.record = record;
    }

    void submit(Defeat defeat) {
        if (!settle(defeat, false)) pending.add(defeat);
    }

    // 次 tick と定期タスクは同じスケジューラで実行する。再保留した報酬は次回まで待つ。
    void drain() {
        for (int remaining = pending.size(); remaining > 0; remaining--) {
            var defeat = pending.poll();
            if (defeat == null) return;
            if (!defeat.recipient().isOnline() || !defeat.accountId().equals(selectedAccount.apply(defeat.recipient()))) {
                LOG.log(System.Logger.Level.WARNING, "受取者が退出またはキャラクターを変更したため討伐報酬を破棄します　"
                        + defeat.mobId() + " / " + defeat.recipient().getUuid());
            } else if (!settle(defeat, true)) pending.add(defeat);
        }
    }

    void clear() {
        if (!pending.isEmpty()) LOG.log(System.Logger.Level.WARNING, "サーバー停止のため保留中の通常討伐報酬を破棄します");
        pending.clear();
    }

    private boolean settle(Defeat defeat, boolean retry) {
        var catalog = readyCatalog.get();
        if (catalog == null || !defeat.accountId().equals(readyAccount.apply(defeat.recipient()))) return false;
        var random = ThreadLocalRandom.current();
        List<Reward> items;
        try {
            items = defeat.roll(catalog, true, random);
        } catch (RuntimeException invalid) {
            if (!retry || readyCatalog.get() != catalog) return false;
            try {
                items = catalog.rollDirect(defeat.drops(), defeat.luck(), defeat.dropRatePercent(), random);
                LOG.log(System.Logger.Level.WARNING, "戦利品表の抽選に失敗したため直接ドロップを使用します　"
                        + defeat.mobId(), invalid);
            } catch (RuntimeException invalidDirect) {
                LOG.log(System.Logger.Level.WARNING, "直接ドロップを抽選できないため討伐報酬を保留します　"
                        + defeat.mobId(), invalidDirect);
                return false;
            }
        }
        if (readyCatalog.get() != catalog || !defeat.accountId().equals(readyAccount.apply(defeat.recipient()))) return false;
        record.accept(defeat, items);
        return true;
    }
}
