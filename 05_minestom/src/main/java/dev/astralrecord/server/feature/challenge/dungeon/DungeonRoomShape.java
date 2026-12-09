package dev.astralrecord.server.feature.challenge.dungeon;


import java.util.Locale;

/** 自動生成する部屋の平面形状です。 */
public enum DungeonRoomShape {
    RECTANGLE,
    CYLINDER;

    /**
     * マスタ文字列を部屋形状へ変換します。
     *
     * @param raw マスタ文字列
     * @return 部屋形状
     * @throws IllegalArgumentException 未対応の形状の場合
     */
    public static DungeonRoomShape from(String raw) {
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
