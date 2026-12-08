package dev.astralrecord.dev2.infrastructure.api;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLException;

/** 通信の成否を通知する。保存の再試行・確定判断は元の呼出元が行う。 */
public final class ApiConnectionStatus {
    private final ScopedValue<AtomicBoolean> admission = ScopedValue.newInstance();
    private volatile boolean unavailable;
    private volatile Runnable listener = () -> {};

    public boolean unavailable() {
        return unavailable || (admission.isBound() && admission.get().get());
    }
    public boolean checkAdmission(BooleanSupplier check) {
        return ScopedValue.where(admission, new AtomicBoolean()).call(check::getAsBoolean);
    }
    public void onFailure(Runnable action) { listener = action; }

    void response(int status) {
        if (status == 502 || status == 503 || status == 504) failed();
        else unavailable = false;
    }

    void transportError(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketException || cause instanceof HttpTimeoutException
                    || cause instanceof SocketTimeoutException || cause instanceof UnknownHostException
                    || cause instanceof SSLException || cause instanceof EOFException
                    || cause instanceof ClosedChannelException) {
                failed();
                return;
            }
        }
    }

    private void failed() {
        unavailable = true;
        if (admission.isBound()) {
            // 入場前の本人には切断理由で表示する。別スレッドの正常応答で理由を消さない。
            admission.get().set(true);
            return;
        }
        try {
            listener.run();
        } catch (RuntimeException notificationFailure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                    "APIの接続障害をプレイヤーに通知できませんでした", notificationFailure);
        }
    }
}
