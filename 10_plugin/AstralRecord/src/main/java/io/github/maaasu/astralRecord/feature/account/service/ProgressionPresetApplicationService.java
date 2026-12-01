package io.github.maaasu.astralRecord.feature.account.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.inventory.model.AccessorySlotType;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService.ProgressionPresetGear;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentHandType;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.PresetEquipmentEnchant;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.model.SkillKind;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService.ProgressionPresetSigil;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSynthesisMaterialEligibility;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 戦闘検証用の構成をオンラインアカウントの保存状態へ反映します。 */
public final class ProgressionPresetApplicationService {
    public enum Result {
        APPLIED,
        UNAVAILABLE,
        INVALID,
        BAG_FULL
    }

    private final AccountService accounts;
    private final PlayerClassService classes;
    private final SkillTreeService tree;
    private final InventoryService inventory;
    private final SkillBindPresetService bindings;
    private final ItemService items;
    private final LearnedSkillService learned;
    private final SkillService skills;
    private final StatusService status;
    private final SkillActionRingService actionRing;
    private final GuideService guideService;

    public ProgressionPresetApplicationService(
        AccountService accounts, PlayerClassService classes, SkillTreeService tree, InventoryService inventory,
        SkillBindPresetService bindings, ItemService items, LearnedSkillService learned, SkillService skills,
        StatusService status, SkillActionRingService actionRing, GuideService guideService
    ) {
        this.accounts = accounts;
        this.classes = classes;
        this.tree = tree;
        this.inventory = inventory;
        this.bindings = bindings;
        this.items = items;
        this.learned = learned;
        this.skills = skills;
        this.status = status;
        this.actionRing = actionRing;
        this.guideService = guideService;
    }

    /**
     * 対象アカウントの戦闘状態とガイドの達成をメインスレッドで反映し、保存を予約します。
     * @param player 対象のオンラインプレイヤー
     * @param preset 適用するプリセット
     * @param checkpoint 指定レベルの構成
     * @param playerLevel 適用するプレイヤーレベル
     * @return ローカルでの適用結果
     */
    public @NotNull Result apply(
        @NotNull AstPlayer player, @NotNull ProgressionPreset preset,
        @NotNull ProgressionPreset.Checkpoint checkpoint, int playerLevel
    ) {
        UUID accountId = player.getAccount().getUuid();
        if (!Bukkit.isPrimaryThread() || !player.getBukkit().isOnline() || player.getBukkit().isDead()
            || AstPlayerCache.get(player.getBukkit()) != player || player.getAccount().getMode() != AccountMode.PLAYER
            || player.isPassiveSkillSessionClosed() || !tree.isStateReady(player) || !bindings.hasLoadedPresets(accountId)
            || !learned.hasLoadedSkills(accountId) || learned.hasMutationInProgress(accountId)
            || inventory.getInventories(accountId).isEmpty()) {
            return Result.UNAVAILABLE;
        }
        if (playerLevel < ProgressionPreset.MIN_LEVEL || playerLevel > ProgressionPreset.MAX_LEVEL
            || !preset.atLevel(playerLevel).equals(checkpoint)) {
            return Result.INVALID;
        }
        List<GuideEntry> guides = guideService.resolveProgressionPresetGuides(checkpoint.completedGuideIds());
        if (guides == null) return Result.INVALID;
        if (!guides.isEmpty() && !guideService.isProgressLoaded(accountId)) return Result.UNAVAILABLE;

        ApplicationResult result;
        try {
            result = inventory.executeLocalPlayerMutation(accountId,
                () -> applyLocked(player, preset.classId(), checkpoint, playerLevel, guides));
        } catch (InventorySaveCoordinator.ExternalOperationPendingException | GuideProgressUnavailableException pending) {
            return Result.UNAVAILABLE;
        }
        if (result.status() == Result.APPLIED) {
            try {
                if (player.isBedrock()) actionRing.forgetBedrockHotbar(player.getBukkit());
                player.getBukkit().closeInventory();
                skills.clearCasterState(player.getBukkit().getUniqueId());
                inventory.refreshProgressionPresetEquipment(player);
                tree.refreshProgressDerivedState(player);
                classes.refreshProgressionPresetClass(player);
                status.refreshStatus(player);
                status.restoreAll(player, null);
                actionRing.prepareProgressionPresetSelection(player,
                    checkpoint.skills().stream().anyMatch(entry -> entry.slot() == 1));
                guideService.refreshProgressionPresetGuides(player, guides, result.unlockedNodes());
            } finally {
                inventory.queueLocalPlayerSave(accountId);
            }
        }
        return result.status();
    }

    /** 保存lane内で確定したプリセットの結果と、今回置き換えた解放行を返します。 */
    private ApplicationResult applyLocked(
        AstPlayer player, String classId, ProgressionPreset.Checkpoint checkpoint, int level, List<GuideEntry> guides
    ) {
        UUID accountId = player.getAccount().getUuid();
        Map<String, Integer> classLevels = classes.progressionPresetClassLevels(classId, checkpoint.classLevel());
        if (classLevels == null) return new ApplicationResult(Result.INVALID);
        List<SkillTreeUnlockedNode> nodes = tree.prepareProgressionPresetNodes(
            player, classId, level, classLevels, checkpoint.nodes());
        if (nodes == null) return new ApplicationResult(Result.INVALID);

        Map<String, ProgressionPresetGear> gear = new LinkedHashMap<>();
        for (var entry : checkpoint.equipment()) {
            ItemModel item = items.findLoadedById(itemId(entry.item()));
            AccessorySlotType accessorySlot = null;
            try {
                accessorySlot = AccessorySlotType.valueOf(entry.slot());
            } catch (IllegalArgumentException ignored) {
                // 通常装備とスキルブックは EquipmentType で検証する。
            }
            boolean matchingSlot;
            if (accessorySlot != null && accessorySlot.isAccessory()) {
                matchingSlot = item != null && item.getEquipment() != null
                    && item.getEquipment().getSlot() == ItemEquipmentSlot.ACCESSORY
                    && accessorySlot.matchesEquipmentTag(item.getEquipment().getTag());
            } else {
                EquipmentType type;
                try {
                    type = EquipmentType.valueOf(entry.slot());
                } catch (IllegalArgumentException invalid) {
                    return new ApplicationResult(Result.INVALID);
                }
                matchingSlot = item != null && item.getEquipment() != null
                    && EquipmentType.fromItemEquipmentSlot(item.getEquipment().getSlot()) == type;
            }
            if (item == null || item.getEquipment() == null
                || !matchingSlot
                || !EquipmentRequirementService.check(level, classId, checkpoint.classLevel(), item.getEquipment()).allowed()
                || !ItemService.supportsInitialEquipmentEnhancement(item, entry.enhanceLevel())) {
                return new ApplicationResult(Result.INVALID);
            }
            var enchantDefinition = item.getEquipment().getEnchant();
            if (entry.enchants().size() > (enchantDefinition == null ? 0 : enchantDefinition.getMaxSlots())) {
                return new ApplicationResult(Result.INVALID);
            }
            List<PresetEquipmentEnchant> enchants = new ArrayList<>();
            for (var configured : entry.enchants()) {
                var master = items.findEnchantMasterById(configured.enchantMasterId().substring("enchant:".length()));
                var enchant = PresetEquipmentEnchant.resolve(master, item.getEquipment().getSlot(),
                    configured.effectId(), configured.value());
                if (enchant == null) return new ApplicationResult(Result.INVALID);
                enchants.add(enchant);
            }
            gear.put(entry.slot(), new ProgressionPresetGear(item, entry.enhanceLevel(), List.copyOf(enchants)));
        }

        ProgressionPresetGear mainHand = gear.get("MAIN_HAND");
        if (mainHand == null || gear.containsKey("OFF_HAND")
            && mainHand.model().getEquipment().getHandType() == ItemEquipmentHandType.TWO) {
            return new ApplicationResult(Result.INVALID);
        }

        Set<String> permitted = new LinkedHashSet<>();
        classes.progressionPresetUsableSkills(classId).forEach(skill -> permitted.add(skillId(skill)));
        for (var node : nodes) {
            tree.getNode(node.nodeId()).skillEffects().forEach(effect -> permitted.add(skillId(effect.skillId())));
        }
        ProgressionPresetGear skillbook = gear.get("SKILLBOOK");
        if (skillbook != null) {
            skillbook.model().getEquipment().getUsableSkills().forEach(skill -> permitted.add(skillId(skill)));
        }
        var loadout = prepareSkillLoadout(checkpoint, permitted, level);
        if (loadout == null) return new ApplicationResult(Result.INVALID);

        return switch (inventory.applyProgressionPresetEquipment(player, gear, checkpoint.hotbar(),
            checkpoint.inventory(),
            () -> applyProgress(player, classId, classLevels, level, nodes, loadout, guides))) {
            case APPLIED -> new ApplicationResult(Result.APPLIED, nodes);
            case UNAVAILABLE -> new ApplicationResult(Result.UNAVAILABLE);
            case INVALID -> new ApplicationResult(Result.INVALID);
            case BAG_FULL -> new ApplicationResult(Result.BAG_FULL);
        };
    }

    private void applyProgress(
        AstPlayer player, String classId, Map<String, Integer> classLevels, int level, List<SkillTreeUnlockedNode> nodes,
        PreparedSkillLoadout loadout, List<GuideEntry> guides
    ) {
        UUID accountId = player.getAccount().getUuid();
        List<Runnable> rollback = List.of(
            player.captureProgressionPresetRollback(),
            accounts.captureProgressionPresetRollback(accountId),
            tree.captureProgressionPresetRollback(player),
            learned.captureProgressionPresetRollback(accountId),
            bindings.captureProgressionPresetRollback(accountId)
        );
        try {
            updateProgress(player, classId, classLevels, level, nodes, loadout);
            if (!guideService.completeProgressionPresetGuides(accountId, guides)) {
                throw new GuideProgressUnavailableException();
            }
        } catch (RuntimeException | Error failure) {
            rollback.reversed().forEach(Runnable::run);
            throw failure;
        }
    }

    private static final class GuideProgressUnavailableException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private void updateProgress(
        AstPlayer player, String classId, Map<String, Integer> classLevels, int level, List<SkillTreeUnlockedNode> nodes,
        PreparedSkillLoadout loadout
    ) {
        UUID accountId = player.getAccount().getUuid();
        player.setAccount(accounts.setPlayerLevelCached(player.getAccount(), level, player.getUser().getUuid())
            .updatedAccount());
        classes.applyProgressionPresetClasses(player, classId, classLevels);
        tree.applyProgressionPresetNodes(player, nodes);
        Map<String, String> learnedInstanceIds = new LinkedHashMap<>();
        loadout.learnedSkills().forEach((id, skill) -> learnedInstanceIds.put(id,
            learned.ensureProgressionPresetSkill(accountId, id, skill.level(), skill.sigils(), skill.exactConfiguration())));
        bindings.applyProgressionPresetBindings(accountId,
            resolveBindings(learnedInstanceIds, loadout.active(), SkillBindPreset.ACTIVE_SLOT_COUNT),
            resolveBindings(learnedInstanceIds, loadout.passive(), SkillBindPreset.PASSIVE_SLOT_COUNT));
    }

    /** 習得する個体と現在の職業で使用するスキル枠を、状態更新前に検証します。 */
    private @Nullable PreparedSkillLoadout prepareSkillLoadout(
        ProgressionPreset.Checkpoint checkpoint, Set<String> permitted, int playerLevel
    ) {
        Map<String, PreparedSkill> prepared = new LinkedHashMap<>();
        boolean explicitLearning = checkpoint.learnedSkills() != null;
        if (explicitLearning) {
            for (var entry : checkpoint.learnedSkills()) {
                String id = skillId(entry.skill());
                var definition = skills.registry().getDefinition(id);
                var skill = prepareSkill(entry.configuration(), definition, playerLevel);
                if (skill == null || prepared.putIfAbsent(id, skill) != null) return null;
            }
        }
        if (!prepareBindings(checkpoint.skills(), SkillKind.ACTIVE, permitted, playerLevel, explicitLearning, prepared)
            || !prepareBindings(checkpoint.passives(), SkillKind.PASSIVE, permitted, playerLevel, explicitLearning, prepared)) {
            return null;
        }
        if (!explicitLearning) {
            for (String id : permitted) {
                var definition = skills.registry().getDefinition(id);
                if (definition != null && isBindFree(definition) && definition.getRequiredLevel() <= playerLevel) {
                    prepared.putIfAbsent(id, new PreparedSkill(1, List.of(), false));
                }
            }
        }
        return new PreparedSkillLoadout(prepared, checkpoint.skills(), checkpoint.passives());
    }

    /** 使用許可とスキル種別を検証し、旧形式の場合は枠から習得する個体を組み立てます。 */
    private boolean prepareBindings(
        List<ProgressionPreset.SkillBinding> entries, SkillKind kind, Set<String> permitted, int playerLevel,
        boolean explicitLearning, Map<String, PreparedSkill> prepared
    ) {
        for (var entry : entries) {
            String id = skillId(entry.skill());
            var definition = skills.registry().getDefinition(id);
            if (!permitted.contains(id) || definition == null || definition.getKind() != kind) return false;
            if (explicitLearning) {
                if (!prepared.containsKey(id) || isBindFree(definition) || entry.configuration() != null) return false;
            } else {
                var skill = prepareSkill(entry.configuration(), definition, playerLevel);
                if (skill == null) return false;
                prepared.put(id, skill);
            }
        }
        return true;
    }

    /** マスターに照らして習得条件・個体レベル・シジルを検証します。 */
    private @Nullable PreparedSkill prepareSkill(
        @Nullable ProgressionPreset.SkillConfiguration configuration, @Nullable SkillDefinition definition,
        int playerLevel
    ) {
        if (definition == null || definition.getRequiredLevel() > playerLevel) return null;
        if (configuration == null) return new PreparedSkill(1, List.of(), false);
        int level = configuration.level();
        if (level < 1 || level > definition.getMaxLevel()) return null;
        if (isBindFree(definition)) {
            return level == 1 && configuration.sigils().isEmpty() ? new PreparedSkill(1, List.of(), false) : null;
        }
        int maxSigilSlot = SkillSynthesisMaterialEligibility.sigilSlotCount(level, definition);
        Set<String> equipGroups = new HashSet<>();
        Set<Integer> sigilSlots = new HashSet<>();
        List<ProgressionPresetSigil> sigils = new ArrayList<>();
        for (var configured : configuration.sigils()) {
            ItemModel item = items.findLoadedById(itemId(configured.item()));
            if (configured.slot() < 1 || configured.slot() > maxSigilSlot || !sigilSlots.add(configured.slot())
                || item == null || ItemCategory.fromApiValue(item.getCategory()) != ItemCategory.SIGIL
                || item.getSigil() == null || definition.getAllowedSigilIds().stream()
                    .noneMatch(allowed -> allowed.trim().equalsIgnoreCase(item.getId()))) {
                return null;
            }
            String group = item.getSigil().getEquipGroupId().trim();
            if (group.isBlank() || !equipGroups.add(group.toLowerCase(Locale.ROOT))) return null;
            sigils.add(new ProgressionPresetSigil(item.getId(), group, configured.slot() - 1));
        }
        return new PreparedSkill(level, sigils, true);
    }

    /** スロット消費なしで発動するパッシブかを返します。 */
    private static boolean isBindFree(SkillDefinition definition) {
        return definition.getKind() == SkillKind.PASSIVE && !definition.getPassiveBindRequired();
    }

    /** 確定した習得個体IDで指定枠を埋め、空き枠は null として保持します。 */
    private static List<String> resolveBindings(
        Map<String, String> learnedInstanceIds, List<ProgressionPreset.SkillBinding> entries, int slotCount
    ) {
        List<String> slots = new ArrayList<>(Collections.nCopies(slotCount, null));
        for (var entry : entries) {
            slots.set(entry.slot() - 1, learnedInstanceIds.get(skillId(entry.skill())));
        }
        return slots;
    }

    /** プリセットの適用結果と、適用成功時にのみ保持する検証済み解放行です。 */
    private record ApplicationResult(Result status, List<SkillTreeUnlockedNode> unlockedNodes) {
        private ApplicationResult {
            unlockedNodes = List.copyOf(unlockedNodes);
        }

        private ApplicationResult(Result status) {
            this(status, List.of());
        }
    }

    private record PreparedSkill(int level, List<ProgressionPresetSigil> sigils, boolean exactConfiguration) { }

    private record PreparedSkillLoadout(
        Map<String, PreparedSkill> learnedSkills, List<ProgressionPreset.SkillBinding> active,
        List<ProgressionPreset.SkillBinding> passive
    ) { }

    private static String skillId(String reference) {
        return reference.startsWith("skill:") ? reference.substring("skill:".length()) : reference;
    }

    private static String itemId(String reference) {
        return reference.substring("item:".length());
    }
}
