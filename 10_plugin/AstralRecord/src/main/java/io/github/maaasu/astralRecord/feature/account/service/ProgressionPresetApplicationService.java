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
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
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
import java.util.Comparator;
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

        Result result;
        try {
            result = inventory.executeLocalPlayerMutation(accountId,
                () -> applyLocked(player, preset.classId(), checkpoint, playerLevel, guides));
        } catch (InventorySaveCoordinator.ExternalOperationPendingException | GuideProgressUnavailableException pending) {
            return Result.UNAVAILABLE;
        }
        if (result == Result.APPLIED) {
            try {
                if (player.isBedrock()) actionRing.forgetBedrockHotbar(player.getBukkit());
                player.getBukkit().closeInventory();
                skills.clearCasterState(player.getBukkit().getUniqueId());
                inventory.refreshProgressionPresetEquipment(player);
                tree.refreshProgressDerivedState(player);
                classes.refreshProgressionPresetClass(player);
                status.refreshStatus(player);
                status.restoreAll(player, null);
                actionRing.prepareProgressionPresetSelection(player);
            } finally {
                inventory.queueLocalPlayerSave(accountId);
            }
            guideService.refreshProgressionPresetGuides(player, guides);
        }
        return result;
    }

    private Result applyLocked(
        AstPlayer player, String classId, ProgressionPreset.Checkpoint checkpoint, int level, List<GuideEntry> guides
    ) {
        UUID accountId = player.getAccount().getUuid();
        Map<String, Integer> classLevels = classes.progressionPresetClassLevels(classId, checkpoint.classLevel());
        if (classLevels == null) return Result.INVALID;
        List<SkillTreeUnlockedNode> nodes = tree.prepareProgressionPresetNodes(
            player, classId, level, classLevels, checkpoint.nodes());
        if (nodes == null) return Result.INVALID;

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
                    return Result.INVALID;
                }
                matchingSlot = item != null && item.getEquipment() != null
                    && EquipmentType.fromItemEquipmentSlot(item.getEquipment().getSlot()) == type;
            }
            if (item == null || item.getEquipment() == null
                || !matchingSlot
                || !EquipmentRequirementService.check(level, classId, checkpoint.classLevel(), item.getEquipment()).allowed()
                || !ItemService.supportsInitialEquipmentEnhancement(item, entry.enhanceLevel())) {
                return Result.INVALID;
            }
            var enchantDefinition = item.getEquipment().getEnchant();
            if (entry.enchants().size() > (enchantDefinition == null ? 0 : enchantDefinition.getMaxSlots())) {
                return Result.INVALID;
            }
            List<PresetEquipmentEnchant> enchants = new ArrayList<>();
            for (var configured : entry.enchants()) {
                var master = items.findEnchantMasterById(configured.enchantMasterId().substring("enchant:".length()));
                var enchant = PresetEquipmentEnchant.resolve(master, item.getEquipment().getSlot(),
                    configured.effectId(), configured.value());
                if (enchant == null) return Result.INVALID;
                enchants.add(enchant);
            }
            gear.put(entry.slot(), new ProgressionPresetGear(item, entry.enhanceLevel(), List.copyOf(enchants)));
        }

        ProgressionPresetGear mainHand = gear.get("MAIN_HAND");
        if (mainHand == null || gear.containsKey("OFF_HAND")
            && mainHand.model().getEquipment().getHandType() == ItemEquipmentHandType.TWO) {
            return Result.INVALID;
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
        var active = prepareBindings(checkpoint.skills(), SkillKind.ACTIVE, permitted, level);
        var passive = prepareBindings(checkpoint.passives(), SkillKind.PASSIVE, permitted, level);
        if (active == null || passive == null) return Result.INVALID;

        return switch (inventory.applyProgressionPresetEquipment(player, gear, checkpoint.hotbar(),
            checkpoint.inventory(),
            () -> applyProgress(player, classId, classLevels, level, nodes, permitted, active, passive, guides))) {
            case APPLIED -> Result.APPLIED;
            case UNAVAILABLE -> Result.UNAVAILABLE;
            case INVALID -> Result.INVALID;
            case BAG_FULL -> Result.BAG_FULL;
        };
    }

    private void applyProgress(
        AstPlayer player, String classId, Map<String, Integer> classLevels, int level, List<SkillTreeUnlockedNode> nodes,
        Set<String> permitted, List<PreparedSkillBinding> active, List<PreparedSkillBinding> passive,
        List<GuideEntry> guides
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
            updateProgress(player, classId, classLevels, level, nodes, permitted, active, passive);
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
        Set<String> permitted, List<PreparedSkillBinding> active, List<PreparedSkillBinding> passive
    ) {
        UUID accountId = player.getAccount().getUuid();
        player.setAccount(accounts.setPlayerLevelCached(player.getAccount(), level, player.getUser().getUuid())
            .updatedAccount());
        classes.applyProgressionPresetClasses(player, classId, classLevels);
        tree.applyProgressionPresetNodes(player, nodes);
        for (String id : permitted) {
            var definition = skills.registry().getDefinition(id);
            if (definition != null && definition.getKind() == SkillKind.PASSIVE
                && !definition.getPassiveBindRequired() && definition.getRequiredLevel() <= level
                && !learned.ownsSkill(accountId, id)) {
                learned.ensureProgressionPresetSkill(accountId, id, 1, List.of());
            }
        }

        bindings.applyProgressionPresetBindings(accountId,
            resolveBindings(accountId, active, SkillBindPreset.ACTIVE_SLOT_COUNT),
            resolveBindings(accountId, passive, SkillBindPreset.PASSIVE_SLOT_COUNT));
    }

    private @Nullable List<PreparedSkillBinding> prepareBindings(
        List<ProgressionPreset.SkillBinding> entries, SkillKind kind, Set<String> permitted, int playerLevel
    ) {
        List<PreparedSkillBinding> prepared = new ArrayList<>();
        for (var entry : entries) {
            String id = skillId(entry.skill());
            var definition = skills.registry().getDefinition(id);
            int skillLevel = entry.skillLevel();
            if (!permitted.contains(id) || definition == null || definition.getKind() != kind
                || definition.getRequiredLevel() > playerLevel || skillLevel < 1 || skillLevel > definition.getMaxLevel()) {
                return null;
            }
            boolean bindFree = kind == SkillKind.PASSIVE && !definition.getPassiveBindRequired();
            if (bindFree && (skillLevel != 1 || !entry.sigils().isEmpty())) return null;

            int maxSigilSlot = SkillSynthesisMaterialEligibility.sigilSlotCount(skillLevel, definition);
            Set<String> equipGroups = new HashSet<>();
            Set<Integer> sigilSlots = new HashSet<>();
            List<ProgressionPresetSigil> sigils = new ArrayList<>();
            for (var configured : entry.sigils()) {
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
            prepared.add(new PreparedSkillBinding(entry.slot() - 1, id, skillLevel, sigils, bindFree));
        }
        return prepared;
    }

    private List<String> resolveBindings(UUID accountId, List<PreparedSkillBinding> entries, int slotCount) {
        List<String> slots = new ArrayList<>(Collections.nCopies(slotCount, null));
        for (var entry : entries) {
            if (entry.bindFree()) {
                learned.getLearnedSkills(accountId).stream()
                    .filter(skill -> skill.getSkillId().equalsIgnoreCase(entry.skillId()))
                    .min(Comparator.comparing(LearnedSkillInstance::getLearnedSkillId))
                    .ifPresent(skill -> slots.set(entry.slotIndex(), skill.getLearnedSkillId().toString()));
            } else {
                slots.set(entry.slotIndex(),
                    learned.ensureProgressionPresetSkill(accountId, entry.skillId(), entry.skillLevel(), entry.sigils()));
            }
        }
        return slots;
    }

    private record PreparedSkillBinding(int slotIndex, String skillId, int skillLevel,
                                        List<ProgressionPresetSigil> sigils, boolean bindFree) { }

    private static String skillId(String reference) {
        return reference.startsWith("skill:") ? reference.substring("skill:".length()) : reference;
    }

    private static String itemId(String reference) {
        return reference.substring("item:".length());
    }
}
