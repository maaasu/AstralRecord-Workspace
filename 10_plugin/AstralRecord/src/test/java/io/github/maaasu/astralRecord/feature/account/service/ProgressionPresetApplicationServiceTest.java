package io.github.maaasu.astralRecord.feature.account.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountLevelSetResult;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Checkpoint;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Equipment;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.LearnedSkill;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.SkillBinding;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryModel;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService.ProgressionPresetInventoryResult;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.model.SkillKind;
import io.github.maaasu.astralRecord.feature.skill.registry.SkillRegistry;
import io.github.maaasu.astralRecord.feature.skill.repository.LearnedSkillRepository;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillService;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockCondition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.user.model.UserModel;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProgressionPresetApplicationServiceTest {
    @Test
    void learnsPastClassSkillWithoutBindingAndUsesTheSameLearnedIdsForBothTypesOfSlots() {
        var fixture = new Fixture();
        var preset = preset(List.of(new SkillBinding(3, "skill:strike", null)));

        assertEquals(ProgressionPresetApplicationService.Result.APPLIED, fixture.apply(preset));
        Map<String, String> firstIds = fixture.learnedIds();
        assertEquals(3, firstIds.size());
        assertEquals(ProgressionPresetApplicationService.Result.APPLIED, fixture.apply(preset));
        assertEquals(firstIds, fixture.learnedIds());

        verify(fixture.bindings, times(2)).applyProgressionPresetBindings(eq(fixture.accountId),
            argThat(slots -> firstIds.get("strike").equals(slots.get(2))
                && slots.stream().filter(Objects::nonNull).count() == 1),
            argThat(slots -> firstIds.get("ward").equals(slots.get(1))
                && slots.stream().filter(Objects::nonNull).count() == 1));
        verify(fixture.actionRing, times(2)).prepareProgressionPresetSelection(fixture.player, false);
        verify(fixture.guides, times(2)).refreshProgressionPresetGuides(fixture.player, List.of(), fixture.unlockedNodes);
    }

    @Test
    void rejectsBindingTheLearnedSkillOfAPreviousClassBeforeChangingPlayerState() {
        var fixture = new Fixture();
        var preset = preset(List.of(new SkillBinding(1, "skill:basic", null)));

        assertEquals(ProgressionPresetApplicationService.Result.INVALID, fixture.apply(preset));
        assertEquals(Map.of(), fixture.learnedIds());
        assertNull(fixture.learned.snapshotPlayerState(fixture.accountId));
        verify(fixture.inventory, never()).applyProgressionPresetEquipment(any(), anyMap(), anyList(), anyList(), any());
        verify(fixture.guides, never()).refreshProgressionPresetGuides(any(), anyList(), anyList());
    }

    private static ProgressionPreset preset(List<SkillBinding> active) {
        var checkpoint = new Checkpoint(1, 1, List.of(1047), List.of(new Equipment("MAIN_HAND", "item:sword", 0, List.of())),
            List.of(new LearnedSkill("skill:basic", null), new LearnedSkill("skill:strike", null),
                new LearnedSkill("skill:ward", null)),
            active, List.of(new SkillBinding(2, "skill:ward", null)), List.of(), List.of(), List.of());
        return new ProgressionPreset("probe", "Probe", "fighter", "default", List.of(checkpoint));
    }

    private static class Fixture {
        private final UUID accountId = UUID.randomUUID();
        private final AstPlayer player = mock(AstPlayer.class);
        private final Player bukkit = mock(Player.class);
        private final InventoryService inventory = mock(InventoryService.class);
        private final SkillBindPresetService bindings = mock(SkillBindPresetService.class);
        private final GuideService guides = mock(GuideService.class);
        private final List<SkillTreeUnlockedNode> unlockedNodes = List.of(new SkillTreeUnlockedNode("1047", null));
        private final SkillActionRingService actionRing = mock(SkillActionRingService.class);
        private final LearnedSkillService learned = new LearnedSkillService(mock(Plugin.class),
            mock(LearnedSkillRepository.class), inventory);
        private final ProgressionPresetApplicationService service;

        private Fixture() {
            AccountService accounts = mock(AccountService.class);
            PlayerClassService classes = mock(PlayerClassService.class);
            SkillTreeService tree = mock(SkillTreeService.class);
            ItemService items = mock(ItemService.class);
            SkillService skills = mock(SkillService.class);
            SkillRegistry registry = mock(SkillRegistry.class);
            AccountModel account = mock(AccountModel.class);
            UserModel user = mock(UserModel.class);
            ItemModel sword = mock(ItemModel.class);
            InventoryModel loadedInventory = mock(InventoryModel.class);
            SkillDefinition active = definition(SkillKind.ACTIVE);
            SkillDefinition passive = definition(SkillKind.PASSIVE);
            UUID userId = UUID.randomUUID();
            when(player.getAccount()).thenReturn(account);
            when(account.getUuid()).thenReturn(accountId);
            when(account.getMode()).thenReturn(AccountMode.PLAYER);
            when(player.getUser()).thenReturn(user);
            when(user.getUuid()).thenReturn(userId);
            when(player.getBukkit()).thenReturn(bukkit);
            when(bukkit.isOnline()).thenReturn(true);
            when(bukkit.getUniqueId()).thenReturn(userId);
            when(player.captureProgressionPresetRollback()).thenReturn(() -> { });
            when(accounts.captureProgressionPresetRollback(accountId)).thenReturn(() -> { });
            when(tree.captureProgressionPresetRollback(player)).thenReturn(() -> { });
            when(bindings.captureProgressionPresetRollback(accountId)).thenReturn(() -> { });
            when(accounts.setPlayerLevelCached(account, 1, userId))
                .thenReturn(new AccountLevelSetResult(1, 1, 50, account));
            when(tree.isStateReady(player)).thenReturn(true);
            when(tree.prepareProgressionPresetNodes(player, "fighter", 1, Map.of("fighter", 1), List.of(1047)))
                .thenReturn(unlockedNodes);
            when(tree.getNode("1047")).thenReturn(new SkillTreeNodeDefinition(
                "1047", "1047", Material.CAMPFIRE, List.of(), SkillTreePointType.PASSIVE_POINT, 0,
                new SkillTreeUnlockCondition(null, 0), List.of()));
            when(classes.progressionPresetClassLevels("fighter", 1)).thenReturn(Map.of("fighter", 1));
            when(classes.progressionPresetUsableSkills("fighter")).thenReturn(List.of("skill:strike", "skill:ward"));
            when(bindings.hasLoadedPresets(accountId)).thenReturn(true);
            when(inventory.getInventories(accountId)).thenReturn(List.of(loadedInventory));
            when(inventory.executeLocalPlayerMutation(eq(accountId), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
            when(inventory.applyProgressionPresetEquipment(eq(player), anyMap(), anyList(), anyList(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, Runnable.class).run();
                    return ProgressionPresetInventoryResult.APPLIED;
                });
            when(items.findLoadedById("sword")).thenReturn(sword);
            when(sword.getEquipment()).thenReturn(new ItemEquipment(ItemEquipmentSlot.WEAPON, null));
            when(skills.registry()).thenReturn(registry);
            when(registry.getDefinition("basic")).thenReturn(active);
            when(registry.getDefinition("strike")).thenReturn(active);
            when(registry.getDefinition("ward")).thenReturn(passive);
            when(guides.resolveProgressionPresetGuides(List.of())).thenReturn(List.of());
            when(guides.completeProgressionPresetGuides(accountId, List.of())).thenReturn(true);
            learned.applyInitialSkills(accountId, List.of());
            service = new ProgressionPresetApplicationService(accounts, classes, tree, inventory, bindings, items,
                learned, skills, mock(StatusService.class), actionRing, guides);
        }

        private ProgressionPresetApplicationService.Result apply(ProgressionPreset preset) {
            try (var server = mockStatic(Bukkit.class); var cache = mockStatic(AstPlayerCache.class)) {
                server.when(Bukkit::isPrimaryThread).thenReturn(true);
                cache.when(() -> AstPlayerCache.get(bukkit)).thenReturn(player);
                return service.apply(player, preset, preset.atLevel(1), 1);
            }
        }

        private Map<String, String> learnedIds() {
            return learned.getLearnedSkills(accountId).stream().collect(Collectors.toMap(
                LearnedSkillInstance::getSkillId, entry -> entry.getLearnedSkillId().toString()));
        }

        private static SkillDefinition definition(SkillKind kind) {
            var definition = mock(SkillDefinition.class);
            when(definition.getKind()).thenReturn(kind);
            when(definition.getPassiveBindRequired()).thenReturn(true);
            when(definition.getRequiredLevel()).thenReturn(1);
            when(definition.getMaxLevel()).thenReturn(1);
            return definition;
        }
    }
}
