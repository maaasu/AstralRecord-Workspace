package dev.astralrecord.server.infrastructure.api;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;
import net.minestom.server.command.CommandSender;
import net.minestom.server.entity.Player;

/** 通信の成否を通知する。保存の再試行・確定判断は元の呼出元が行う。 */
public final class ApiConnectionStatus {
    public record Audience(UUID user, BooleanSupplier current) {}
    private static final Audience SERVER = new Audience(null, () -> true);
    private static final Audience SILENT = new Audience(null, () -> false);
    private static final ScopedValue<Audience> AUDIENCE = ScopedValue.newInstance();

    public static ScopedValue.Carrier forPlayer(UUID user, BooleanSupplier current) {
        return ScopedValue.where(AUDIENCE, new Audience(Objects.requireNonNull(user), current));
    }

    public static ScopedValue.Carrier forSender(CommandSender sender) {
        return sender instanceof Player player ? forPlayer(player.getUuid(), player::isOnline)
                : ScopedValue.where(AUDIENCE, SILENT);
    }

    public static Runnable forSender(CommandSender sender, Runnable task) {
        var scope = forSender(sender);
        return () -> scope.run(task);
    }

    static ScopedValue.Carrier forServer() { return ScopedValue.where(AUDIENCE, SERVER); }

    /** 参加中の処理が装備読み込みなどを並列化するときに、元の呼び出し元を引き継ぐ。 */
    public static <T> Callable<T> forCurrentAudience(Callable<T> task) {
        var scope = ScopedValue.where(AUDIENCE, AUDIENCE.orElse(SILENT));
        return () -> scope.call(task::call);
    }

    private final ScopedValue<AtomicBoolean> admission = ScopedValue.newInstance();
    private volatile boolean unavailable;
    private volatile Consumer<Audience> listener = audience -> {};

    public boolean unavailable() {
        return unavailable || (admission.isBound() && admission.get().get());
    }
    public boolean checkAdmission(BooleanSupplier check) {
        return ScopedValue.where(admission, new AtomicBoolean()).call(check::getAsBoolean);
    }
    public void onFailure(Consumer<Audience> action) { listener = action; }

    void response(int status) {
        if (status == 502 || status == 503 || status == 504) failed();
        else unavailable = false;
    }

    void transportError(IOException error) {
        if (findTransportCause(error) != null) {
            failed();
        }
    }

    /** 原因チェーンにネットワーク・TLS・タイムアウト等のトランスポート例外が含まれれば返す。 */
    static Throwable findTransportCause(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = error; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof SocketException || cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException || cause instanceof UnknownHostException
                    || cause instanceof SSLException || cause instanceof EOFException
                    || cause instanceof ClosedChannelException) {
                return cause;
            }
        }
        return null;
    }

    private void failed() {
        unavailable = true;
        if (admission.isBound()) {
            // 入場前の本人には切断理由で表示する。別スレッドの正常応答で理由を消さない。
            admission.get().set(true);
            return;
        }
        try {
            var target = AUDIENCE.orElse(SILENT);
            if (target.current().getAsBoolean()) listener.accept(target);
        } catch (RuntimeException notificationFailure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "APIの接続障害をプレイヤーに通知できませんでした", notificationFailure);
        }
    }
}
