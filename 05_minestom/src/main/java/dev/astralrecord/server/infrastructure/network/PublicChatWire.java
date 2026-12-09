package dev.astralrecord.server.infrastructure.network;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

/** Velocity の chat 向けの純粋なエンコーダ。実際の送信・認証・参加者の判定は扱わない。 */
final class PublicChatWire {
    static final String CHANNEL = "astralrecord:network";
    private static final int MAX_PAYLOAD_BYTES = 32_767;

    private PublicChatWire() {}

    static byte[] encode(UUID messageId, UUID playerId, String mcid, String channel, String displayName,
                         int classLevel, String className, String body) throws IOException {
        if (body.isBlank() || body.codePoints().anyMatch(Character::isISOControl)) {
            throw new IOException("無効な全体チャット本文です");
        }
        var payload = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(payload)) {
            output.writeUTF("chat");
            output.writeUTF(messageId.toString());
            output.writeUTF(playerId.toString());
            output.writeUTF(mcid);
            output.writeUTF(channel);
            output.writeUTF(displayName);
            output.writeInt(classLevel);
            output.writeUTF(className);
            output.writeUTF(body);
            // 変換結果が未定義のため、元の本文と同じ文字列を渡す。
            output.writeUTF(body);
        }
        if (payload.size() > MAX_PAYLOAD_BYTES) throw new IOException("全体チャットのペイロードが大きすぎます");
        return payload.toByteArray();
    }
}
