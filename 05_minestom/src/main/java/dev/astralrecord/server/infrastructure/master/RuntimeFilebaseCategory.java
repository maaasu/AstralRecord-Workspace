package dev.astralrecord.server.infrastructure.master;

/**
 * Dev2 が共有APIの runtime-filebase から読むカテゴリの唯一の定義。
 * 読込側はこの列挙型を参照し、ここにある全カテゴリを API へ要求する。
 * 新しい機能で filebase を読むときはここに追加する。
 * API は Paper 向けの全件取得に含まれる既知カテゴリだけを受け付ける。
 */
public enum RuntimeFilebaseCategory {
    PROGRESSION_PRESET("90.shared.progression_preset"),
    QUEST("51.features.quest"),
    QUEST_BOARD("52.features.quest_board"),
    SHOP("45.features.shop"),
    RECIPE("85.shared.recipe"),
    GATHERING("42.features.gathering"),
    GATHERING_SPAWNER("43.features.gathering.spawner"),
    MOB_SPAWNER("41.features.mob.spawner"),
    DUNGEON("65.features.dungeon");

    private final String directory;

    RuntimeFilebaseCategory(String directory) {
        this.directory = directory;
    }

    public String directory() {
        return directory;
    }
}
