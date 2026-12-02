package io.github.maaasu.astralRecord.feature.item.model;

/** ネクサスの聖典と起源を識別します。 */
public final class NexusScripture {
    public static final String ITEM_ID = "20a00474";
    public static final String ORB_ID = "40a00044";
    public static final int MAX_ORIGINS = 3;
    public static final String ORIGIN_MORGRAS = "morgras";
    public static final String ORIGIN_TEST_A = "test_a";
    public static final String ORIGIN_TEST_B = "test_b";

    private NexusScripture() {
    }

    public static String originName(String origin) {
        return switch (origin) {
            case ORIGIN_MORGRAS -> "苔骸の墓守 モルグラス";
            case ORIGIN_TEST_A -> "A";
            case ORIGIN_TEST_B -> "B";
            default -> origin;
        };
    }
}
