package io.github.maaasu.astralrecordgeyser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 統合版の参加に必要なパックの確認結果。 */
enum RequiredPackAdmission {
    ALLOWED(null),
    FORCE_DISABLED("サーバーのリソースパック配布設定に問題があります。\n運営に連絡し、復旧後に再接続してください。"),
    UNAVAILABLE("サーバーが参加に必要なリソースパックを配布できません。\n運営に連絡し、復旧後に再接続してください。"),
    INCOMPATIBLE("サーバーが配布するリソースパックが現在の AstralRecord に対応していません。\n運営に連絡し、パック更新後に再接続してください。");

    private static final String GEYSER_PACK_FAILURE = "disconnectionScreen.resourcePack";
    private static final String PACK_FAILURE_MESSAGE =
        "AstralRecord に参加するには、サーバーのリソースパックが必要です。\n"
            + "パックの受け取りが拒否されたか、ダウンロードまたは読み込みに失敗しました。\n"
            + "再接続し、参加画面でパックのダウンロードと適用を許可してください。\n"
            + "失敗が続く場合は通信状況と端末の空き容量を確認してください。";

    private final String disconnectReason;

    RequiredPackAdmission(String disconnectReason) {
        this.disconnectReason = disconnectReason;
    }

    String disconnectReason() {
        return disconnectReason;
    }

    static RequiredPackAdmission check(boolean forced, boolean exactPack, String requiredRevision, String packRevision) {
        if (!forced) return FORCE_DISABLED;
        if (!exactPack || requiredRevision == null) return UNAVAILABLE;
        return requiredRevision.equals(packRevision) ? ALLOWED : INCOMPATIBLE;
    }

    static String readHudRevision() throws IOException {
        // RPG の SkillIconCatalog と同じ台帳・接頭辞・改行を使用する。
        try (var stream = RequiredPackAdmission.class.getResourceAsStream("/action-ring-icons.json")) {
            if (stream == null) throw new IOException("Missing action ring sprite catalog");
            String catalog = new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            return DamagePack.sha256(("action-ring-hud-bedrock-v3\n" + catalog).getBytes(StandardCharsets.UTF_8));
        }
    }

    static String packFailureMessage(String reason) {
        return GEYSER_PACK_FAILURE.equals(reason) ? PACK_FAILURE_MESSAGE : null;
    }
}
