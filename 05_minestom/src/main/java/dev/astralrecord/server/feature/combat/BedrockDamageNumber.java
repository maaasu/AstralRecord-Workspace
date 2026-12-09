package dev.astralrecord.server.feature.combat;

import java.util.UUID;

/** Geyserの DamageNumber と共有するクライアントエンティティの生成形式。 */
public final class BedrockDamageNumber {
    private static final long UUID_TAG = 0xa57ad00d00000000L;
    private static final long SIDECAR = 1L << 52;

    private BedrockDamageNumber() {}

    public static long payload(float damage, boolean critical, String size) {
        long tenths = Math.round(damage * 10d);
        long amount = tenths / 10;
        if (amount > 999_999_999_999L) return -1;
        long fraction = tenths == 0 ? 10 : tenths % 10; // 10 は表示上の「<0.1」。
        long sizeCode = switch (size) {
            case "SMALL" -> 0;
            case "LARGE" -> 2;
            default -> 1;
        };
        return amount | ((critical ? 1L : 0L) << 48) | (sizeCode << 50) | (fraction << 55);
    }

    public static UUID original(int id, long payload) {
        return new UUID(UUID_TAG | Integer.toUnsignedLong(id), payload);
    }

    public static UUID sidecar(int originalId, long payload) {
        return original(originalId, payload | SIDECAR);
    }
}
