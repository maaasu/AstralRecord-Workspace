package dev.astralrecord.server.infrastructure.network;

import net.minestom.server.Auth;

/**
 * 統合版（Geyser）向けの Velocity パック適用通知（{@code astralrecord:network}）を信頼するかの共通判定。
 * 接続元を制限した非公開 Modern Forwarding 環境でのみ {@code -Dastralrecord.bedrock.verifiedVelocityPackRoute=true} を指定する。
 */
public final class BedrockVelocityPackRoute {
    public static final String PROPERTY = "astralrecord.bedrock.verifiedVelocityPackRoute";

    private BedrockVelocityPackRoute() {}

    public static boolean isVerified(Auth auth) {
        return isVerified(Boolean.getBoolean(PROPERTY), auth);
    }

    public static boolean isVerified(boolean operatorVerified, Auth auth) {
        return operatorVerified && auth instanceof Auth.Velocity;
    }
}
