package dev.astralrecord.server.infrastructure.api;

import java.io.IOException;

/** 共有APIが HTTP 5xx または一時的な再試行対象ステータスを返したことを表す例外。 */
public final class ApiServerException extends IOException {
    private final int status;

    public ApiServerException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    /** ゲートウェイ障害やタイムアウトなど、API との通信途絶に相当するステータスか判定する。 */
    public boolean isTransientGatewayOrTimeout() {
        return status == 408 || status == 502 || status == 503 || status == 504;
    }

    /** HTTP ステータスが外部 API 側の一時障害・サーバーエラーに該当するか判定する。 */
    public static boolean isServerOrTransientStatus(int status) {
        return status >= 500 || status == 408 || status == 425 || status == 429;
    }
}
