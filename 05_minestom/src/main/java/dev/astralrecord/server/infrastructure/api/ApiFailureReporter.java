package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonParseException;
import dev.astralrecord.server.ServerExceptions;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLException;

/**
 * 定期的な API 呼び出しの失敗を分類し、外部 API 要因（通信断・HTTP 5xx）は
 * スタックトレースなしの 1 行 WARNING として重複抑制し、復旧時に INFO を記録する。
 * コード起因の想定外例外や応答形式不正は従来どおり {@link ServerExceptions#report} へ送る。
 */
public final class ApiFailureReporter {
    private static final long DEFAULT_REMINDER_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final String DEFAULT_RETRY_NOTE = "復旧するまで再試行を継続します";

    private final System.Logger logger;
    private final String operationName;
    private final String exceptionContext;
    private final String retryNote;
    private final LongSupplier clock;
    private final long reminderIntervalNanos;

    private boolean externalFailed;
    private String lastExternalReason;
    private long lastWarnedAt;
    private boolean unexpectedReported;

    public ApiFailureReporter(System.Logger logger, String operationName, String exceptionContext) {
        this(logger, operationName, exceptionContext, DEFAULT_RETRY_NOTE, System::nanoTime, DEFAULT_REMINDER_INTERVAL_NANOS);
    }

    public ApiFailureReporter(
            System.Logger logger,
            String operationName,
            String exceptionContext,
            String retryNote) {
        this(logger, operationName, exceptionContext, retryNote, System::nanoTime, DEFAULT_REMINDER_INTERVAL_NANOS);
    }

    public ApiFailureReporter(
            System.Logger logger,
            String operationName,
            String exceptionContext,
            LongSupplier clock,
            long reminderIntervalNanos) {
        this(logger, operationName, exceptionContext, DEFAULT_RETRY_NOTE, clock, reminderIntervalNanos);
    }

    public ApiFailureReporter(
            System.Logger logger,
            String operationName,
            String exceptionContext,
            String retryNote,
            LongSupplier clock,
            long reminderIntervalNanos) {
        this.logger = Objects.requireNonNull(logger);
        this.operationName = Objects.requireNonNull(operationName);
        this.exceptionContext = Objects.requireNonNull(exceptionContext);
        this.retryNote = Objects.requireNonNull(retryNote);
        this.clock = Objects.requireNonNull(clock);
        this.reminderIntervalNanos = Math.max(0L, reminderIntervalNanos);
    }

    /** 通信成功時に呼び出し、直前まで障害状態だった場合のみ復旧ログを出力する。 */
    public synchronized void recordSuccess() {
        boolean wasExternalFailed = externalFailed;
        boolean wasUnexpected = unexpectedReported;
        if (!wasExternalFailed && !wasUnexpected) return;
        externalFailed = false;
        lastExternalReason = null;
        unexpectedReported = false;
        if (wasExternalFailed) {
            logger.log(System.Logger.Level.INFO, operationName + ": APIとの通信が復旧しました。");
        } else {
            logger.log(System.Logger.Level.INFO, operationName + ": 処理が正常に完了しました。");
        }
    }

    /** 定期処理での失敗を記録する。外部 API 要因は 1 行 WARNING、それ以外は例外詳細を出力する。 */
    public synchronized void recordFailure(Throwable failure) {
        if (failure == null) return;
        Optional<String> externalReason = describeExternalFailure(failure);
        if (externalReason.isPresent()) {
            String reason = externalReason.get();
            long now = clock.getAsLong();
            boolean shouldWarn = !externalFailed
                    || lastExternalReason == null
                    || !reason.equals(lastExternalReason)
                    || (reminderIntervalNanos > 0L && now - lastWarnedAt >= reminderIntervalNanos);
            if (shouldWarn) {
                logger.log(System.Logger.Level.WARNING,
                        operationName + "に失敗しました: " + reason + "（" + retryNote + "）");
                lastWarnedAt = now;
            }
            externalFailed = true;
            lastExternalReason = reason;
            // 外部障害を挟んでコード起因の例外へ戻った場合は再度記録できるようリセットする。
            unexpectedReported = false;
            return;
        }
        if (!unexpectedReported) {
            ServerExceptions.report(exceptionContext, failure);
            unexpectedReported = true;
        }
        externalFailed = false;
        lastExternalReason = null;
    }

    /** 手動コマンド実行など、毎回必ず 1 回記録したい呼び出し用の出力。 */
    public void reportOnce(Throwable failure) {
        if (failure == null) return;
        Optional<String> externalReason = describeExternalFailure(failure);
        if (externalReason.isPresent()) {
            logger.log(System.Logger.Level.WARNING,
                    operationName + "に失敗しました: " + externalReason.get());
            return;
        }
        ServerExceptions.report(exceptionContext, failure);
    }

    /**
     * 例外の原因チェーンが外部 API 通信断または API サーバー側の一時障害であれば、
     * スタックトレース不要の要約メッセージを返す。コード起因の例外や JSON 解析不正であれば空を返す。
     */
    public static Optional<String> describeExternalFailure(Throwable failure) {
        if (failure == null) return Optional.empty();
        ApiServerException serverError = findApiServerException(failure);
        if (serverError != null) {
            int status = serverError.status();
            if (serverError.isTransientGatewayOrTimeout()) {
                return Optional.of("APIとの接続が途切れています (HTTP " + status + ")");
            }
            return Optional.of("API側でエラーが発生しています (HTTP " + status + ")");
        }
        // 途中切れ JSON に対する JsonSyntaxException は内部に EOFException を持つため、
        // JSON 解析例外が含まれる場合はネットワーク断として扱わず応答形式不正として残す。
        if (hasJsonParseException(failure)) {
            return Optional.empty();
        }
        Throwable transport = ApiConnectionStatus.findTransportCause(failure);
        if (transport != null) {
            return Optional.of(describeTransport(transport));
        }
        return Optional.empty();
    }

    private static ApiServerException findApiServerException(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = error; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof ApiServerException serverError) {
                return serverError;
            }
        }
        return null;
    }

    private static boolean hasJsonParseException(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = error; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof JsonParseException) {
                return true;
            }
        }
        return false;
    }

    private static String describeTransport(Throwable cause) {
        if (cause instanceof ConnectException) {
            return "APIに接続できません (接続拒否)";
        }
        if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
            return "APIとの接続が途切れています (タイムアウト)";
        }
        if (cause instanceof UnknownHostException) {
            return "APIに接続できません (名前解決失敗)";
        }
        if (cause instanceof SSLException) {
            return "APIとの接続が途切れています (TLS通信エラー)";
        }
        return "APIとの接続が途切れています (" + cause.getClass().getSimpleName() + ")";
    }
}
