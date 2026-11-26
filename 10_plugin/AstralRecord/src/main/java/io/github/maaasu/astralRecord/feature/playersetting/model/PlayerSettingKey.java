package io.github.maaasu.astralRecord.feature.playersetting.model;

import io.github.maaasu.astralRecord.feature.spawner.service.MobSpawnerVisualMode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * プレイヤー設定キーです。
 */
public enum PlayerSettingKey {
    DAMAGE_LOG_DISPLAY("DAMAGE_LOG_DISPLAY", "ダメージ数値表示", true),
    DAMAGE_NUMBER_SIZE("DAMAGE_NUMBER_SIZE", "ダメージ数値の大きさ", DamageNumberSize.NORMAL),
    DAMAGE_LOG_MESSAGE("DAMAGE_LOG_MESSAGE", "ダメージ詳細メッセージ", false),
    PARTICLE_DENSITY("PARTICLE_DENSITY", "パーティクル密度", ParticleDensity.NORMAL),
    DROP_LOG_DISPLAY("DROP_LOG_DISPLAY", "ドロップログ表示", true),
    TEMP_DROP_DISPLAY("TEMP_DROP_DISPLAY", "Temp ドロップ表示", true),
    TEMP_BLOCK_DISPLAY("TEMP_BLOCK_DISPLAY", "Temp BlockDisplay 表示", true),
    PERFORMANCE_INFO_DISPLAY("PERFORMANCE_INFO_DISPLAY", "MSPT・Ping表示", false),
    MSPT_DISPLAY("MSPT_DISPLAY", "MSPT表示", false),
    PING_DISPLAY("PING_DISPLAY", "Ping表示", false),
    WORLD_NAME_DISPLAY("WORLD_NAME_DISPLAY", "ワールド名表示", true),
    AREA_NAME_DISPLAY("AREA_NAME_DISPLAY", "エリア名表示", true),
    ACTION_RING_COOLDOWN_DISPLAY("ACTION_RING_COOLDOWN_DISPLAY", "アクションリングのクールタイム", true),
    DODGE_CHARGE_DISPLAY("DODGE_CHARGE_DISPLAY", "ドッジ回数表示", true),
    EQUIPPED_SKILL_COOLDOWN_DISPLAY("EQUIPPED_SKILL_COOLDOWN_DISPLAY", "装備スキルのクールタイム", true),
    GUIDE_DISPLAY("GUIDE_DISPLAY", "ガイド表示", true),
    QUEST_HUD_DISPLAY("QUEST_HUD_DISPLAY", "クエスト追跡HUD表示", true),
    COMBAT_DPS_DISPLAY("COMBAT_DPS_DISPLAY", "戦闘DPS表示", true),
    AUTO_SAVE_MESSAGE("AUTO_SAVE_MESSAGE", "オートセーブメッセージ", false),
    GUIDE_REMINDER("GUIDE_REMINDER", "定期ガイド通知", true),
    BUFF_SIDEBAR_DISPLAY("BUFF_SIDEBAR_DISPLAY", "バフ情報のサイドバー表示", false),
    NIGHT_VISION("NIGHT_VISION", "ナイトビジョン", false),
    RANDOM_STATUS_RANGE_DISPLAY("RANDOM_STATUS_RANGE_DISPLAY", "ランダムステータス範囲表示", false),
    ARMOR_DISPLAY("ARMOR_DISPLAY", "防具表示", true),
    ACTION_RING_HOLD_SELECT("ACTION_RING_HOLD_SELECT", "アクションリング長押し選択", false),
    SKILL_TREE_COMPACT_DISPLAY("SKILL_TREE_COMPACT_DISPLAY", "スキルツリーノード軽量表示", false),
    ADVENTURE_RECORD_SUPER_MODE("ADVENTURE_RECORD_SUPER_MODE", "冒険記録スーパーモード", false),
    SPAWNER_VISUAL_MODE("SPAWNER_VISUAL_MODE", "スポナー管理表示", MobSpawnerVisualMode.NORMAL);

    private final String code;
    private final String displayNameJa;
    private final Object defaultValue;

    PlayerSettingKey(@NotNull String code, @NotNull String displayNameJa, @NotNull Object defaultValue) {
        this.code = code;
        this.displayNameJa = displayNameJa;
        this.defaultValue = defaultValue;
    }

    public @NotNull String getCode() {
        return code;
    }

    public @NotNull String getDisplayNameJa() {
        return displayNameJa;
    }

    public @NotNull Object getDefaultValue() {
        return defaultValue;
    }

    /** @return 画面UI設定で独立に切り替える表示項目の場合は true */
    public boolean isHudDisplaySetting() {
        return switch (this) {
            case GUIDE_DISPLAY, QUEST_HUD_DISPLAY, ACTION_RING_COOLDOWN_DISPLAY, EQUIPPED_SKILL_COOLDOWN_DISPLAY,
                DODGE_CHARGE_DISPLAY, MSPT_DISPLAY, PING_DISPLAY, WORLD_NAME_DISPLAY, AREA_NAME_DISPLAY, COMBAT_DPS_DISPLAY -> true;
            default -> false;
        };
    }

    /**
     * 統合版の画面UIで編集できる設定を判定します。
     * @param questHudSupported 現在の接続でクエスト専用TIPに対応する場合は true
     * @return 現行の統合版表示が対応する設定の場合は true
     */
    public boolean isAvailableOnBedrock(boolean questHudSupported) {
        return switch (this) {
            case ACTION_RING_COOLDOWN_DISPLAY, EQUIPPED_SKILL_COOLDOWN_DISPLAY, DODGE_CHARGE_DISPLAY -> false;
            case QUEST_HUD_DISPLAY -> questHudSupported;
            default -> true;
        };
    }

    public boolean isBooleanValue() {
        return defaultValue instanceof Boolean;
    }

    public boolean isParticleDensityValue() {
        return defaultValue instanceof ParticleDensity;
    }

    /** @return Mob・採集スポナー共通の表示モードを保持する設定なら true */
    public boolean isSpawnerVisualModeValue() {
        return defaultValue instanceof MobSpawnerVisualMode;
    }

    /**
     * コマンド入力をキーに応じた型へ変換します。
     *
     * @param input プレイヤーが入力した設定値
     * @return 変換した値。設定値として不正な場合はnull
     */
    public @Nullable Object parseInputValue(@Nullable String input) {
        if (isBooleanValue()) {
            if (input == null) {
                return null;
            }
            String normalized = input.trim().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "on", "true" -> Boolean.TRUE;
                case "off", "false" -> Boolean.FALSE;
                default -> null;
            };
        }
        if (this == DAMAGE_NUMBER_SIZE) {
            return DamageNumberSize.fromInput(input);
        }
        if (isParticleDensityValue()) {
            return ParticleDensity.fromInput(input);
        }
        if (isSpawnerVisualModeValue()) {
            return MobSpawnerVisualMode.fromInput(input);
        }
        return null;
    }

    /**
     * 設定値を表示用に整形します。
     *
     * @param value 整形対象の設定値
     * @return GUIとコマンドで使う表示値
     */
    public @NotNull String formatValue(@Nullable Object value) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue ? "ON" : "OFF";
        }
        if (value instanceof DamageNumberSize size) {
            return size.getDisplayNameJa();
        }
        if (value instanceof ParticleDensity density) {
            return density.getDisplayNameJa();
        }
        if (value instanceof MobSpawnerVisualMode mode) {
            return mode.getDisplayNameJa();
        }
        return String.valueOf(value);
    }

    /** @return このキーで選択できる設定値のコマンド補完候補 */
    public @NotNull List<String> completionValues() {
        if (isBooleanValue()) {
            return List.of("on", "off");
        }
        if (this == DAMAGE_NUMBER_SIZE) {
            return DamageNumberSize.completionValues();
        }
        if (isParticleDensityValue()) {
            return ParticleDensity.completionValues();
        }
        if (isSpawnerVisualModeValue()) {
            return MobSpawnerVisualMode.completionValues();
        }
        return List.of();
    }

    public static @Nullable PlayerSettingKey fromInput(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().replace('-', '_').toUpperCase(Locale.ROOT);
        for (PlayerSettingKey key : values()) {
            if (key.code.equals(normalized)) {
                return key;
            }
        }
        return null;
    }

    public static @NotNull List<String> completionKeys() {
        return Arrays.stream(values())
            .map(key -> key.code.toLowerCase(Locale.ROOT))
            .collect(Collectors.toList());
    }
}
