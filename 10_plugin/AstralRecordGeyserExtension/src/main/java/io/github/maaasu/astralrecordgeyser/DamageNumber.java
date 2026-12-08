package io.github.maaasu.astralrecordgeyser;

import java.util.Locale;
import java.util.UUID;

/** JavaサーバーがBedrock向けのTextDisplay spawnに載せるダメージ表示情報。 */
record DamageNumber(long amount, int style, int size, boolean sidecar, int fraction) {
    static final int MAX_GLYPHS = 17;
    static final int BLANK = 16;
    private static final int DECIMAL_POINT = 14;
    private static final int LESS_THAN = 15;
    private static final int BELOW_TENTH = 10;
    private static final int PET_CRITICAL = 8;
    static final int MAX_STYLE = PET_CRITICAL;
    private static final int MINUS = 11;
    private static final int CRITICAL_MARK = 12;
    private static final int STYLE_MARK = 13;
    private static final long UUID_TAG = 0xa57ad00d00000000L;
    private static final long AMOUNT_MASK = (1L << 40) - 1;
    private static final long SIDECAR = 1L << 52;
    private static final long VALID_BITS = AMOUNT_MASK | (15L << 48) | SIDECAR | (3L << 53) | (15L << 55);

    static DamageNumber decode(UUID uuid, int entityId) {
        if (uuid == null || (uuid.getMostSignificantBits() & 0xffffffff00000000L) != UUID_TAG) {
            return null;
        }
        long bits = uuid.getLeastSignificantBits();
        long amount = bits & AMOUNT_MASK;
        int style = (int) (((bits >>> 48) & 3) | (((bits >>> 53) & 3) << 2));
        int size = (int) ((bits >>> 50) & 3);
        boolean sidecar = (bits & SIDECAR) != 0;
        int fraction = (int) ((bits >>> 55) & 15);
        int originalId = (int) uuid.getMostSignificantBits();
        if ((bits & ~VALID_BITS) != 0 || amount > 999_999_999_999L || style > MAX_STYLE || size > 2
            || sidecar == (originalId == entityId) || fraction > BELOW_TENTH
            || (fraction == BELOW_TENTH && amount != 0)) {
            return null;
        }
        return new DamageNumber(amount, style, size, sidecar, fraction);
    }

    float scale() {
        return switch (size) {
            case 0 -> 0.75f;
            case 2 -> 1.35f;
            default -> 1f;
        };
    }

    int[] glyphs() {
        String digits = fraction == 0 ? String.format(Locale.ROOT, "%,d", amount) : Long.toString(amount);
        int prefixLength = style >= 2 ? 2 : 1;
        int comparison = fraction == BELOW_TENTH ? 1 : 0;
        int suffixLength = fraction == 0 ? 0 : 2;
        int[] glyphs = new int[prefixLength + comparison + digits.length() + suffixLength];
        glyphs[0] = switch (style) {
            case 0 -> MINUS;
            case 1 -> CRITICAL_MARK;
            default -> STYLE_MARK;
        };
        if (prefixLength == 2) glyphs[1] = style == PET_CRITICAL ? CRITICAL_MARK : MINUS;
        if (comparison != 0) glyphs[prefixLength] = LESS_THAN;
        for (int i = 0; i < digits.length(); i++) {
            char digit = digits.charAt(i);
            glyphs[prefixLength + comparison + i] = digit == ',' ? 10 : digit - '0';
        }
        if (suffixLength != 0) {
            glyphs[glyphs.length - 2] = DECIMAL_POINT;
            glyphs[glyphs.length - 1] = fraction == BELOW_TENTH ? 1 : fraction;
        }
        return glyphs;
    }
}
