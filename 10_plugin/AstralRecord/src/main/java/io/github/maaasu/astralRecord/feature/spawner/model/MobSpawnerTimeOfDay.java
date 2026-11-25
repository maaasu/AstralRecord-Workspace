package io.github.maaasu.astralRecord.feature.spawner.model;

/**
 * オーバーワールドで個別の Mob に指定できる出現時間帯です。
 */
public enum MobSpawnerTimeOfDay {
    /** 06:00 から 17:59 まで。 */
    DAY("オーバーワールドでは昼のみ"),
    /** 18:00 から 05:59 まで。 */
    NIGHT("オーバーワールドでは夜のみ");

    private static final long DAY_TICKS = 24_000L;
    private static final long NIGHT_START_TICK = 12_000L;

    private final String displayName;

    MobSpawnerTimeOfDay(String displayName) {
        this.displayName = displayName;
    }

    /**
     * 管理者向けスポナーアイテムに表示する出現時間帯を返します。
     *
     * @return 出現時間帯の説明
     */
    public String displayName() {
        return displayName;
    }

    /**
     * Minecraft 時刻から出現判定用の時間帯を求めます。
     *
     * @param time Minecraft 時刻の tick。0 は 06:00
     * @return 0〜11999 tick は昼、12000〜23999 tick は夜
     */
    public static MobSpawnerTimeOfDay fromTime(long time) {
        return Math.floorMod(time, DAY_TICKS) < NIGHT_START_TICK ? DAY : NIGHT;
    }
}
