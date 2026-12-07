package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.fishing.service.FishingCatchOutbox;
import dev.astralrecord.dev2.feature.fishing.service.FishingSession;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.entity.Player;

/** サーバーで成立した釣果だけを既存のキャラクター保存キューへ渡す。 */
final class FishingRewardQueue {
    enum Result { STALE, DISPATCHED }

    @FunctionalInterface
    interface Handler {
        // 操作 ID の永続化と、確認済み結果だけの反映は処理先が所有する。
        void resolve(Player player, PlayerSessions.Session session, FishingCatchOutbox.CatchProof caught) throws IOException;
    }

    private final PlayerSessions sessions;
    private final FishingCatchOutbox outbox;
    private final Executor writer;
    private final Handler handler;

    FishingRewardQueue(PlayerSessions sessions, FishingCatchOutbox outbox, Executor writer, Handler handler) {
        this.sessions = Objects.requireNonNull(sessions);
        this.outbox = Objects.requireNonNull(outbox);
        this.writer = Objects.requireNonNull(writer);
        this.handler = Objects.requireNonNull(handler);
    }

    CompletableFuture<Result> enqueue(Player player, FishingSession.Catch caught) {
        Objects.requireNonNull(caught);
        var session = sessions.get(player);
        if (!matches(player, session, caught.identity())) return CompletableFuture.completedFuture(Result.STALE);
        // 成立済み釣果を、通常の保存待ちへ入れる前に専用の通信/I/Oワーカーで記録する。
        return CompletableFuture.supplyAsync(() -> {
            try { return outbox.reserve(caught); }
            catch (IOException failure) { throw new CompletionException(failure); }
        }, writer).thenCompose(proof -> stage(player, session, proof));
    }

    private CompletableFuture<Result> stage(Player player, PlayerSessions.Session session,
                                            FishingCatchOutbox.CatchProof proof) {
        if (!matches(player, session, proof.identity())) return CompletableFuture.completedFuture(Result.STALE);
        var dispatched = new AtomicBoolean();
        // 成立済み釣果は通常 GUI の受付件数制限で落とさず、既に並んでいる保存の後ろへ置く。
        return sessions.finish(session, () -> {
            if (!matches(player, session, proof.identity())) return;
            try {
                handler.resolve(player, session, proof);
                dispatched.set(true);
            } catch (IOException failure) {
                // 発送中の失敗は呼び出し元に返す。新しい釣果としての再受付はしない。
                throw new CompletionException(failure);
            }
        }).thenApply(ignored -> dispatched.get() ? Result.DISPATCHED : Result.STALE);
    }

    private boolean matches(Player player, PlayerSessions.Session session, FishingSession.Identity identity) {
        if (!sessions.isCurrent(player, session) || !player.isOnline() || session.departed
                || session.joining || session.reloading || session.transferring) return false;
        var character = session.character;
        return character != null && character.gameplay()
                && player.getUuid().equals(identity.player())
                && character.playerId().equals(identity.player())
                && character.accountId().equals(identity.character())
                && character.accountId().equals(session.leaseAccount)
                && session.connectionIdentity().equals(identity.connection())
                && Objects.equals(session.leaseId, identity.lease());
    }
}
