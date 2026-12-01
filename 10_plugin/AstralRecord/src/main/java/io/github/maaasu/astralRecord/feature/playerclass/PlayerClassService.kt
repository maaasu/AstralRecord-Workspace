package io.github.maaasu.astralRecord.feature.playerclass

import io.github.maaasu.astralRecord.AstralRecord
import io.github.maaasu.astralRecord.feature.account.service.AccountService
import io.github.maaasu.astralRecord.feature.account.service.AccountDisplayNameFormatter
import io.github.maaasu.astralRecord.feature.account.model.AccountMode
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService
import io.github.maaasu.astralRecord.feature.`class`.model.ClassModel
import io.github.maaasu.astralRecord.feature.`class`.model.ClassStat
import io.github.maaasu.astralRecord.feature.`class`.service.ClassService
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassExperienceResult
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassLevelSetResult
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassProgressViewEntry
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassViewEntry
import io.github.maaasu.astralRecord.feature.playerclass.view.ClassLevelDisplay
import io.github.maaasu.astralRecord.feature.skill.service.SkillPresentationUtil
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService
import io.github.maaasu.astralRecord.feature.status.model.StatusType
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import java.util.LinkedHashSet
import java.util.Locale
import java.util.function.Consumer
import java.util.function.Predicate
import java.util.function.Supplier
import kotlin.math.roundToLong

class PlayerClassService @JvmOverloads constructor(
    private val accountService: AccountService? = null,
) {
    private val classService = ClassService()
    private var skillTreeService: SkillTreeService? = null
    private var classChangeListener: Consumer<AstPlayer>? = null
    private var afkStateProvider: Predicate<AstPlayer> = Predicate { false }
    private var inventoryService: InventoryService? = null
    private var playerListNameUpdatesEnabled = true

    fun setSkillTreeService(service: SkillTreeService) {
        skillTreeService = service
    }

    /**
     * クラス進行を inventory と同じローカルstateロックで確定するためのサービスを設定します。
     *
     * @param service account単位mutationと共通保存要求を提供するinventory service
     */
    fun setInventoryService(service: InventoryService) {
        inventoryService = service
    }

    /**
     * クラス変更後に追加の状態再評価を行う listener を設定します。
     *
     * @param listener クラス変更後のプレイヤーを受け取る listener
     */
    fun setClassChangeListener(listener: Consumer<AstPlayer>) {
        classChangeListener = listener
    }

    /**
     * Tab表示へAFK接頭辞を反映するための状態参照先を設定します。
     *
     * @param provider 指定プレイヤーがAFK中なら {@code true} を返す判定
     */
    fun setAfkStateProvider(provider: Predicate<AstPlayer>) {
        afkStateProvider = provider
    }

    /**
     * RPG側からプレイヤーリスト名を更新するか設定します。
     * Proxy連携中はProxyがTabのプレイヤーリスト名を正本として更新するため、RPG側の送信を停止します。
     *
     * @param enabled RPG側でプレイヤーリスト名を更新する場合は {@code true}
     */
    fun setPlayerListNameUpdatesEnabled(enabled: Boolean) {
        playerListNameUpdatesEnabled = enabled
    }

    fun loadAll(): Int = classService.loadAll()

    fun loadSnapshot(): Map<String, ClassModel> = classService.loadSnapshot()

    fun replaceSnapshot(snapshot: Map<String, ClassModel>) {
        classService.replaceSnapshot(snapshot)
        AstPlayerCache.getAll().forEach(::updatePlayerListName)
    }

    fun getLoadedClass(classId: String): ClassModel? = classService.getLoadedClass(classId)

    /** 実際に公開中のクラス定義をコピーする。再読込やAPI通信は行わない。 */
    fun snapshotLoadedClasses(): Map<String, ClassModel> = classService.getLoadedClasses().associateBy { it.id }

    /**
     * 管理編集APIとのクラス選択整合性を確認する公開クラス詳細応答のハッシュを返します。
     *
     * @return 未公開または詳細応答ハッシュが未準備なら空文字、公開済みなら SHA-256 小文字16進数
     */
    fun getClassCatalogHash(): String {
        val snapshot = classService.snapshotPublishedClasses() ?: return ""
        val classes = snapshot.values.sortedBy { it.id }
        if (classes.any { it.responseBodySha256.isBlank() }) return ""
        val canonical = classes.joinToString(separator = "") { "${it.id}\t${it.responseBodySha256}\n" }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return java.util.HexFormat.of().formatHex(digest)
    }

    fun getDisplayName(classId: String): String {
        val model = classService.getLoadedClass(classId) ?: return classId
        return ColorCodeUtil.toLegacyText(model.name, classId)
    }

    /**
     * クラスの3文字短縮名を返します。
     *
     * @param classId クラス ID
     * @return 色コードを反映した短縮名。未ロードの場合はクラス ID
     */
    fun getShortDisplayName(classId: String): String {
        val model = classService.getLoadedClass(classId) ?: return classId
        return ColorCodeUtil.toLegacyText(model.shortName, classId)
    }

    /**
     * タブのプレイヤーリスト名を、クラス短縮名・CLvとアカウント名・PLvのタグ付きで更新します。
     * Bukkit が保持するリスト名と同じ場合は再送しません。
     *
     * @param astPlayer 更新対象プレイヤー
     */
    fun updatePlayerListName(astPlayer: AstPlayer) {
        if (!playerListNameUpdatesEnabled) {
            return
        }
        val player = astPlayer.bukkit
        val label = playerListLabel(astPlayer)
        if (label != player.playerListName()) {
            player.playerListName(label)
        }
    }

    /** TAB用のクラス・CLv・AFKと、アカウント名・PLvを同じ括弧にまとめたタグを返します。 */
    fun playerListLabel(astPlayer: AstPlayer): Component = playerLabel(
        astPlayer,
        Component.empty()
            .append(Component.text("[", NamedTextColor.DARK_GRAY))
            .append(io.github.maaasu.astralRecord.feature.vip.view.AccountBenefitsView.tabName(astPlayer.account)
                .colorIfAbsent(NamedTextColor.WHITE))
            .append(PlayerMsgResource.formatPlainComponent(
                PlayerMsgId.P_7155.id,
                astPlayer.account.level.coerceAtLeast(1),
            )),
        true,
    )

    /**
     * メッセージ用の名前装飾を維持しながら、クラス・レベル・AFKラベルを組み立てます。
     *
     * @param astPlayer 表示対象プレイヤー
     * @param accountName 送信時点の装飾を適用したアカウント名
     * @return メッセージ用プレイヤーラベル
     */
    fun messageLabel(astPlayer: AstPlayer, accountName: Component): Component = playerLabel(astPlayer, accountName)

    /** TabだけのCLv接頭辞と、従来のチャット用Lv.接頭辞を切り替えて名前を組み立てます。 */
    private fun playerLabel(astPlayer: AstPlayer, standardName: Component, tab: Boolean = false): Component {
        if (astPlayer.account.mode == AccountMode.ADMIN) {
            return standardName
        }
        val classDisplayName = if (getLoadedClass(astPlayer.classId) == null) {
            PlayerMsgResource.getMessage(PlayerMsgId.P_7122.id)
        } else {
            getShortDisplayName(astPlayer.classId)
        }
        val classTag = PlayerMsgResource.formatPlainComponent(
            PlayerMsgId.P_5948.id,
            classDisplayName,
            ClassLevelDisplay.legacy(astPlayer.classLevel, isMaxClassLevel(astPlayer), if (tab) "CLv." else "Lv."),
        )
        var playerListName = classTag.append(Component.space())
        if (afkStateProvider.test(astPlayer)) {
            playerListName = playerListName
                .append(PlayerMsgResource.getComponent(PlayerMsgId.P_7121.id))
                .append(Component.space())
        }
        return playerListName.append(standardName)
    }

    fun getLoadedClasses(): List<ClassModel> = classService.getLoadedClasses()

    /**
     * 指定クラスレベルが公開中マスタの最大レベルへ到達済みか返します。
     *
     * @param classId 判定するクラス ID
     * @param level 判定するクラスレベル
     * @return 最大レベル以上なら {@code true}。クラス未ロード時は {@code false}
     */
    fun isMaxClassLevel(classId: String, level: Int): Boolean {
        val model = classService.getLoadedClass(classId) ?: return false
        return level >= maxClassLevel(model)
    }

    /**
     * 現在クラスが最大レベルへ到達済みか返します。
     *
     * @param astPlayer 判定対象プレイヤー
     * @return 現在クラスが最大レベル以上なら {@code true}
     */
    fun isMaxClassLevel(astPlayer: AstPlayer): Boolean =
        isMaxClassLevel(astPlayer.classId, astPlayer.classLevel)

    /**
     * 現在クラスの指定ステータス補正を返します。
     *
     * 補正値は `baseStats` と `growthPerLevel × (classLevel - 1)` の合計です。
     * クラス未ロード時は 0.0 を返します。
     *
     * @param astPlayer 対象プレイヤー。現在クラスとクラスレベルを参照します
     * @param statusType 取得するステータス種別
     * @return 現在クラスのステータス補正値
     */
    fun getStatusBonus(astPlayer: AstPlayer, statusType: StatusType): Double {
        val model = classService.getLoadedClass(astPlayer.classId) ?: return 0.0
        val base = classStatValue(model.baseStats, statusType)
        val level = astPlayer.classLevel.coerceIn(1, maxClassLevel(model))
        val growth = classStatValue(model.growthPerLevel, statusType) * (level - 1)
        return base + growth
    }

    /**
     * クラス経験値を加算し、到達済みレベルをセッション状態へ反映します。
     *
     * @param astPlayer 対象プレイヤー
     * @param experience 加算する基礎経験値
     * @return クラス経験値加算結果
     */
    fun grantClassExperience(astPlayer: AstPlayer, experience: Int): ClassExperienceResult {
        val result = grantClassExperienceStateOnly(astPlayer, experience)
        if (result.updatedLevel != result.previousLevel) {
            updatePlayerListName(astPlayer)
        }
        return result
    }

    /** Bukkit の表示を触らず、player-state snapshot 用のクラス経験値だけを更新します。 */
    fun grantClassExperienceStateOnly(astPlayer: AstPlayer, experience: Int): ClassExperienceResult {
        val model = classService.getLoadedClass(astPlayer.classId)
            ?: return ClassExperienceResult(astPlayer.classLevel.coerceAtLeast(1), astPlayer.classLevel.coerceAtLeast(1), 0, 0)
        val maxLevel = maxClassLevel(model)
        val previousLevel = astPlayer.classLevel.coerceIn(1, maxLevel)
        if (experience <= 0) {
            return ClassExperienceResult(previousLevel, previousLevel, 0, 0)
        }

        val result = executeLocalMutation(astPlayer) {
            val totalExperience = (astPlayer.classExperience + experience).coerceAtLeast(0L)
            var level = previousLevel
            while (level < maxLevel && totalExperience >= totalRequiredClassExperienceForLevel(model, level + 1)) {
                level++
            }
            astPlayer.classExperience = totalExperience
            astPlayer.classLevel = level
            persistClassProgress(astPlayer)
            val classPointGains = SkillTreeService.classPointsGained(model.id, previousLevel, level)
            ClassExperienceResult(previousLevel, level, experience, classPointGains)
        }
        return result
    }

    /**
     * プレイヤーの現在クラスを変更し、クラス進行度の保存を予約します。
     *
     * @param astPlayer 変更対象プレイヤー
     * @param classId 変更後のクラス ID
     */
    fun changeClass(astPlayer: AstPlayer, classId: String) {
        executeLocalMutation(astPlayer) {
            astPlayer.selectClass(classId)
            persistClassProgress(astPlayer)
        }
        skillTreeService?.refreshProgressDerivedState(astPlayer)
        classChangeListener?.accept(astPlayer)
        updatePlayerListName(astPlayer)
    }

    /**
     * 指定クラスのレベルを上限・下限内に丸めて設定します。
     *
     * @param astPlayer 対象プレイヤー
     * @param classId 設定対象クラス ID
     * @param requestedLevel 設定要求レベル
     * @return 設定前後のレベルとクラス上限
     */
    fun setClassLevel(astPlayer: AstPlayer, classId: String, requestedLevel: Long): ClassLevelSetResult? {
        val model = classService.getLoadedClass(classId) ?: return null
        val maxLevel = maxClassLevel(model)
        val previous = astPlayer.getClassProgress(model.id)
        val previousLevel = previous.level.coerceIn(1, maxLevel)
        val currentLevel = requestedLevel.coerceIn(1L, maxLevel.toLong()).toInt()
        val isCurrentClass = model.id.equals(astPlayer.classId, ignoreCase = true)
        val experience = totalRequiredClassExperienceForLevel(model, currentLevel)
        executeLocalMutation(astPlayer) {
            astPlayer.setClassProgress(model.id, currentLevel, experience)
            persistClassProgress(astPlayer, model.id, currentLevel, experience)
        }
        skillTreeService?.refreshProgressDerivedState(astPlayer)
        if (isCurrentClass && currentLevel != previousLevel) {
            updatePlayerListName(astPlayer)
        }
        return ClassLevelSetResult(model.id, previousLevel, currentLevel, maxLevel)
    }

    /**
     * 必要クラスが現在クラスそのもの、またはいずれかの転職前提クラスなら true を返します。
     * 複数の前提経路をすべて辿り、循環定義があっても停止します。
     */
    fun matchesCurrentClassCondition(astPlayer: AstPlayer, requiredClassId: String): Boolean =
        isClassOrAncestor(astPlayer.classId, requiredClassId)

    fun isClassOrAncestor(currentClassId: String, requiredClassId: String): Boolean {
        val required = requiredClassId.trim().lowercase(Locale.ROOT)
        if (required.isEmpty()) {
            return true
        }
        val queue = java.util.ArrayDeque<String>()
        val visited = mutableSetOf<String>()
        queue.add(currentClassId.trim().lowercase(Locale.ROOT))
        while (queue.isNotEmpty()) {
            val classId = queue.removeFirst()
            if (!visited.add(classId)) {
                continue
            }
            if (classId == required) {
                return true
            }
            val model = classService.getLoadedClass(classId) ?: continue
            model.unlockClassLevel.forEach { requirement ->
                queue.addLast(requirement.classId.trim().lowercase(Locale.ROOT))
            }
        }
        return false
    }

    /**
     * 現在クラスレベル内の経験値進捗率を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 0.0 から 1.0 の進捗率
     */
    fun classExperienceProgress(astPlayer: AstPlayer): Double {
        val model = classService.getLoadedClass(astPlayer.classId) ?: return 0.0
        return classExperienceProgress(model, astPlayer.classLevel, astPlayer.classExperience)
    }

    private fun classExperienceProgress(model: ClassModel, classLevel: Int, classExperience: Long): Double {
        val maxLevel = maxClassLevel(model)
        val level = classLevel.coerceIn(1, maxLevel)
        if (level >= maxLevel) {
            return 1.0
        }
        val current = totalRequiredClassExperienceForLevel(model, level)
        val next = totalRequiredClassExperienceForLevel(model, level + 1)
        val range = next - current
        if (range <= 0L) {
            return 0.0
        }
        return ((classExperience - current).coerceAtLeast(0L).toDouble() / range.toDouble())
            .coerceIn(0.0, 1.0)
    }

    /**
     * 現在クラスレベルから次のクラスレベルまでに必要な残り経験値を返します。
     * 最大レベル到達済みの場合は 0 を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 次のレベルまでの残り累計クラス経験値
     */
    fun classExperienceRemainingToNextLevel(astPlayer: AstPlayer): Long {
        val model = classService.getLoadedClass(astPlayer.classId) ?: return 0L
        return classExperienceRemainingToNextLevel(model, astPlayer.classLevel, astPlayer.classExperience)
    }

    private fun classExperienceRemainingToNextLevel(
        model: ClassModel,
        classLevel: Int,
        classExperience: Long,
    ): Long {
        val maxLevel = maxClassLevel(model)
        val level = classLevel.coerceIn(1, maxLevel)
        if (level >= maxLevel) {
            return 0L
        }
        val nextRequired = totalRequiredClassExperienceForLevel(model, level + 1)
        return (nextRequired - classExperience).coerceAtLeast(0L)
    }

    /**
     * プレイヤー情報 GUI 向けに、読み込み済み全クラスの独立した進行度を返します。
     *
     * @param astPlayer 表示対象プレイヤー
     * @return クラスマスタ順の進行度一覧
     */
    fun getClassProgressViewEntries(astPlayer: AstPlayer): List<ClassProgressViewEntry> {
        val employedClassIds = astPlayer.getAllClassProgresses()
            .map { it.classId }
            .toSet()
        return classService.getLoadedClasses()
            .filter { model -> employedClassIds.any { it.equals(model.id, ignoreCase = true) } }
            .map { model ->
                val progress = astPlayer.getClassProgress(model.id)
                ClassProgressViewEntry(
                    id = model.id,
                    name = ColorCodeUtil.toLegacyText(model.name, model.id),
                    icon = model.icon,
                    iconTexture = model.iconTexture,
                    level = progress.level,
                    maxLevel = maxClassLevel(model),
                    experience = progress.experience,
                    experienceProgress = classExperienceProgress(model, progress.level, progress.experience),
                    experienceRemaining = classExperienceRemainingToNextLevel(model, progress.level, progress.experience),
                    current = model.id.equals(astPlayer.classId, ignoreCase = true),
                )
            }
    }

    fun getClassViewEntries(astPlayer: AstPlayer): List<ClassViewEntry> {
        val skillRegistry = AstralRecord.getInstance().skillService?.registry()
        return classService.getLoadedClasses().map { model ->
            val changeAvailability = evaluateChangeRequirements(astPlayer, model)
            val adjustmentInProgress = model.adminChangeOnly
            ClassViewEntry(
                id = model.id,
                typeDisplay = resolveTypeDisplay(model.type),
                name = ColorCodeUtil.toLegacyText(model.name, model.id),
                description = model.description?.let { ColorCodeUtil.toLegacyText(it, "") },
                icon = model.icon,
                iconTexture = model.iconTexture,
                roleDisplay = resolveRoleDisplay(model.role),
                unlockConditions = buildUnlockConditionLines(astPlayer, model),
                changeAvailable = changeAvailability.available,
                changeBlockedReasons = changeAvailability.blockedReasons,
                baseStats = model.baseStats.map { formatStatLine(it, false) },
                growthPerLevel = model.growthPerLevel.map { formatStatLine(it, true) },
                usableSkills = model.usableSkills.map { reference ->
                    val skillId = reference.trim().removePrefix("skill:")
                    SkillPresentationUtil.legacyName(skillRegistry?.getDefinition(skillId), skillId)
                },
                adjustmentInProgress = adjustmentInProgress,
                guiSlot = model.classGui?.slot,
            )
        }
    }

    fun canChangeClass(astPlayer: AstPlayer, classId: String): Boolean {
        val model = classService.getLoadedClass(classId) ?: return false
        return !model.commandOnly && (astPlayer.hasAdminPermission() || evaluateChangeRequirements(astPlayer, model).available)
    }

    fun getClassSuggestions(): List<String> {
        val suggestions = LinkedHashSet<String>()
        for (model in classService.getLoadedClasses()) {
            suggestions.add(model.id)

            val displayName = ColorCodeUtil.toPlainText(model.name, model.id)
            if (displayName.isNotBlank()) {
                suggestions.add(displayName)
            }
        }
        return suggestions.toList()
    }

    fun resolveLoadedClass(input: String): ClassModel? {
        val normalizedInput = normalizeLookupValue(input)
        if (normalizedInput.isEmpty()) {
            return null
        }

        classService.getLoadedClass(input)?.let { return it }

        return classService.getLoadedClasses().firstOrNull { model ->
            normalizeLookupValue(model.id) == normalizedInput
                || normalizeLookupValue(model.name) == normalizedInput
        }
    }

    fun resolveLoadedClassId(input: String): String? = resolveLoadedClass(input)?.id

    /**
     * 戦闘検証プリセットに必要な職業レベルと、転職前提職のレベルを解決します。
     * @return マスターに存在し、上限内の場合の設定レベル。定義が無効な場合は null
     */
    fun progressionPresetClassLevels(classId: String, classLevel: Int): Map<String, Int>? {
        val levels = linkedMapOf<String, Int>()
        fun collect(id: String, level: Int): Boolean {
            val model = classService.getLoadedClass(id) ?: return false
            if (level !in 1..maxClassLevel(model)) return false
            if ((levels[model.id] ?: 0) >= level) return true
            levels[model.id] = level
            return model.unlockClassLevel.all { collect(it.classId, it.level) }
        }
        return if (collect(classId, classLevel) && levels[classId] == classLevel) levels else null
    }

    /**
     * 外側の保存ロック内で戦闘検証プリセットの職業進行度を反映します。
     * @param astPlayer 変更対象
     * @param classId 選択する職業
     * @param levels 検証済みの職業レベル
     */
    fun applyProgressionPresetClasses(astPlayer: AstPlayer, classId: String, levels: Map<String, Int>) {
        for ((id, level) in levels) {
            val model = checkNotNull(classService.getLoadedClass(id))
            val experience = totalRequiredClassExperienceForLevel(model, level)
            astPlayer.setClassProgress(id, level, experience)
            persistClassProgress(astPlayer, id, level, experience)
        }
        astPlayer.selectClass(classId)
        persistClassProgress(astPlayer)
    }

    /**
     * プリセット適用後の職業に依存する表示と効果を更新します。
     * @param astPlayer 変更対象
     */
    fun refreshProgressionPresetClass(astPlayer: AstPlayer) {
        classChangeListener?.accept(astPlayer)
        updatePlayerListName(astPlayer)
    }

    /**
     * プリセットの選択職が直接許可するスキル参照を取得します。
     * @param classId 選択職ID
     * @return 使用を許可するスキル参照
     */
    fun progressionPresetUsableSkills(classId: String): List<String> =
        classService.getLoadedClass(classId)?.usableSkills.orEmpty()

    fun clearCache() = classService.clearCache()

    private fun evaluateChangeRequirements(astPlayer: AstPlayer, model: ClassModel): ChangeAvailability {
        val blockedReasons = mutableListOf<String>()
        if (model.commandOnly) {
            blockedReasons += PlayerMsgResource.getMessage(PlayerMsgId.P_5851.id)
        }
        if (model.unlockLevel > 1 && astPlayer.account.level < model.unlockLevel) {
            blockedReasons += "&e\u30d7\u30ec\u30a4\u30e4\u30fc &7Lv.${model.unlockLevel} \u304c\u5fc5\u8981\u3067\u3059"
        }

        for (requirement in model.unlockClassLevel) {
            val enoughLevel = astPlayer.getClassProgress(requirement.classId).level >= requirement.level
            if (!enoughLevel) {
                blockedReasons +=
                    "${getDisplayName(requirement.classId)} &7Lv.${requirement.level} \u304c\u5fc5\u8981\u3067\u3059"
            }
        }

        return ChangeAvailability(
            available = if (model.adminChangeOnly && !astPlayer.hasAdminPermission()) {
                false
            } else {
                blockedReasons.isEmpty()
            },
            blockedReasons = blockedReasons,
        )
    }

    private fun buildUnlockConditionLines(astPlayer: AstPlayer, model: ClassModel): List<String> {
        val lines = mutableListOf<String>()
        if (model.unlockLevel > 1) {
            lines += "&e\u30d7\u30ec\u30a4\u30e4\u30fc &7Lv.${model.unlockLevel}"
        }
        for (requirement in model.unlockClassLevel) {
            val enoughLevel = astPlayer.getClassProgress(requirement.classId).level >= requirement.level
            val displayName = if (!enoughLevel) {
                "&c${ColorCodeUtil.toPlainText(getDisplayName(requirement.classId), requirement.classId)}"
            } else {
                getDisplayName(requirement.classId)
            }
            lines += "$displayName &7Lv.${requirement.level}"
        }
        return lines
    }

    private fun resolveTypeDisplay(type: String): String =
        when (type.trim().uppercase(Locale.ROOT)) {
            "CLASS" -> "\u8077\u696d"
            else -> type
        }

    private fun resolveRoleDisplay(role: String): String =
        when (role.trim().uppercase(Locale.ROOT)) {
            "TANK" -> "\u30bf\u30f3\u30af"
            "DEALER" -> "\u30a2\u30bf\u30c3\u30ab\u30fc"
            "SUPPORT" -> "\u30b5\u30dd\u30fc\u30c8"
            else -> role
        }

    private fun formatStatLine(stat: ClassStat, perLevel: Boolean): String {
        val statusType = resolveStatusType(stat.status)
        val suffix = if (perLevel) " /Lv" else ""
        if (statusType != null) {
            return "${statusType.legacyColor()}${statusType.displayName} &7${statusType.formatSignedValue(stat.value)}$suffix"
        }
        return "&f${stat.status} &7${formatSignedClassStat(stat.value)}$suffix"
    }

    private fun resolveStatusType(rawStatus: String): StatusType? =
        try {
            StatusType.valueOf(rawStatus.trim().uppercase(Locale.ROOT))
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun classStatValue(stats: List<ClassStat>, statusType: StatusType): Double =
        stats.firstOrNull { stat ->
            normalizeStatusKey(stat.status) == statusType.name
        }?.value ?: 0.0

    private fun maxClassLevel(model: ClassModel): Int =
        model.maxLevel.coerceAtLeast(1)

    private fun totalRequiredClassExperienceForLevel(model: ClassModel, targetLevel: Int): Long {
        var total = 0L
        for (level in 1 until targetLevel.coerceAtLeast(1)) {
            total += requiredClassExperienceForNextLevel(model, level)
        }
        return total
    }

    private fun requiredClassExperienceForNextLevel(model: ClassModel, currentLevel: Int): Long {
        val normalizedLevel = currentLevel.coerceAtLeast(1)
        val base = 45L + normalizedLevel.toLong() * normalizedLevel.toLong() * 8L
        val milestone = if (normalizedLevel % 10 == 0) 150L + normalizedLevel * 12L else 0L
        val rate = model.expRate.coerceAtLeast(10)
        return ((base + milestone).toDouble() * rate.toDouble() / 100.0).roundToLong().coerceAtLeast(1L)
    }

    private fun normalizeStatusKey(status: String): String =
        status.trim().replace(' ', '_').replace('-', '_').uppercase(Locale.ROOT)

    private fun normalizeLookupValue(value: String): String {
        return ColorCodeUtil.toPlainText(value, value).trim().lowercase(Locale.ROOT)
    }

    private fun formatClassStat(value: Double): String {
        val longValue = value.toLong()
        return if (value == longValue.toDouble()) {
            longValue.toString()
        } else {
            "%.2f".format(Locale.ROOT, value)
        }
    }

    private fun formatSignedClassStat(value: Double): String =
        (if (value > 0.0) "+" else "") + formatClassStat(value)

    private fun persistClassProgress(astPlayer: AstPlayer) {
        persistClassProgress(astPlayer, astPlayer.classId, astPlayer.classLevel, astPlayer.classExperience)
    }

    private fun persistClassProgress(
        astPlayer: AstPlayer,
        classId: String,
        classLevel: Int,
        classExperience: Long,
    ) {
        val updated = accountService?.updateClassProgressCached(
            astPlayer.account,
            classId,
            classLevel,
            classExperience,
            astPlayer.user.uuid,
        ) ?: return
        astPlayer.account = updated
    }

    private fun <T> executeLocalMutation(astPlayer: AstPlayer, mutation: () -> T): T {
        val service = inventoryService ?: return mutation()
        return service.executeLocalPlayerMutation(astPlayer.account.uuid, Supplier { mutation() })
    }

    private data class ChangeAvailability(
        val available: Boolean,
        val blockedReasons: List<String>,
    )
}
