package io.github.maaasu.astralRecord.feature.item.model

/**
 * 装備インスタンス。
 * equipment API（`/api/equipment/instances`）から取得する装備の個別動的データ。
 * アイテムマスタ（ItemModel）とは異なり、DB に保存されたプレイヤー固有の装備情報を表します。
 */
data class EquipmentInstance @JvmOverloads constructor(
    /** 装備インスタンス ID（UUID） */
    val equipmentInstanceId: String,
    /** 所有アカウント ID（UUID） */
    val accountId: String,
    /** アイテムテンプレート ID */
    val itemId: String,
    /** 強化レベル */
    val enhanceLevel: Int,
    /** ルーンスロット最大数 */
    val runeMaxSlots: Int,
    /** 超越ランク */
    val transcendenceRank: Int,
    /** 耐久値上限 */
    val durabilityMax: Int,
    /** 耐久値現在値 */
    val durabilityValue: Int,
    /** 作成日時（ISO 8601） */
    val createdAt: String,
    /** 更新日時（ISO 8601） */
    val updatedAt: String,
    /** ステータスロール一覧 */
    val statRolls: List<EquipmentStatRoll> = emptyList(),
    /** エンチャント一覧 */
    val enchants: List<EquipmentEnchant> = emptyList(),
    /** ルーン一覧 */
    val runes: List<EquipmentRune> = emptyList(),
    /** 所有者が廃棄・売却・移管を制限しているか。既存個体の初期値は false。 */
    val isProtected: Boolean = false,
    val nexusOrigins: List<String> = emptyList(),
    val nexusRegisteredBooks: List<NexusRegisteredBook> = emptyList(),
) {
    /** 他の装備状態を保持して保護設定だけ変更した個体を返します。 */
    fun withProtection(protectedItem: Boolean): EquipmentInstance = copy(isProtected = protectedItem)
}

/** 聖典に保管された通常スキルブックの個体とマスターです。 */
data class NexusRegisteredBook(val equipmentInstanceId: String, val itemId: String)

/**
 * 装備インスタンスのステータスロール。
 * 作成時に確定した乱数範囲（min/max）を保持します。
 */
data class EquipmentStatRoll(
    /** ステータスロール ID（UUID） */
    val statRollId: String,
    /** ステータス種別 */
    val status: String,
    /** 確定した乱数下限値 */
    val min: String,
    /** 確定した乱数上限値 */
    val max: String,
    /** 表示順序 */
    val sortOrder: Int,
)

/**
 * 装備インスタンスに付与されたエンチャント。
 */
data class EquipmentEnchant @JvmOverloads constructor(
    /** エンチャントレコード ID（UUID） */
    val enchantId: String,
    /** 対象装備インスタンス ID（UUID） */
    val equipmentInstanceId: String,
    /** 使用しているスロット番号 */
    val slotIndex: Int,
    /** 付与元共通エンチャントマスタ ID */
    val enchantMasterId: String,
    /** 重複判定に使用する安定した効果 ID */
    val effectId: String,
    /** 付与ステータス */
    val status: String,
    /** 補正方式 */
    val type: String,
    /** 確定した付与値 */
    val value: Double,
    /** 固定済み。未指定の旧個体は未固定として扱う */
    val isLocked: Boolean = false,
)

/**
 * 装備インスタンスに装着されたルーン。
 */
data class EquipmentRune(
    /** ルーン装着レコード ID（UUID） */
    val runeId: String,
    /** 対象装備インスタンス ID（UUID） */
    val equipmentInstanceId: String,
    /** ルーンスロット番号 */
    val slotIndex: Int,
    /** 装着中のルーンアイテム ID */
    val itemId: String,
)
