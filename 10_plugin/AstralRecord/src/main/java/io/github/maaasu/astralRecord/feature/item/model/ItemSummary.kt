package io.github.maaasu.astralRecord.feature.item.model

/**
 * 一覧APIで返却される最小アイテム情報。
 */
data class ItemSummary @JvmOverloads constructor(
    val id: String,
    val category: String,
    val tags: List<String> = emptyList(),
)

