package dev.astralrecord.server.feature.life.fishing;

import dev.astralrecord.server.feature.life.fishing.service.FishingCatch;
import dev.astralrecord.server.feature.life.fishing.service.FishingSession;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;

/** サーバーで成立した釣果だけを既存のキャラクター保存キューへ渡す。 */
public final class FishingRewardQueue {
    public enum Result { STALE, DISPATCHED }

    @FunctionalInterface
    public interface Handler {
        // 操作 ID の照合と、確認済み結果だけの反映は処理先が所有する。
        void resolve(Player player, PlayerSessions.Session session, FishingCatch.CatchProof caught) throws IOException;
    }

    private final PlayerSessions sessions;
    private final Handler handler;

    public FishingRewardQueue(PlayerSessions sessions, Handler handler) {
        this.sessions = Objects.requireNonNull(sessions);
        this.handler = Objects.requireNonNull(handler);
    }

    public CompletableFuture<Result> enqueue(Player player, FishingSession.Catch caught) {
        Objects.requireNonNull(caught);
        var session = sessions.get(player);
        if (!matches(player, session, caught.identity())) return CompletableFuture.completedFuture(Result.STALE);
        try {
            return stage(player, session, FishingCatch.capture(caught));
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private CompletableFuture<Result> stage(Player player, PlayerSessions.Session session,
                                            FishingCatch.CatchProof proof) {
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
