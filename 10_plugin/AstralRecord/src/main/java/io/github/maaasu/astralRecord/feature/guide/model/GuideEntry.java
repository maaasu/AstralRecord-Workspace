package io.github.maaasu.astralRecord.feature.guide.model;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * ゲーム内ガイドのマスター定義です。
 *
 * @param schemaVersion スキーマバージョン
 * @param id ガイド ID
 * @param category ガイド分類
 * @param displayOrder 同一分類内の表示順
 * @param title 表示タイトル
 * @param iconMaterial GUI アイコン Material 名
 * @param summary 一覧用の短い説明
 * @param steps 表示順に並んだ達成手順。達成判定は各 step の条件を個別に評価する
 * @param rewards 章の達成報酬
 */
public record GuideEntry(
    int schemaVersion,
    @NotNull String id,
    @NotNull String category,
    int displayOrder,
    @NotNull String title,
    @Nullable String iconMaterial,
    @Nullable String summary,
    @NotNull List<GuideStep> steps,
    @NotNull GuideRewards rewards
) {
    public static final String FIRST_CHAPTER_ID = "beginner_onboarding";
    public static final String SECOND_CHAPTER_ID = "beginner_grassboar_hunt";
    public static final String THIRD_CHAPTER_ID = "beginner_weapon_care";
    public static final String FOURTH_CHAPTER_ID = "beginner_skill_tree";
    public static final String FIFTH_CHAPTER_ID = "beginner_weapon_crafting";
    public static final String SIXTH_CHAPTER_ID = "beginner_class_change";
    public static final String SEVENTH_CHAPTER_ID = "beginner_moss_tomb_ruins";

    public GuideEntry(int schemaVersion, @NotNull String id, @NotNull String category, int displayOrder,
                      @NotNull String title, @Nullable String iconMaterial, @Nullable String summary,
                      @NotNull List<GuideStep> steps) {
        this(schemaVersion, id, category, displayOrder, title, iconMaterial, summary, steps, GuideRewards.EMPTY);
    }

    public GuideEntry {
        steps = List.copyOf(steps);
    }
}
