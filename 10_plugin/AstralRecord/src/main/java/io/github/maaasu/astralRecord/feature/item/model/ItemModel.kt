package io.github.maaasu.astralRecord.feature.item.model

/**
 * アイテム定義。
 */
data class ItemModel @JvmOverloads constructor(
    val schemaVersion: Int,
    val id: String,
    val category: String,
    val name: String,
    val icon: String,
    val rarity: String,
    val maxStack: Int = 64,
    val saleValue: Int,
    val customModelData: Int?,
    val appearance: ItemAppearance?,
    val lore: List<String> = emptyList(),
    val unTradeable: Boolean,
    val unSellable: Boolean,
    val bundle: ItemBundle?,
    val currency: ItemCurrency?,
    val equipment: ItemEquipment?,
    val rune: ItemRune?,
    val consumable: ItemConsumable?,
    val sigil: ItemSigil? = null,
    val orb: ItemOrb? = null,
    val iconTexture: String? = null,
    /** API詳細応答の原文バイトをSHA-256化した照合値。runtime JSONへは出さない。 */
    @field:Transient val responseBodySha256: String = "",
    /** 効果を付与せず、アイコンのエンチャント光沢だけを表示します。 */
    val iconGlint: Boolean = false,
    /** カテゴリとは独立した表示・絞り込み用のタグ。 */
    val tags: List<String> = emptyList(),
)
