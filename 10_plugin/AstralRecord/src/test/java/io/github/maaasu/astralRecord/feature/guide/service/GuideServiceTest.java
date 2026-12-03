package io.github.maaasu.astralRecord.feature.guide.service;

import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.menu.service.TrashService;
import com.google.gson.JsonObject;
import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.adventurerecord.model.AdventureDungeonRecord;
import io.github.maaasu.astralRecord.feature.adventurerecord.service.AdventureRecordService;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCondition;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideRewards;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStepKey;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideProgressRepository;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.ItemReference;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.OrbService.EquipmentOrbUse;
import io.github.maaasu.astralRecord.feature.mail.repository.MailRepository;
import io.github.maaasu.astralRecord.feature.mail.repository.MailRepository.WelcomeTutorialStatus;
import io.github.maaasu.astralRecord.feature.mail.service.MailService;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateSection;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.skill.model.LearnedSkillInstance;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.feature.skill.repository.LearnedSkillRepository;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockCondition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService.UnlockedNode;
import org.bukkit.entity.Player;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import org.bukkit.Server;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GuideServiceTest {

    /**
     * ガイド進行の読み込みFutureを共有し、正常取得して現世代へ反映した場合だけtrueで完了する。
     */
    @Test
    void loadProgressSharesFutureAndCompletesTrueAfterSuccessfulLoad() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        GuideStepKey completedStep = new GuideStepKey("beginner_onboarding", "open_guide");
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of(completedStep));

        CompletableFuture<Boolean> first = fixture.service.loadProgressAsync(accountId);
        CompletableFuture<Boolean> second = fixture.service.loadProgressAsync(accountId);

        assertSame(first, second);
        assertFalse(first.isDone());
        fixture.asyncTasks.getFirst().run();

        assertTrue(first.join());
        assertTrue(fixture.service.isStepCompleted(accountId, completedStep.guideId(), completedStep.stepId()));
    }

    /**
     * ガイド進行の読み込みに失敗した場合、Futureはfalseで完了してtitle表示可否の成功判定へ進めない。
     */
    @Test
    void loadProgressCompletesFalseAfterRepositoryFailure() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenThrow(new IllegalStateException("progress load failed"));

        CompletableFuture<Boolean> future = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        assertFalse(future.join());
    }

    /**
     * 進行読み込み中に世代を解放した場合、古い結果をキャッシュへ反映せずFutureをfalseで完了する。
     */
    @Test
    void loadProgressCompletesFalseWhenAccountGenerationIsReleased() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        GuideStepKey completedStep = new GuideStepKey("beginner_onboarding", "open_guide");
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of(completedStep));

        CompletableFuture<Boolean> future = fixture.service.loadProgressAsync(accountId);
        fixture.service.releaseProgress(accountId);
        fixture.asyncTasks.getFirst().run();

        assertFalse(future.join());
        assertFalse(fixture.service.isStepCompleted(accountId, completedStep.guideId(), completedStep.stepId()));
    }

    /**
     * ガイド達成はローカルへ即時反映し、logout後もSQL ACKまでは完成状態を保持する。
     */
    @Test
    void completedStepUsesSnapshotSaveAndSurvivesReleaseUntilAcknowledged() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        fixture.service.replaceEntrySnapshot(List.of(new GuideEntry(
            3,
            GuideService.INITIAL_GUIDE_ID,
            "beginner",
            1,
            "Beginner",
            null,
            null,
            List.of(new GuideStep(
                GuideService.INITIAL_GUIDE_OPEN_STEP_ID,
                "Open",
                List.of(),
                new GuideCondition(GuideConditionType.GUIDE_OPENED, null),
                null
            ))
        )));
        AstPlayer player = mock(AstPlayer.class);
        AccountModel account = mock(AccountModel.class);
        when(player.getAccount()).thenReturn(account);
        when(account.getUuid()).thenReturn(accountId);

        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();
        fixture.service.recordConditionSilently(player, GuideConditionType.GUIDE_OPENED, null);

        verify(fixture.inventoryService).queueLocalPlayerSave(accountId);
        PlayerStateSection section = fixture.service.snapshotPlayerState(accountId);
        assertNotNull(section);
        JsonObject payload = section.payload().getAsJsonObject();
        assertTrue(payload.get("isFullSnapshot").getAsBoolean());
        assertTrue(fixture.service.isStepCompleted(
            accountId, GuideService.INITIAL_GUIDE_ID, GuideService.INITIAL_GUIDE_OPEN_STEP_ID));

        fixture.service.releaseProgress(accountId);
        assertNotNull(fixture.service.snapshotPlayerState(accountId));
        section.acknowledge().accept(payload);

        assertNull(fixture.service.snapshotPlayerState(accountId));
        assertFalse(fixture.service.isStepCompleted(
            accountId, GuideService.INITIAL_GUIDE_ID, GuideService.INITIAL_GUIDE_OPEN_STEP_ID));
    }

    @Test
    void progressionPresetAddsOnlyRequestedGuideStepsToTheExistingSave() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        var first = new GuideEntry(3, GuideEntry.FIRST_CHAPTER_ID, "beginner", 1,
            "Tutorial", null, null, tutorialGuide().steps(), new GuideRewards(1500, List.of()));
        var second = secondChapter();
        var third = thirdChapter();
        var empty = new GuideEntry(3, "empty", "beginner", 4, "Empty", null, null, List.of());
        var previous = new GuideStepKey(third.id(), third.steps().getFirst().id());
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, empty));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of(previous));
        var guides = fixture.service.resolveProgressionPresetGuides(List.of(first.id(), second.id()));
        List<AstPlayer> tutorialsFinished = new ArrayList<>();
        List<AstPlayer> rewardChecks = new ArrayList<>();
        fixture.service.setTutorialCompletedListener(tutorialsFinished::add);
        fixture.service.setGuideRewardListener(rewardChecks::add);

        assertEquals(List.of(first, second), guides);
        assertNull(fixture.service.resolveProgressionPresetGuides(List.of(first.id(), "unknown")));
        assertNull(fixture.service.resolveProgressionPresetGuides(List.of(empty.id())));
        assertTrue(fixture.service.completeProgressionPresetGuides(accountId, List.of()));
        assertFalse(fixture.service.completeProgressionPresetGuides(accountId, guides));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        assertTrue(fixture.service.completeProgressionPresetGuides(accountId, guides));
        assertTrue(fixture.service.isGuideCompleted(accountId, first));
        assertTrue(fixture.service.isGuideCompleted(accountId, second));
        assertFalse(fixture.service.isGuideCompleted(accountId, third));
        var expected = new HashSet<>(completedSteps(first, second));
        expected.add(previous);
        assertEquals(expected, savedKeys(fixture, accountId));
        assertFalse(fixture.service.hasPendingChapterCompletion(accountId));
        verifyNoInteractions(fixture.messages, fixture.inventoryService);
        assertTrue(tutorialsFinished.isEmpty());
        assertTrue(rewardChecks.isEmpty());

        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        fixture.service.refreshProgressionPresetGuides(player, guides, List.of());
        assertEquals(List.of(player), tutorialsFinished);
        assertEquals(List.of(player), rewardChecks);

        var saved = fixture.service.snapshotPlayerState(accountId);
        saved.acknowledge().accept(saved.payload());
        assertTrue(fixture.service.completeProgressionPresetGuides(accountId, guides));
        assertNull(fixture.service.snapshotPlayerState(accountId));
        fixture.service.releaseProgress(accountId);
        assertFalse(fixture.service.completeProgressionPresetGuides(accountId, guides));
    }

    @Test
    void progressionPresetReconcilesAvailableSkillsAndEquipmentForUnlockedChapters() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        String skillId = "adventurer_astral_edge";
        UUID skillInstanceId = UUID.randomUUID();
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third));
        fixture.loadSecondChapterSkillState(accountId, skillId, skillInstanceId,
            List.of(skillPreset(accountId, 1, 0, skillInstanceId.toString())));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        when(fixture.itemService.hasLoadedEnhancedEquipment(accountId, "20a00001", 1)).thenReturn(true);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        assertTrue(fixture.service.completeProgressionPresetGuides(accountId, List.of(first)));
        fixture.service.refreshProgressionPresetGuides(player, List.of(first), List.of());

        assertTrue(fixture.service.isStepCompleted(accountId, second.id(), "learn_astral_edge"));
        assertTrue(fixture.service.isStepCompleted(accountId, second.id(), "bind_astral_edge"));
        assertFalse(fixture.service.isThirdChapterUnlocked(accountId));
        assertEquals(0, fixture.service.completedStepCount(accountId, third));

        assertTrue(fixture.service.completeProgressionPresetGuides(accountId, List.of(first, second)));
        fixture.service.refreshProgressionPresetGuides(player, List.of(first, second), List.of());

        assertTrue(fixture.service.isThirdChapterUnlocked(accountId));
        assertEquals("defeat_moss_shell", fixture.service.nextIncompleteStep(accountId, third).id());
        verifyNoInteractions(fixture.messages);
    }

    /** 第3章クリアプリセットのローカル確定直後は、保存待ちでも第4章の全手順を補います。 */
    @Test
    void thirdChapterPresetReconcilesFourthChapterBeforeSkillTreeSaveAcknowledgement() {
        var fixture = new Fixture();
        var account = UUID.randomUUID();
        var player = fixture.player(account);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth));
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(completedSteps(first, second));
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();
        var tree = mock(SkillTreeService.class);
        fixture.service.setSkillTreeService(tree);
        var nodes = List.of(new SkillTreeUnlockedNode("1047", null), new SkillTreeUnlockedNode("paid_pp", null),
            new SkillTreeUnlockedNode("paid_cp", "adventurer"));
        when(tree.committedUnlockedNodes(player)).thenReturn(List.of());
        when(tree.resolveUnlockedNodes(nodes)).thenReturn(List.of(
            new UnlockedNode(skillTreeNode("1047", SkillTreePointType.PASSIVE_POINT, 0, null), null),
            new UnlockedNode(skillTreeNode("paid_pp", SkillTreePointType.PASSIVE_POINT, 1, null), null),
            new UnlockedNode(skillTreeNode("paid_cp", SkillTreePointType.CLASS_POINT, 1, null), "adventurer")
        ));
        UUID meditation = UUID.randomUUID();
        fixture.loadSecondChapterSkillState(account, "adventurer_meditation", meditation, List.of(
            new SkillBindPreset(null, account, 1, List.of(), List.of(meditation.toString()), true, true, 0)
        ));
        assertTrue(fixture.service.completeProgressionPresetGuides(account, List.of(third)));

        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        assertEquals(1, fixture.service.completedStepCount(account, fourth));
        fixture.service.refreshProgressionPresetGuides(player, List.of(third), nodes);

        assertTrue(fixture.service.isGuideCompleted(account, fourth));
        assertTrue(savedKeys(fixture, account).containsAll(completedSteps(fourth)));
        verifyNoInteractions(fixture.messages);
    }

    /**
     * 初回破損の記録はロード前の同時イベントでも一度だけ通知し、アカウント保存後の再ログインでも繰り返さない。
     */
    @Test
    void firstBreakIsPersistedOnceAcrossPendingEventsAndRelogin() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        GuideStepKey brokenKey = new GuideStepKey("first_equipment_repair", "notice_broken_equipment");
        fixture.service.replaceEntrySnapshot(List.of(repairGuide()));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());

        fixture.service.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, "weapon");
        fixture.service.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, "helmet");
        fixture.asyncTasks.getFirst().run();
        when(player.getBukkit().isOnline()).thenReturn(true);
        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.get(player.getBukkit())).thenReturn(player);
            fixture.syncTasks.getFirst().run();
        }

        assertTrue(fixture.service.isStepCompleted(accountId, brokenKey.guideId(), brokenKey.stepId()));
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5180, "Broken");
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5186, "Use Sindri");
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
        PlayerStateSection snapshot = fixture.service.snapshotPlayerState(accountId);
        assertNotNull(snapshot);
        assertTrue(snapshot.payload().getAsJsonObject().getAsJsonArray("completedStepKeys").toString()
            .contains("notice_broken_equipment"));

        fixture.service.releaseProgress(accountId);
        snapshot.acknowledge().accept(snapshot.payload());
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of(brokenKey));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.get(1).run();
        fixture.service.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, "boots");
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5180, "Broken");
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
    }

    /**
     * ロード待ち破損→即ログアウト後も、次回ログインの保存済み耐久 0 から補完し、二重通知しない。
     */
    @Test
    void brokenEquipmentIsRecoveredAfterLogoutDuringProgressLoad() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        GuideStepKey brokenKey = new GuideStepKey("first_equipment_repair", "notice_broken_equipment");
        fixture.service.replaceEntrySnapshot(List.of(repairGuide()));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        when(fixture.itemService.hasLoadedBrokenEquipment(accountId)).thenReturn(true);

        fixture.service.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, "weapon");
        fixture.service.releaseProgress(accountId);
        fixture.asyncTasks.getFirst().run();
        assertFalse(fixture.service.isStepCompleted(accountId, brokenKey.guideId(), brokenKey.stepId()));

        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.get(1).run();
        fixture.service.reconcileLoadedAccount(player, false);
        assertTrue(fixture.service.isStepCompleted(accountId, brokenKey.guideId(), brokenKey.stepId()));
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5186, "Use Sindri");
        PlayerStateSection snapshot = fixture.service.snapshotPlayerState(accountId);
        assertNotNull(snapshot);
        fixture.service.releaseProgress(accountId);
        snapshot.acknowledge().accept(snapshot.payload());

        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of(brokenKey));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.get(2).run();
        fixture.service.reconcileLoadedAccount(player, false);
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5180, "Broken");
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
    }

    /**
     * 通常ログインで読み込んだ孵化済みペットはガイドへ補完し、魔法の卵だけは対象にしない。
     */
    @Test
    void loadedHatchedPetIsReconciledOnce() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        fixture.service.replaceEntrySnapshot(List.of(
            guide("first_pet_hatching", "Pets", "Hatch", GuideConditionType.PET_HATCHED, 1)
        ));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.reconcileLoadedAccount(player, false);
        assertFalse(fixture.service.isStepCompleted(accountId, "first_pet_hatching", "step"));
        fixture.service.reconcileLoadedAccount(player, true);
        fixture.service.reconcileLoadedAccount(player, true);
        assertTrue(fixture.service.isStepCompleted(accountId, "first_pet_hatching", "step"));
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
    }

    /**
     * 破損前の部分修理は修理手順にならず、初回破損後にシンドリ操作を案内する。
     */
    @Test
    void sindriUseBeforeFirstBreakDoesNotCompleteRepairStep() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        fixture.service.replaceEntrySnapshot(List.of(repairGuide()));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.ORB_USED, "40a00011");
        assertFalse(fixture.service.isStepCompleted(accountId, "first_equipment_repair", "repair_with_sindri"));
        fixture.service.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, "weapon");
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        verify(fixture.messages).send(player, PlayerMsgId.P_5186, "Use Sindri");
        verify(fixture.messages, never()).send(eq(player), eq(PlayerMsgId.P_5187), any());

        fixture.service.recordCondition(player, GuideConditionType.ORB_USED, "40a00011");
        assertTrue(fixture.service.areAllGuidesCompleted(accountId));
        verify(fixture.inventoryService, times(2)).queueLocalPlayerSave(accountId);
    }

    /**
     * クリア直後は次の未完了ガイドを示し、全完了後は後日追加されたガイドだけを未完了として扱う。
     */
    @Test
    void completionShowsNextGuideAndLaterGuideAdditionReopensProgress() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        GuideEntry first = guide("first", "First", "Start", GuideConditionType.SHOP_PURCHASED, 1);
        GuideEntry second = guide("second", "Second", "Next action", GuideConditionType.QUEST_ACCEPTED, 2);
        GuideEntry later = guide("later", "Later", "Later action", GuideConditionType.QUEST_COMPLETED, 3);
        fixture.service.replaceEntrySnapshot(List.of(first, second));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, null);
        verify(fixture.messages).send(player, PlayerMsgId.P_5185, "Second");
        verify(fixture.messages).send(player, PlayerMsgId.P_5186, "Next action");
        fixture.service.recordCondition(player, GuideConditionType.QUEST_ACCEPTED, null);
        assertTrue(fixture.service.areAllGuidesCompleted(accountId));
        assertFalse(fixture.service.hasIncompleteGuide(accountId));
        fixture.service.recordCondition(player, GuideConditionType.QUEST_ACCEPTED, null);
        verify(fixture.messages, times(1)).send(player, PlayerMsgId.P_5181, "Second");

        fixture.service.replaceEntrySnapshot(List.of(first, second, later));
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        assertTrue(fixture.service.hasIncompleteGuide(accountId));
        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, null);
        assertTrue(fixture.service.areAllGuidesCompleted(accountId));
    }

    /**
     * 未ロードやガイドなしを全達成と誤認せず、未破損の修理ガイドを自動の次案内にしない。
     */
    @Test
    void unloadedAndEmptyMasterAreNotAllCompletedAndRepairStartsOnlyOnBreak() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        assertFalse(fixture.service.isProgressLoaded(accountId));
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();
        assertTrue(fixture.service.isProgressLoaded(accountId));
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        assertFalse(fixture.service.hasIncompleteGuide(accountId));

        fixture.service.replaceEntrySnapshot(List.of(
            guide("starter", "Starter", "Start", GuideConditionType.SHOP_PURCHASED, 1), repairGuide()
        ));
        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, null);
        verify(fixture.messages, never()).send(eq(player),
            eq(PlayerMsgId.P_5185), any());
        assertTrue(fixture.service.hasIncompleteGuide(accountId));
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
    }

    /**
     * 全完了・空マスター・通知OFFでは定期通知を止め、未完了進行と通知ONが揃うと次手順を1件案内する。
     */
    @Test
    void reminderStopsAtCompletionAndResumesForAddedGuide() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        Player bukkit = player.getBukkit();
        UUID userId = UUID.randomUUID();
        when(bukkit.getUniqueId()).thenReturn(userId);
        PlayerSettingService settings = mock(PlayerSettingService.class);
        when(settings.isGuideReminderEnabled(userId)).thenReturn(true);
        GuideReminderTask reminder = new GuideReminderTask(fixture.messages, fixture.service, settings);
        GuideEntry first = guide("first", "First", "Start", GuideConditionType.SHOP_PURCHASED, 1);
        GuideEntry later = guide("later", "Later", "Later action", GuideConditionType.QUEST_COMPLETED, 2);
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());

        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(AstPlayerCache::getAll).thenReturn(List.of(player));
            reminder.sendReminder();
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.getFirst().run();
            reminder.sendReminder();
            fixture.service.replaceEntrySnapshot(List.of(first));
            reminder.sendReminder();
            fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, null);
            reminder.sendReminder();
            fixture.service.replaceEntrySnapshot(List.of(first, later));
            reminder.sendReminder();
            when(settings.isGuideReminderEnabled(userId)).thenReturn(false);
            reminder.sendReminder();
            when(settings.isGuideReminderEnabled(userId)).thenReturn(true);
            reminder.sendReminder();
        }
        verify(fixture.messages, times(3)).sendClickable(bukkit, PlayerMsgId.P_5600, "/guide");
        verify(fixture.messages).send(player, PlayerMsgId.P_5186, "Start");
        verify(fixture.messages, times(2)).send(player, PlayerMsgId.P_5186, "Later action");
    }

    /**
     * ロード後に予約した旧セッションのイベントは再ログイン先へ適用せず、現セッションの破損補完だけが案内する。
     */
    @Test
    void pendingReplayAfterReloginDoesNotConsumeNewSessionBreakNotice() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer previous = fixture.player(accountId);
        AstPlayer current = fixture.player(accountId);
        fixture.service.replaceEntrySnapshot(List.of(repairGuide()));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        when(fixture.itemService.hasLoadedBrokenEquipment(accountId)).thenReturn(true);
        when(previous.getBukkit().isOnline()).thenReturn(true);
        when(current.getBukkit().isOnline()).thenReturn(true);
        fixture.service.recordCondition(previous, GuideConditionType.EQUIPMENT_BROKEN, "weapon");
        fixture.asyncTasks.getFirst().run();
        fixture.service.releaseProgress(accountId);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.get(1).run();
        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.get(previous.getBukkit())).thenReturn(current);
            fixture.syncTasks.getFirst().run();
        }
        assertFalse(fixture.service.isStepCompleted(accountId, "first_equipment_repair", "notice_broken_equipment"));
        verify(fixture.inventoryService, never()).queueLocalPlayerSave(accountId);
        fixture.service.reconcileLoadedAccount(current, false);
        verify(fixture.messages, never()).send(eq(previous), eq(PlayerMsgId.P_5186), any());
        verify(fixture.messages, times(1)).send(current, PlayerMsgId.P_5186, "Use Sindri");
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
    }

    /** 旧最終手順を達成済みでも、旧手順が一つでも欠けていれば新設手順を補完しません。 */
    @Test
    void incompleteLegacyProgressKeepsOnlyEarnedTutorialSteps() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        Set<GuideStepKey> legacy = legacyTutorialProgress();
        legacy.remove(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, "buy_starter_armor_chest"));
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(legacy);

        assertNull(fixture.service.tutorialStep(accountId));
        CompletableFuture<Boolean> loaded = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        assertTrue(loaded.join());
        assertEquals("open_menu", fixture.service.tutorialStep(accountId));
        assertTrue(fixture.service.isStepCompleted(accountId, GuideService.INITIAL_GUIDE_ID, "defeat_grassboar"));
        assertFalse(fixture.service.isStepCompleted(accountId, GuideService.INITIAL_GUIDE_ID, "equip_starter_weapon"));
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        assertNull(fixture.service.snapshotPlayerState(accountId));
        verify(fixture.inventoryService, never()).queueLocalPlayerSave(accountId);
    }

    /** 完了済みの旧進行は公開時に補完済みで、ロード成功後に通常の保存へ一度だけ渡します。 */
    @Test
    void completedLegacyProgressMigratesBeforePublicationAndSavesAfterLoadCompletion() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        List<AstPlayer> notifications = new ArrayList<>();
        fixture.service.setTutorialCompletedListener(notifications::add);
        fixture.service.replaceEntrySnapshot(List.of(legacyTutorialGuide()));
        Set<GuideStepKey> legacy = legacyTutorialProgress();
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(legacy);

        CompletableFuture<Boolean> loaded = fixture.service.loadProgressAsync(accountId);
        CompletableFuture<Void> atLoadCompletion = loaded.thenAccept(success -> {
            assertTrue(success);
            assertNull(fixture.service.tutorialStep(accountId));
            assertTrue(fixture.service.areAllGuidesCompleted(accountId));
            assertNull(fixture.service.snapshotPlayerState(accountId));
            verify(fixture.inventoryService, never()).queueLocalPlayerSave(accountId);
        });

        fixture.asyncTasks.getFirst().run();
        assertFalse(loaded.isDone());
        assertFalse(fixture.service.isProgressLoaded(accountId));
        fixture.syncTasks.getFirst().run();
        atLoadCompletion.join();
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        assertNull(fixture.service.tutorialStep(accountId));
        assertTrue(fixture.service.areAllGuidesCompleted(accountId));

        PlayerStateSection snapshot = fixture.service.snapshotPlayerState(accountId);
        assertNotNull(snapshot);
        JsonObject payload = snapshot.payload().getAsJsonObject();
        assertEquals(1L, payload.get("clientRevision").getAsLong());
        assertEquals(23, payload.getAsJsonArray("completedStepKeys").size());
        fixture.service.releaseProgress(accountId);
        snapshot.acknowledge().accept(payload);

        legacy.add(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, "open_menu"));
        legacy.add(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, "equip_starter_weapon"));
        CompletableFuture<Boolean> reloaded = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.get(1).run();
        assertTrue(reloaded.join());
        fixture.service.recordTutorialMenuOpened(player);

        assertNull(fixture.service.tutorialStep(accountId));
        assertNull(fixture.service.snapshotPlayerState(accountId));
        assertTrue(notifications.isEmpty());
        verify(fixture.inventoryService, times(1)).queueLocalPlayerSave(accountId);
    }

    @Test
    void retryAfterInitialProgressLoadFailureDeliversPreviouslyCompletedChapter() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        GuideEntry guide = new GuideEntry(3, GuideEntry.SECOND_CHAPTER_ID, "beginner", 2, "Second", null, null,
            List.of(tutorialStep("report", GuideConditionType.QUEST_COMPLETED, "quest")),
            new GuideRewards(100, List.of()));
        fixture.service.replaceEntrySnapshot(List.of(guide));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenThrow(new IllegalStateException("progress load failed"))
            .thenReturn(Set.of(new GuideStepKey(guide.id(), "report")));
        List<AstPlayer> rewardChecks = new ArrayList<>();
        fixture.service.setGuideRewardListener(rewardChecks::add);

        var initial = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.removeFirst().run();
        assertFalse(initial.join());
        assertTrue(fixture.syncTasks.isEmpty());
        assertTrue(rewardChecks.isEmpty());

        var retried = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.removeFirst().run();
        assertTrue(retried.join());
        assertTrue(rewardChecks.isEmpty());
        when(player.getBukkit().isOnline()).thenReturn(true);
        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(player);
            fixture.syncTasks.removeFirst().run();
        }

        assertTrue(fixture.service.isGuideCompleted(accountId, guide));
        fixture.service.reconcileLoadedAccount(player, false);
        assertTrue(fixture.service.loadProgressAsync(accountId).join());
        assertTrue(fixture.syncTasks.isEmpty());
        assertEquals(List.of(player), rewardChecks);
    }

    /** 次章の進行にかかわらず、第1章の完了と報酬確認を一度だけ通知します。 */
    @Test
    void firstChapterRewardRemainsAvailableWhileTheSecondChapterIsIncomplete() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        ItemModel weapon = mock(ItemModel.class);
        when(weapon.getId()).thenReturn("20a00002", "20a00001");
        when(fixture.inventoryService.getOwnedItemModelAtBukkitSlot(player, 8)).thenReturn(weapon);
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(Set.of());
        List<AstPlayer> tutorialCompletions = new ArrayList<>();
        List<AstPlayer> rewardCompletions = new ArrayList<>();
        fixture.service.setTutorialCompletedListener(tutorialCompletions::add);
        fixture.service.setGuideRewardListener(rewardCompletions::add);
        var secondChapter = new GuideEntry(3, GuideEntry.SECOND_CHAPTER_ID, "beginner", 2, "Second", null, null,
            List.of(tutorialStep("accept", GuideConditionType.QUEST_ACCEPTED, "quest"),
                tutorialStep("report", GuideConditionType.QUEST_COMPLETED, "quest")));
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide(), secondChapter));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        assertEquals(0, fixture.service.tutorialCompletedStepCount(accountId));
        assertFalse(fixture.service.isFirstChapterCompleted(accountId));
        fixture.service.recordCondition(player, GuideConditionType.QUEST_ACCEPTED, "quest");
        assertTrue(fixture.service.isStepCompleted(accountId, secondChapter.id(), "accept"));
        verifyNoInteractions(fixture.messages);
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, GuideService.NIGHTBONE_MOB_ID);
        assertEquals(1, fixture.service.tutorialCompletedStepCount(accountId));
        assertEquals("open_menu", fixture.service.tutorialStep(accountId));
        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, "nox_weapon");
        when(player.getAccount().getMode()).thenReturn(AccountMode.ADMIN);
        fixture.service.recordTutorialHeldWeapon(player, 8);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        fixture.service.recordTutorialHeldWeapon(player, -1);
        fixture.service.recordTutorialHeldWeapon(player, 9);
        fixture.service.recordTutorialHeldWeapon(player, 8);
        assertFalse(fixture.service.isStepCompleted(accountId, GuideService.INITIAL_GUIDE_ID, "equip_starter_weapon"));
        fixture.service.recordTutorialHeldWeapon(player, 8);
        assertTrue(fixture.service.isStepCompleted(accountId, GuideService.INITIAL_GUIDE_ID, "equip_starter_weapon"));
        fixture.service.recordTutorialHeldWeapon(player, 8);
        verify(fixture.inventoryService, times(2)).getOwnedItemModelAtBukkitSlot(
            eq(player), anyInt());
        fixture.service.recordCondition(player, GuideConditionType.BUNDLE_OPENED, "50a00001");
        fixture.service.recordCondition(player, GuideConditionType.MAIL_RECEIVED, "welcome_mail");

        assertEquals("open_menu", fixture.service.tutorialStep(accountId));
        assertTrue(tutorialCompletions.isEmpty());
        assertTrue(rewardCompletions.isEmpty());

        fixture.service.recordTutorialMenuOpened(player);
        fixture.service.recordTutorialMenuOpened(player);
        assertNull(fixture.service.tutorialStep(accountId));
        assertEquals(6, fixture.service.tutorialCompletedStepCount(accountId));
        assertEquals(List.of(player), tutorialCompletions);
        assertFalse(fixture.service.areAllGuidesCompleted(accountId));
        assertTrue(fixture.service.isFirstChapterCompleted(accountId));
        assertEquals(List.of(player), rewardCompletions);
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5188, "/guide", "Second", "report");

        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        assertTrue(fixture.service.areAllGuidesCompleted(accountId));
        assertEquals(List.of(player), rewardCompletions);
        assertEquals(List.of(player), tutorialCompletions);
    }

    /** ロード待ちの発動は達成にせず、討伐依頼の報告は保持します。 */
    @Test
    void queuedCastsDoNotCompleteTheChapterButQueuedReportsAreKept() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        String skillId = "adventurer_astral_edge";
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        Set<GuideStepKey> saved = completedSteps(first);
        saved.add(new GuideStepKey(second.id(), "learn_astral_edge"));
        saved.add(new GuideStepKey(second.id(), "bind_astral_edge"));
        fixture.service.replaceEntrySnapshot(List.of(first, second, third));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        when(player.getBukkit().isOnline()).thenReturn(true);

        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, GuideService.NIGHTBONE_QUEST_ID);
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        fixture.asyncTasks.getFirst().run();

        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.get(player.getBukkit())).thenReturn(player);
            fixture.syncTasks.getFirst().run();
        }

        assertTrue(fixture.service.isStepCompleted(accountId, second.id(), "accept_hunt_quest"));
        assertTrue(fixture.service.isStepCompleted(accountId, second.id(), "report_hunt_quest"));
        assertFalse(fixture.service.isStepCompleted(accountId, second.id(), "cast_astral_edge"));
        assertFalse(fixture.service.isThirdChapterUnlocked(accountId));
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        assertTrue(fixture.service.isStepCompleted(accountId, second.id(), "cast_astral_edge"));
        assertTrue(fixture.service.isThirdChapterUnlocked(accountId));
    }

    /** 第3章は第2章完了で解放し、既に所有する強化済み武器を一度だけ補完します。 */
    @Test
    void thirdChapterUnlockReconcilesExistingEnhancedWeaponBeforeAnnouncing() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        String skillId = "adventurer_astral_edge";
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        Set<GuideStepKey> saved = completedSteps(first, second);
        saved.remove(new GuideStepKey(second.id(), "cast_astral_edge"));
        fixture.service.replaceEntrySnapshot(List.of(first, second, third));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        when(fixture.itemService.hasLoadedEnhancedEquipment(accountId, "20a00001", 1)).thenReturn(true);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.reconcileThirdChapterEquipmentProgress(player);
        assertFalse(fixture.service.isThirdChapterUnlocked(accountId));
        assertEquals(0, fixture.service.completedStepCount(accountId, third));

        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        assertTrue(fixture.service.isThirdChapterUnlocked(accountId));
        assertTrue(fixture.service.isStepCompleted(accountId, third.id(), "enhance_simple_weapon"));
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5190,
            "/guide", "Third", "defeat_moss_shell");
        fixture.service.reconcileThirdChapterEquipmentProgress(player);
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        verify(fixture.itemService, times(1)).hasLoadedEnhancedEquipment(accountId, "20a00001", 1);
        verify(fixture.messages, times(1)).sendClickable(player.getBukkit(), PlayerMsgId.P_5190,
            "/guide", "Third", "defeat_moss_shell");
    }

    /** 第3章の達成は対象装備と加工の結果を区別し、達成順には依存しません。 */
    @Test
    void thirdChapterCountsOnlyQualifyingEquipmentOperationsAndMobDefeat() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        fixture.service.replaceEntrySnapshot(List.of(second, third));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(completedSteps(second));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.ORB_USED, "40a00003");
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00003", "other", ItemEquipmentSlot.WEAPON, 1, 0));
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00003", "20a00001", ItemEquipmentSlot.WEAPON, null, 0));
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00011", "armor", ItemEquipmentSlot.HEAD, null, 10));
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00011", "shield", ItemEquipmentSlot.SUBWEAPON, null, 10));
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00011", "20a00001", ItemEquipmentSlot.WEAPON, null, 0));
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_grassboar", 2);
        assertEquals(0, fixture.service.completedStepCount(accountId, third));

        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00011", "20a00001", ItemEquipmentSlot.WEAPON, null, 10));
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell", 1);
        fixture.service.recordEquipmentOrbUse(player, new EquipmentOrbUse("40a00003", "20a00001", ItemEquipmentSlot.WEAPON, 1, 0));
        assertTrue(fixture.service.isGuideCompleted(accountId, third));
        verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Third");
    }

    /** 第3章完了時に既解放ノードを補い、未達成の次の手順を案内します。 */
    @Test
    void fourthChapterUnlocksAndReconcilesExistingNodesWhenThirdChapterFinishes() {
        var fixture = new Fixture();
        var account = UUID.randomUUID();
        var player = fixture.player(account);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        when(fixture.guideRepository.findAll()).thenReturn(List.of(fourth, third, first, second));
        assertEquals(4, fixture.service.loadAll());
        assertEquals(List.of(first, second, third, fourth), fixture.service.getAll());
        assertEquals(List.of(third, fourth), fixture.service.resolveProgressionPresetGuides(List.of(third.id(), fourth.id())));
        var saved = completedSteps(first, second, third);
        saved.remove(new GuideStepKey(third.id(), "defeat_moss_shell"));
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(saved);
        var tree = mock(SkillTreeService.class);
        fixture.service.setSkillTreeService(tree);
        when(tree.committedUnlockedNodes(player)).thenReturn(List.of(
            new UnlockedNode(skillTreeNode("1047", SkillTreePointType.PASSIVE_POINT, 0, null), null),
            new UnlockedNode(skillTreeNode("paid_pp", SkillTreePointType.PASSIVE_POINT, 1, null), null),
            new UnlockedNode(skillTreeNode("shared_cp", SkillTreePointType.CLASS_POINT, 1, null), "knight")
        ));
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordSkillTreeNodeUnlock(player,
            new UnlockedNode(skillTreeNode("1047", SkillTreePointType.PASSIVE_POINT, 0, null), null));
        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        assertFalse(fixture.service.isFourthChapterUnlocked(account));
        assertEquals(0, fixture.service.completedStepCount(account, fourth));

        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell", 1);

        assertTrue(fixture.service.isFourthChapterUnlocked(account));
        assertEquals(2, fixture.service.completedStepCount(account, fourth));
        assertEquals("unlock_adventurer_cp_node", fixture.service.nextIncompleteStep(account, fourth).id());
        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell", 1);
        verify(fixture.messages, times(1)).sendClickable(player.getBukkit(), PlayerMsgId.P_5179,
            "/guide", "Fourth", "unlock_adventurer_cp_node");
        assertTrue(savedKeys(fixture, account).containsAll(Set.of(
            new GuideStepKey(fourth.id(), "unlock_meditation_node"), new GuideStepKey(fourth.id(), "unlock_pp_node")
        )));
    }

    /** ノード条件と、習得済み個体を使う選択中プリセットのパッシブ枠をそれぞれ照合します。 */
    @Test
    void fourthChapterCountsOnlyPaidNodesAndMeditationInTheSelectedPassivePreset() {
        var fixture = new Fixture();
        var account = UUID.randomUUID();
        var player = fixture.player(account);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth));
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(completedSteps(first, second, third));
        var central = new UnlockedNode(skillTreeNode("1047", SkillTreePointType.PASSIVE_POINT, 0, null), null);
        var freeCp = new UnlockedNode(skillTreeNode("free_cp", SkillTreePointType.CLASS_POINT, 0, "adventurer"), "adventurer");
        var sharedCp = skillTreeNode("shared_cp", SkillTreePointType.CLASS_POINT, 1, null);
        var meditation = UUID.randomUUID();
        var presets = fixture.loadSecondChapterSkillState(account, "adventurer_meditation", meditation, List.of(
            skillPreset(account, 1, 0, meditation.toString()),
            new SkillBindPreset(null, account, 2, List.of(), List.of(meditation.toString()), true, true, 0),
            new SkillBindPreset(null, account, 3, List.of(), List.of(UUID.randomUUID().toString()), true, true, 0)
        ));
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();
        assertTrue(fixture.service.isFourthChapterUnlocked(account));

        fixture.service.recordCondition(player, GuideConditionType.SKILLTREE_PP_NODE_UNLOCKED, "1047");
        for (UnlockedNode invalid : List.of(freeCp, new UnlockedNode(sharedCp, "knight"), new UnlockedNode(sharedCp, null))) {
            fixture.service.recordSkillTreeNodeUnlock(player, invalid);
        }
        fixture.service.recordCondition(player, GuideConditionType.SKILL_BOUND, "adventurer_meditation");
        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        when(presets.selectedPresetIndex(account)).thenReturn(3);
        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        assertEquals(0, fixture.service.completedStepCount(account, fourth));

        fixture.service.recordSkillTreeNodeUnlock(player, central);
        assertEquals(1, fixture.service.completedStepCount(account, fourth));
        fixture.service.recordSkillTreeNodeUnlock(player,
            new UnlockedNode(skillTreeNode("paid_pp", SkillTreePointType.PASSIVE_POINT, 1, null), null));
        fixture.service.recordSkillTreeNodeUnlock(player, new UnlockedNode(sharedCp, "adventurer"));
        assertEquals(3, fixture.service.completedStepCount(account, fourth));
        when(presets.selectedPresetIndex(account)).thenReturn(2);
        when(presets.hasLoadedPresets(account)).thenReturn(false);
        fixture.service.reconcileLoadedAccount(player, false);
        assertEquals(3, fixture.service.completedStepCount(account, fourth));

        when(presets.hasLoadedPresets(account)).thenReturn(true);
        fixture.service.reconcileLoadedAccount(player, false);
        assertTrue(fixture.service.isGuideCompleted(account, fourth));
        when(presets.selectedPresetIndex(account)).thenReturn(1);
        fixture.service.reconcileFourthChapterSkillProgress(player, false);
        assertTrue(fixture.service.isGuideCompleted(account, fourth));
    }

    /** 全条件が既に揃っていれば第3章の後に第4章の完了だけを通知します。 */
    @Test
    void notifiesInstantFourthChapterCompletionOnce() {
        verifyInstantFourthChapterCompletion(true);
    }

    @Test
    void suppressesInstantFourthChapterNotificationWhenGuideDisplayIsOff() {
        verifyInstantFourthChapterCompletion(false);
    }

    private void verifyInstantFourthChapterCompletion(boolean showGuide) {
        var fixture = new Fixture();
        var account = UUID.randomUUID();
        var player = fixture.player(account);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth));
        var saved = completedSteps(first, second, third);
        saved.remove(new GuideStepKey(third.id(), "defeat_moss_shell"));
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(saved);
        var tree = mock(SkillTreeService.class);
        fixture.service.setSkillTreeService(tree);
        when(tree.committedUnlockedNodes(player)).thenReturn(List.of(
            new UnlockedNode(skillTreeNode("1047", SkillTreePointType.PASSIVE_POINT, 0, null), null),
            new UnlockedNode(skillTreeNode("paid_pp", SkillTreePointType.PASSIVE_POINT, 1, null), null),
            new UnlockedNode(skillTreeNode("shared_cp", SkillTreePointType.CLASS_POINT, 1, null), "adventurer")
        ));
        UUID meditation = UUID.randomUUID();
        fixture.loadSecondChapterSkillState(account, "adventurer_meditation", meditation, List.of(
            new SkillBindPreset(null, account, 1, List.of(), List.of(meditation.toString()), true, true, 0)
        ));
        List<AstPlayer> completedSounds = new ArrayList<>();
        fixture.service.setSoundPlayers(ignored -> { }, completedSounds::add);
        fixture.service.setGuideDisplayPolicy(ignored -> showGuide, ignored -> false);
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell", 1);
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell", 1);
        fixture.service.reconcileFourthChapterSkillProgress(player, false);

        assertTrue(fixture.service.isGuideCompleted(account, fourth));
        if (showGuide) {
            var order = inOrder(fixture.messages);
            order.verify(fixture.messages).send(player, PlayerMsgId.P_5180, "defeat_moss_shell");
            order.verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Third");
            order.verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Fourth");
            order.verifyNoMoreInteractions();
            assertEquals(List.of(player, player), completedSounds);
        } else {
            verifyNoInteractions(fixture.messages);
            assertTrue(completedSounds.isEmpty());
        }
    }

    /** 初回の解放で既に習得・登録済みの手順を補い、片方の報告で章を完了します。 */
    @Test
    void unlockingChapterReconcilesSkillsAndOneReportCompletesTheChapter() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        String skillId = "adventurer_astral_edge";
        UUID skillInstanceId = UUID.randomUUID();
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third));
        fixture.loadSecondChapterSkillState(accountId, skillId, skillInstanceId,
            List.of(skillPreset(accountId, 1, 0, skillInstanceId.toString())));
        Set<GuideStepKey> saved = completedSteps(first);
        saved.remove(new GuideStepKey(first.id(), "open_menu"));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();
        fixture.service.recordCondition(player, GuideConditionType.QUEST_ACCEPTED, GuideService.GRASSBOAR_QUEST_ID);
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        assertEquals(1, fixture.service.completedStepCount(accountId, second));

        fixture.service.recordTutorialMenuOpened(player);
        assertEquals(3, fixture.service.completedStepCount(accountId, second));
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5188,
            "/guide", "Second", "cast_astral_edge");
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "unrelated_quest");
        assertFalse(fixture.service.isThirdChapterUnlocked(accountId));
        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, GuideService.GRASSBOAR_QUEST_ID);
        assertTrue(fixture.service.isGuideCompleted(accountId, second));
        assertTrue(fixture.service.isThirdChapterUnlocked(accountId));
    }

    /** 旧章を終えたプレイヤーは片方の報告記録で移行でき、既存の武器手順も保持します。 */
    @Test
    void legacyQuestAndSkillKeysMigrateWithoutLosingWeaponProgress() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third));
        Set<GuideStepKey> legacy = completedSteps(first);
        legacy.add(new GuideStepKey(second.id(), "report_nightbone_quest"));
        legacy.add(new GuideStepKey("beginner_astral_edge", "learn_astral_edge"));
        legacy.add(new GuideStepKey("beginner_astral_edge", "bind_astral_edge"));
        legacy.add(new GuideStepKey("beginner_astral_edge", "cast_astral_edge"));
        legacy.add(new GuideStepKey(third.id(), "enhance_simple_weapon"));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(legacy);

        var loaded = fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();
        assertFalse(loaded.isDone());
        fixture.syncTasks.getFirst().run();

        assertTrue(loaded.join());
        assertTrue(fixture.service.isGuideCompleted(accountId, second));
        assertTrue(fixture.service.isThirdChapterUnlocked(accountId));
        assertEquals("defeat_moss_shell", fixture.service.nextIncompleteStep(accountId, third).id());
        Set<GuideStepKey> saved = savedKeys(fixture, accountId);
        assertTrue(saved.containsAll(legacy));
        assertTrue(saved.containsAll(completedSteps(second)));
        verify(fixture.inventoryService).queueLocalPlayerSave(accountId);
        verifyNoInteractions(fixture.messages);
    }

    /** 実リング枠に大文字の習得個体IDを登録したプリセットを選択した時だけ、登録手順が進みます。 */
    @Test
    void onlySelectedRingSlotsQualifyForReconciledBindProgress() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(player.getBukkit().isOnline()).thenReturn(true);
        String skillId = "adventurer_astral_edge";
        UUID skillInstanceId = UUID.fromString("f75a83c0-994b-4522-9beb-a76090aed0be");
        String uppercaseBinding = skillInstanceId.toString().toUpperCase(Locale.ROOT);
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second));
        SkillBindPresetService presets = fixture.loadSecondChapterSkillState(accountId, skillId, skillInstanceId,
            List.of(skillPreset(accountId, 1, SkillBindPreset.ACTION_RING_SLOT_COUNT, skillInstanceId.toString()),
                skillPreset(accountId, 2, 0, uppercaseBinding)));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(completedSteps(first));
        List<Integer> visibleProgress = new ArrayList<>();
        fixture.service.loadProgressAsync(accountId).thenAccept(loaded -> {
            if (loaded) fixture.scheduler.runTask(fixture.plugin,
                () -> visibleProgress.add(fixture.service.completedStepCount(accountId, second)));
        });
        fixture.asyncTasks.getFirst().run();
        try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(player);
            fixture.syncTasks.forEach(Runnable::run);
        }

        assertEquals(List.of(1), visibleProgress);
        assertEquals(1, fixture.service.completedStepCount(accountId, second));
        verifyNoInteractions(fixture.messages);
        fixture.service.recordCondition(player, GuideConditionType.SKILL_BOUND, skillId);
        fixture.service.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        assertEquals(1, fixture.service.completedStepCount(accountId, second));

        when(presets.selectedPresetIndex(accountId)).thenReturn(2);
        fixture.service.reconcileSecondChapterSkillProgress(player, true);
        fixture.service.reconcileSecondChapterSkillProgress(player, true);

        assertEquals(2, fixture.service.completedStepCount(accountId, second));
        verify(fixture.messages).send(player, PlayerMsgId.P_5180, "bind_astral_edge");
        verify(fixture.inventoryService, times(2)).queueLocalPlayerSave(accountId);
    }

    @Test
    void onlyProductionMasterEnablesTutorialUiAndCompletion() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        List<AstPlayer> completions = new ArrayList<>();
        fixture.service.setTutorialCompletedListener(completions::add);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        GuideEntry legacy = legacyTutorialGuide();
        fixture.service.replaceEntrySnapshot(List.of(legacy));
        assertEquals(List.of(legacy), fixture.service.getAll());
        assertNull(fixture.service.tutorialStep(accountId));

        List<GuideStep> steps = new ArrayList<>(tutorialGuide().steps());
        steps.removeLast();
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide(steps)));
        assertNull(fixture.service.tutorialStep(accountId));

        steps.add(tutorialStep("defeat_grassboar", GuideConditionType.MOB_DEFEATED, "other_mob"));
        GuideEntry broken = tutorialGuide(steps);
        fixture.service.replaceEntrySnapshot(List.of(broken));
        assertNull(fixture.service.tutorialStep(accountId));
        for (GuideStep step : broken.steps()) {
            fixture.service.recordCondition(player, step.condition().type(), step.condition().targetId());
        }
        assertTrue(fixture.service.isGuideCompleted(accountId, broken));
        assertTrue(completions.isEmpty());
    }

    @Test
    void loginRestoresStarterWeaponSilentlyOnlyWhenHeld() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        GuideEntry tutorial = tutorialGuide();
        Set<GuideStepKey> saved = new HashSet<>();
        for (GuideStep step : tutorial.steps()) {
            if (!"equip_starter_weapon".equals(step.id())) {
                saved.add(new GuideStepKey(tutorial.id(), step.id()));
            }
        }
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        fixture.service.replaceEntrySnapshot(List.of(tutorial));
        List<AstPlayer> notifications = new ArrayList<>();
        fixture.service.setTutorialCompletedListener(notifications::add);
        fixture.service.setSoundPlayers(notifications::add, notifications::add);

        when(fixture.inventoryService.getItemReferenceInHand(player, EquipmentSlot.HAND))
            .thenReturn(new ItemReference("20a00001", "instance", "item"));
        fixture.service.reconcileLoadedAccount(player, false);
        assertTrue(fixture.asyncTasks.isEmpty());

        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();
        when(fixture.inventoryService.getItemReferenceInHand(player, EquipmentSlot.HAND)).thenReturn(null);
        fixture.service.reconcileLoadedAccount(player, false);
        assertEquals("equip_starter_weapon", fixture.service.tutorialStep(accountId));
        verify(fixture.inventoryService, never()).queueLocalPlayerSave(accountId);

        fixture.service.releaseProgress(accountId);
        AstPlayer restored = fixture.player(accountId);
        when(restored.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(fixture.inventoryService.getItemReferenceInHand(restored, EquipmentSlot.HAND))
            .thenReturn(new ItemReference("20a00001", "instance", "item"));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getLast().run();
        fixture.service.reconcileLoadedAccount(restored, false);
        fixture.service.reconcileLoadedAccount(restored, false);

        assertTrue(fixture.service.isStepCompleted(accountId, tutorial.id(), "equip_starter_weapon"));
        assertNull(fixture.service.tutorialStep(accountId));
        assertTrue(notifications.isEmpty());
        verifyNoInteractions(fixture.messages);
        verify(fixture.inventoryService).getItemReferenceInHand(restored, EquipmentSlot.HAND);
        verify(fixture.inventoryService).queueLocalPlayerSave(accountId);
    }

    @Test
    void unavailableWelcomeMailWithoutBundleRestoresOnlyInitialStepsAndSavesOnce() {
        WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.UNAVAILABLE);
        GuideEntry other = guide("other", "Other", "Receive", GuideConditionType.MAIL_RECEIVED, 2);
        List<GuideStep> steps = new ArrayList<>(other.steps());
        steps.add(tutorialStep("other_bundle", GuideConditionType.BUNDLE_OPENED, "50a00001"));
        other = new GuideEntry(4, other.id(), "beginner", 2, "Other", null, null, steps);
        welcome.fixture.service.replaceEntrySnapshot(List.of(tutorialGuide(), other));
        List<AstPlayer> notifications = new ArrayList<>();
        welcome.fixture.service.setTutorialCompletedListener(notifications::add);
        welcome.fixture.service.setSoundPlayers(notifications::add, notifications::add);

        try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
            welcome.start();
            welcome.start();
            welcome.finish();
            welcome.finish();
            welcome.start();
            assertTrue(welcome.fixture.asyncTasks.isEmpty());
        }

        assertTrue(welcome.completed("receive_welcome_mail"));
        assertTrue(welcome.completed("open_initial_bundle"));
        assertFalse(welcome.completed("open_menu"));
        assertFalse(welcome.fixture.service.isStepCompleted(welcome.accountId, other.id(), "step"));
        assertFalse(welcome.fixture.service.isStepCompleted(welcome.accountId, other.id(), "other_bundle"));
        PlayerStateSection snapshot = welcome.fixture.service.snapshotPlayerState(welcome.accountId);
        assertNotNull(snapshot);
        JsonObject payload = snapshot.payload().getAsJsonObject();
        assertEquals(1L, payload.get("clientRevision").getAsLong());
        assertEquals(2, payload.getAsJsonArray("completedStepKeys").size());
        verify(welcome.fixture.inventoryService, times(1)).queueLocalPlayerSave(welcome.accountId);
        verifyNoInteractions(welcome.fixture.messages);
        assertTrue(notifications.isEmpty());
    }

    @Test
    void receivedWelcomeMailKeepsBundleStepWhenBundleExistsBeforeOrAfterLookup() {
        for (String location : List.of("bag", "storage", "trash", "beforeLookup")) {
            WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.RECEIVED,
                Set.of(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, "open_menu")));
            try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
                var inventory = welcome.fixture.inventoryService;
                if (location.equals("beforeLookup")) {
                    when(inventory.getNormalItemAmount(welcome.accountId, "50a00001"))
                        // 最初の照会中だけ一時的に消え、次回の照会では再びバッグにある。
                        .thenReturn(1L, 0L, 1L);
                }
                welcome.start();
                welcome.fixture.asyncTasks.removeFirst().run();
                switch (location) {
                    case "bag" -> when(inventory.getNormalItemAmount(welcome.accountId, "50a00001"))
                        .thenReturn(1L);
                    case "storage" -> when(inventory.getStoredNormalItemAmount(welcome.accountId, "50a00001"))
                        .thenReturn(1L);
                    case "trash" -> {
                        UUID playerId = UUID.randomUUID();
                        when(welcome.bukkit.getUniqueId()).thenReturn(playerId);
                        TrashService trash = mock(TrashService.class);
                        when(welcome.fixture.plugin.getTrashService()).thenReturn(trash);
                        when(trash.containsPendingItem(playerId, "50a00001")).thenReturn(true);
                    }
                    case "beforeLookup" -> { }
                    default -> throw new AssertionError(location);
                }
                welcome.fixture.syncTasks.removeFirst().run();
                welcome.start();
                welcome.finish();
            }

            assertTrue(welcome.completed("receive_welcome_mail"));
            assertFalse(welcome.completed("open_initial_bundle"), location);
            assertEquals("open_initial_bundle", welcome.fixture.service.tutorialStep(welcome.accountId));
            verify(welcome.fixture.inventoryService, times(1)).queueLocalPlayerSave(welcome.accountId);
        }
    }

    @Test
    void receivedWelcomeMailWithoutBundleUsesOnlyTheFirstChapterRewardListener() {
        Set<GuideStepKey> saved = new HashSet<>();
        for (GuideStep step : tutorialGuide().steps()) {
            if (!List.of("receive_welcome_mail", "open_initial_bundle").contains(step.id())) {
                saved.add(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, step.id()));
            }
        }
        WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.RECEIVED, saved);
        List<AstPlayer> tutorialCompletions = new ArrayList<>();
        List<AstPlayer> rewardCompletions = new ArrayList<>();
        welcome.fixture.service.setTutorialCompletedListener(tutorialCompletions::add);
        welcome.fixture.service.setGuideRewardListener(rewardCompletions::add);

        try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
            welcome.start();
            welcome.finish();
        }

        assertTrue(welcome.completed("open_initial_bundle"));
        assertTrue(welcome.fixture.service.areAllGuidesCompleted(welcome.accountId));
        assertEquals(List.of(welcome.player), rewardCompletions);
        assertTrue(tutorialCompletions.isEmpty());
        verifyNoInteractions(welcome.fixture.messages);
        verify(welcome.fixture.inventoryService, times(1)).queueLocalPlayerSave(welcome.accountId);
    }

    @Test
    void availableAndUnknownWelcomeMailDoNotChangeProgress() {
        for (WelcomeTutorialStatus status : List.of(WelcomeTutorialStatus.AVAILABLE, WelcomeTutorialStatus.UNKNOWN)) {
            WelcomeMailFixture welcome = new WelcomeMailFixture(status);
            try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
                welcome.start();
                welcome.fixture.asyncTasks.removeFirst().run();
                assertTrue(welcome.fixture.syncTasks.isEmpty());
            }
            welcome.assertUnchanged();
        }
    }

    @Test
    void welcomeMailResponseIsIgnoredAfterReloginIntoSameAccount() {
        WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.RECEIVED);
        try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
            welcome.start();
            welcome.fixture.asyncTasks.removeFirst().run();
            welcome.fixture.service.releaseProgress(welcome.accountId);
            AstPlayer current = welcome.fixture.player(welcome.accountId);
            when(current.getBukkit().isOnline()).thenReturn(true);
            cache.when(() -> AstPlayerCache.get(welcome.bukkit)).thenReturn(current);
            welcome.loadProgress();
            welcome.fixture.syncTasks.removeFirst().run();

            welcome.assertUnchanged();
        }
    }

    @Test
    void welcomeMailResponseIsIgnoredIfProgressInventoryOrDefinitionIsInvalidated() {
        for (String invalidated : List.of("progress", "inventory", "inventoryGeneration", "definition")) {
            WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.UNAVAILABLE);
            try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
                welcome.start();
                welcome.fixture.asyncTasks.removeFirst().run();
                switch (invalidated) {
                    case "progress" -> welcome.fixture.service.releaseProgress(welcome.accountId);
                    case "inventory", "inventoryGeneration" -> {
                        var registry = welcome.fixture.inventoryService.getStateRegistry();
                        var replacement = invalidated.equals("inventory") ? null : mock(PlayerInventoryState.class);
                        when(registry.get(welcome.accountId)).thenReturn(replacement);
                    }
                    case "definition" -> welcome.fixture.service.replaceEntrySnapshot(List.of(legacyTutorialGuide()));
                    default -> throw new AssertionError(invalidated);
                }
                welcome.fixture.syncTasks.removeFirst().run();
            }
            welcome.assertUnchanged();
        }
    }

    @Test
    void welcomeMailLookupWaitsForValidDefinitionAndLoadedPlayerState() {
        WelcomeMailFixture welcome = new WelcomeMailFixture(WelcomeTutorialStatus.RECEIVED);
        try (MockedStatic<AstPlayerCache> cache = welcome.mockCurrentPlayer()) {
            welcome.fixture.service.replaceEntrySnapshot(List.of(legacyTutorialGuide()));
            welcome.start();
            welcome.fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
            welcome.fixture.service.releaseProgress(welcome.accountId);
            welcome.start();
            welcome.loadProgress();
            var registry = welcome.fixture.inventoryService.getStateRegistry();
            when(registry.get(welcome.accountId)).thenReturn(null);
            welcome.start();
        }
        assertTrue(welcome.fixture.asyncTasks.isEmpty());
        verifyNoInteractions(welcome.repository);
        welcome.assertUnchanged();
    }

    private static final class WelcomeMailFixture {
        private final Fixture fixture = new Fixture(mock(InventoryService.class, RETURNS_DEEP_STUBS));
        private final UUID accountId = UUID.randomUUID();
        private final AstPlayer player = fixture.player(accountId);
        private final Player bukkit = player.getBukkit();
        private final MailRepository repository = mock(MailRepository.class);
        private final MailService mailService;

        private WelcomeMailFixture(WelcomeTutorialStatus status) {
            this(status, Set.of());
        }

        private WelcomeMailFixture(WelcomeTutorialStatus status, Set<GuideStepKey> saved) {
            when(fixture.plugin.isEnabled()).thenReturn(true);
            when(bukkit.isOnline()).thenReturn(true);
            when(repository.findWelcomeTutorialStatus(accountId)).thenReturn(status);
            when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
            fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
            mailService = new MailService(fixture.plugin, repository, fixture.itemService, fixture.inventoryService);
            loadProgress();
        }

        private void loadProgress() {
            CompletableFuture<Boolean> loaded = fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.removeFirst().run();
            assertTrue(loaded.join());
        }

        private MockedStatic<AstPlayerCache> mockCurrentPlayer() {
            MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class);
            cache.when(() -> AstPlayerCache.get(bukkit)).thenReturn(player);
            return cache;
        }

        private void start() {
            mailService.reconcileTutorialMail(player, fixture.service);
        }

        private void finish() {
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();
        }

        private boolean completed(String stepId) {
            return fixture.service.isStepCompleted(accountId, GuideService.INITIAL_GUIDE_ID, stepId);
        }

        private void assertUnchanged() {
            assertFalse(completed("receive_welcome_mail"));
            assertFalse(completed("open_initial_bundle"));
            assertNull(fixture.service.snapshotPlayerState(accountId));
            verify(fixture.inventoryService, never()).queueLocalPlayerSave(accountId);
        }
    }

    private static GuideEntry legacyTutorialGuide() {
        return tutorialGuide(legacyTutorialProgress().stream()
            .map(key -> tutorialStep(key.stepId(), GuideConditionType.GUIDE_OPENED, null))
            .toList());
    }

    private static GuideEntry tutorialGuide(List<GuideStep> steps) {
        return new GuideEntry(3, GuideService.INITIAL_GUIDE_ID, "beginner", 1, "Tutorial", null, null,
            List.copyOf(steps));
    }

    private static Set<GuideStepKey> legacyTutorialProgress() {
        Set<GuideStepKey> progress = new HashSet<>();
        for (String id : List.of(
            "login",
            "open_guide",
            "claim_login_bonus",
            "receive_welcome_mail",
            "open_initial_bundle",
            "buy_starter_weapon",
            "buy_starter_armor_helmet",
            "buy_starter_armor_chest",
            "buy_starter_armor_legs",
            "buy_starter_armor_boots",
            "unlock_free_node",
            "learn_astral_edge",
            "learn_smash",
            "enhance_skill",
            "bind_skill_to_action_ring",
            "cast_astral_edge",
            "defeat_grassboar",
            "buy_hoe",
            "accept_gathering_quest",
            "report_gathering_quest",
            "freely_explore_and_change_class"
        )) {
            progress.add(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, id));
        }
        return progress;
    }

    /** v3はHUD、v2/統合版はチャットで案内し、非表示の間も進捗は記録します。 */
    @Test
    void guideDisplayPolicyChoosesOneAutomaticChannelAndPreservesHiddenProgress() {
        Fixture fixture = new Fixture();
        AstPlayer player = fixture.player(UUID.randomUUID());
        UUID account = player.getAccount().getUuid();
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(Set.of());
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();

        fixture.service.setGuideDisplayPolicy(ignored -> true, ignored -> true);
        fixture.service.recordTutorialMenuOpened(player);
        assertTrue(fixture.service.shouldSendGuideReminder(player));
        verify(fixture.messages).send(player, PlayerMsgId.P_5180, "open_menu");
        verify(fixture.messages, never()).send(eq(player), eq(PlayerMsgId.P_5186), any());

        fixture.service.setGuideDisplayPolicy(ignored -> false, ignored -> false);
        fixture.service.recordCondition(player, GuideConditionType.MAIL_RECEIVED, "welcome_mail");
        assertEquals(2, fixture.service.tutorialCompletedStepCount(account));
        assertFalse(fixture.service.shouldSendGuideReminder(player));
        verify(fixture.messages, never()).send(player, PlayerMsgId.P_5180, "receive_welcome_mail");

        fixture.service.setGuideDisplayPolicy(ignored -> true, ignored -> false);
        assertTrue(fixture.service.shouldSendGuideReminder(player));
        fixture.service.sendNextStepHint(player);
        verify(fixture.messages).send(player, PlayerMsgId.P_5186, "open_initial_bundle");
    }

    @Test
    void firstGuideViewPersistsAcrossRestartWithoutCountingAsAChapterStep() {
        Fixture first = new Fixture();
        UUID account = UUID.randomUUID();
        AstPlayer player = first.player(account);
        first.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        when(first.progressRepository.findByAccountId(account)).thenReturn(Set.of());
        first.service.loadProgressAsync(account);
        first.asyncTasks.getFirst().run();
        assertFalse(first.service.isInitialGuideOpened(account));
        first.service.recordCondition(player, GuideConditionType.GUIDE_OPENED, null);
        first.service.recordCondition(player, GuideConditionType.GUIDE_OPENED, null);
        assertTrue(first.service.isInitialGuideOpened(account));
        assertFalse(first.service.shouldSendGuideReminder(player));
        assertEquals(0, first.service.tutorialCompletedStepCount(account));
        verify(first.inventoryService, times(1)).queueLocalPlayerSave(account);
        var persisted = savedKeys(first, account);
        assertEquals(Set.of(new GuideStepKey(GuideService.INITIAL_GUIDE_ID, "open_guide")), persisted);

        Fixture restarted = new Fixture();
        restarted.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        when(restarted.progressRepository.findByAccountId(account)).thenReturn(persisted);
        restarted.service.loadProgressAsync(account);
        restarted.asyncTasks.getFirst().run();
        assertTrue(restarted.service.isInitialGuideOpened(account));
        assertFalse(restarted.service.isInitialGuideOpened(UUID.randomUUID()));
        assertEquals("open_menu", restarted.service.tutorialStep(account));
    }

    @Test
    void firstChatNamesChapterEvenWhenMenuOpenedBeforePollAndDeferredTitleOnlyUsesLatestStep() {
        Fixture fixture = new Fixture();
        UUID account = UUID.randomUUID();
        AstPlayer player = fixture.player(account);
        fixture.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(Set.of());
        assertNull(fixture.service.claimChapterNotice(player, "open_menu", true));
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();
        fixture.service.recordTutorialMenuOpened(player);
        var mail = fixture.service.claimChapterNotice(player, "receive_welcome_mail", false);
        assertEquals(2, mail.number());
        assertTrue(mail.startChat());
        assertTrue(mail.chat());
        assertFalse(mail.title());
        assertTrue(mail.guideHint());
        assertNull(fixture.service.claimChapterNotice(player, "receive_welcome_mail", false));
        fixture.service.recordCondition(player, GuideConditionType.GUIDE_OPENED, null);
        fixture.service.recordCondition(player, GuideConditionType.MAIL_RECEIVED, "welcome_mail");
        assertNull(fixture.service.claimChapterNotice(player, "receive_welcome_mail", true));
        var bundleChat = fixture.service.claimChapterNotice(player, "open_initial_bundle", false);
        assertEquals(3, bundleChat.number());
        assertTrue(bundleChat.chat());
        assertFalse(bundleChat.guideHint());
        assertFalse(bundleChat.title());
        var bundleTitle = fixture.service.claimChapterNotice(player, "open_initial_bundle", true);
        assertTrue(bundleTitle.title());
        assertTrue(bundleTitle.startTitle());
        assertFalse(bundleTitle.chat());
        assertNull(fixture.service.claimChapterNotice(player, "open_initial_bundle", true));
        Fixture restarted = new Fixture();
        restarted.service.replaceEntrySnapshot(List.of(tutorialGuide()));
        when(restarted.progressRepository.findByAccountId(account)).thenReturn(savedKeys(fixture, account));
        restarted.service.loadProgressAsync(account);
        restarted.asyncTasks.getFirst().run();
        assertNull(restarted.service.claimChapterNotice(restarted.player(account), "open_initial_bundle", true));
    }

    @Test
    void unopenedFinishedChapterStillOffersGuideUntilViewedButDoesNotReplayOldCompletion() {
        Fixture fixture = new Fixture();
        UUID account = UUID.randomUUID();
        AstPlayer player = fixture.player(account);
        Player bukkit = player.getBukkit();
        UUID userId = UUID.randomUUID();
        when(bukkit.getUniqueId()).thenReturn(userId);
        var chapter = tutorialGuide();
        fixture.service.replaceEntrySnapshot(List.of(chapter));
        var allSteps = chapter.steps().stream().map(step -> new GuideStepKey(chapter.id(), step.id()))
            .collect(java.util.stream.Collectors.toSet());
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(allSteps);
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();
        assertNull(fixture.service.claimChapterNotice(player, null, true));
        assertFalse(fixture.service.hasPendingChapterCompletion(account));
        var settings = mock(PlayerSettingService.class);
        when(settings.isGuideReminderEnabled(userId)).thenReturn(true);
        var reminder = new GuideReminderTask(fixture.messages, fixture.service, settings);
        try (var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(AstPlayerCache::getAll).thenReturn(List.of(player));
            reminder.sendReminder();
            fixture.service.recordCondition(player, GuideConditionType.GUIDE_OPENED, null);
            reminder.sendReminder();
        }
        verify(fixture.messages, times(1)).sendClickable(bukkit, PlayerMsgId.P_5600, "/guide");
        assertEquals(6, fixture.service.tutorialCompletedStepCount(account));
    }

    @Test
    void completionChatAndDeferredTitleAreBothOnceAndHiddenChaptersDoNotClaimNotices() {
        Fixture fixture = new Fixture();
        UUID account = UUID.randomUUID();
        AstPlayer player = fixture.player(account);
        var chapter = tutorialGuide();
        fixture.service.replaceEntrySnapshot(List.of(chapter));
        var firstFive = chapter.steps().subList(0, 5).stream().map(step -> new GuideStepKey(chapter.id(), step.id()))
            .collect(java.util.stream.Collectors.toSet());
        when(fixture.progressRepository.findByAccountId(account)).thenReturn(firstFive);
        fixture.service.loadProgressAsync(account);
        fixture.asyncTasks.getFirst().run();
        fixture.service.setGuideDisplayPolicy(ignored -> false, ignored -> false);
        assertNull(fixture.service.claimChapterNotice(player, "defeat_grassboar", true));
        fixture.service.setGuideDisplayPolicy(ignored -> true, ignored -> false);
        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_grassboar");
        assertTrue(fixture.service.hasPendingChapterCompletion(account));
        ChapterNotice chat = fixture.service.claimChapterNotice(player, null, false);
        assertEquals(0, chat.number());
        assertTrue(chat.chat());
        assertFalse(chat.title());
        assertNull(fixture.service.claimChapterNotice(player, null, false));
        assertTrue(fixture.service.hasPendingChapterCompletion(account));
        ChapterNotice title = fixture.service.claimChapterNotice(player, null, true);
        assertTrue(title.title());
        assertFalse(title.chat());
        assertFalse(fixture.service.hasPendingChapterCompletion(account));
        assertNull(fixture.service.claimChapterNotice(player, null, true));
    }

    private static Set<GuideStepKey> savedKeys(Fixture fixture, UUID account) {
        var result = new java.util.HashSet<GuideStepKey>();
        var payload = fixture.service.snapshotPlayerState(account).payload().getAsJsonObject();
        for (var entry : payload.getAsJsonArray("completedStepKeys")) {
            var key = entry.getAsJsonObject();
            result.add(new GuideStepKey(key.get("guideId").getAsString(), key.get("stepId").getAsString()));
        }
        return result;
    }

    private static GuideEntry tutorialGuide() {
        return new GuideEntry(3, GuideService.INITIAL_GUIDE_ID, "beginner", 1, "Tutorial", null, null,
            List.of(
                tutorialStep("open_menu", GuideConditionType.MAIN_MENU_OPENED, null),
                tutorialStep("receive_welcome_mail", GuideConditionType.MAIL_RECEIVED, "welcome_mail"),
                tutorialStep("open_initial_bundle", GuideConditionType.BUNDLE_OPENED, "50a00001"),
                tutorialStep("buy_starter_weapon", GuideConditionType.SHOP_PURCHASED, "nox_weapon"),
                tutorialStep("equip_starter_weapon", GuideConditionType.ITEM_EQUIPPED, "20a00001"),
                new GuideStep("defeat_grassboar", "defeat_grassboar", List.of(),
                    new GuideCondition(GuideConditionType.MOB_DEFEATED, null,
                        List.of(GuideService.GRASSBOAR_MOB_ID, GuideService.NIGHTBONE_MOB_ID), null), null)
            ));
    }

    private static GuideStep tutorialStep(String id, GuideConditionType type, String targetId) {
        return new GuideStep(id, id, List.of(), new GuideCondition(type, targetId), null);
    }

    /** 第2章の進行境界を再現するための最小定義です。 */
    private static GuideEntry secondChapter() {
        String skillId = "adventurer_astral_edge";
        var questIds = List.of(GuideService.GRASSBOAR_QUEST_ID, GuideService.NIGHTBONE_QUEST_ID);
        return new GuideEntry(3, GuideEntry.SECOND_CHAPTER_ID, "beginner", 20, "Second", null, null, List.of(
            new GuideStep("accept_hunt_quest", "accept_hunt_quest", List.of(),
                new GuideCondition(GuideConditionType.QUEST_ACCEPTED, null, questIds, null), null),
            tutorialStep("learn_astral_edge", GuideConditionType.SKILL_LEARNED, skillId),
            tutorialStep("bind_astral_edge", GuideConditionType.SKILL_BOUND, skillId),
            tutorialStep("cast_astral_edge", GuideConditionType.SKILL_CAST, skillId),
            new GuideStep("report_hunt_quest", "report_hunt_quest", List.of(),
                new GuideCondition(GuideConditionType.QUEST_COMPLETED, null, questIds, null), null)
        ));
    }

    /** 連続する章の解放時にも、次章の通知と個々の達成を一度だけ記録します。 */
    @Test
    void unlockingConsecutiveChaptersAnnouncesTheLatestOnlyOnce() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        GuideEntry fourth = fourthChapter();
        GuideEntry fifth = fifthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth));
        Set<GuideStepKey> saved = completedSteps(first, second, third, fourth);
        saved.remove(new GuideStepKey(third.id(), "defeat_moss_shell"));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, "weapon");
        assertFalse(fixture.service.isFifthChapterUnlocked(accountId));
        assertEquals(0, fixture.service.completedStepCount(accountId, fifth));
        verifyNoInteractions(fixture.messages);

        fixture.service.recordCondition(player, GuideConditionType.MOB_DEFEATED, "midgard_moss_shell");
        assertTrue(fixture.service.isFifthChapterUnlocked(accountId));
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5178, "/guide", "Fifth", "accept");

        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        assertEquals(2, fixture.service.completedStepCount(accountId, fifth));
        assertEquals("buy", fixture.service.nextIncompleteStep(accountId, fifth).id());
        verify(fixture.messages).send(player, PlayerMsgId.P_5180, "accept");
        verify(fixture.messages).send(player, PlayerMsgId.P_5180, "report");

        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, "weapon");
        fixture.service.recordCondition(player, GuideConditionType.SHOP_PURCHASED, "weapon");
        assertTrue(fixture.service.isGuideCompleted(accountId, fifth));
        verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Fifth");
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5178, "/guide", "Fifth", "accept");
    }

    /** 第5章クリア後に第6章を案内し、対象職への転職だけを達成として記録します。 */
    @Test
    void sixthChapterAnnouncesOnlyAfterFifthChapterAndCompletesForAnyOfTheThreeClasses() {
        for (String classId : List.of("swordsman", "hunter", "mage")) {
            Fixture fixture = new Fixture();
            UUID accountId = UUID.randomUUID();
            AstPlayer player = fixture.player(accountId);
            when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
            GuideEntry first = tutorialGuide();
            GuideEntry second = secondChapter();
            GuideEntry third = thirdChapter();
            GuideEntry fourth = fourthChapter();
            GuideEntry fifth = fifthChapter();
            GuideEntry sixth = sixthChapter();
            fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth));
            Set<GuideStepKey> saved = completedSteps(first, second, third, fourth, fifth);
            saved.remove(new GuideStepKey(fifth.id(), "report"));
            when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.getFirst().run();

            fixture.service.sendNextStepHint(player);
            assertFalse(fixture.service.isSixthChapterUnlocked(accountId));
            verify(fixture.messages).send(player, PlayerMsgId.P_5185, "Fifth");
            verify(fixture.messages, never()).send(player, PlayerMsgId.P_5185, "Sixth");

            fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
            assertTrue(fixture.service.isSixthChapterUnlocked(accountId));
            verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5177, "/guide", "Sixth", "転職する");

            fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, "adventurer");
            assertFalse(fixture.service.isGuideCompleted(accountId, sixth));
            fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, classId);
            fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, classId);
            assertTrue(fixture.service.isGuideCompleted(accountId, sixth));
            verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Sixth");
        }
    }

    /** 先に転職した後で冒険者に戻っても、保存した達成が第6章解放時に使われます。 */
    @Test
    void sixthChapterRetainsAnEarlyClassChangeWithoutAnnouncingWhileLocked() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        GuideEntry fourth = fourthChapter();
        GuideEntry fifth = fifthChapter();
        GuideEntry sixth = sixthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth));
        Set<GuideStepKey> saved = completedSteps(first, second, third, fourth, fifth);
        saved.remove(new GuideStepKey(fifth.id(), "report"));
        when(fixture.progressRepository.findByAccountId(accountId)).thenReturn(saved);
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.getFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, "hunter");
        fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, "adventurer");
        when(player.getClassId()).thenReturn("adventurer");
        assertFalse(fixture.service.isSixthChapterUnlocked(accountId));
        assertTrue(savedKeys(fixture, accountId).contains(new GuideStepKey(sixth.id(), "change_class")));
        verifyNoInteractions(fixture.messages);

        fixture.service.recordCondition(player, GuideConditionType.QUEST_COMPLETED, "quest");
        assertTrue(fixture.service.isSixthChapterUnlocked(accountId));
        assertTrue(fixture.service.isGuideCompleted(accountId, sixth));
        verify(fixture.messages).send(player, PlayerMsgId.P_5181, "Sixth");
        verify(fixture.messages, never()).sendClickable(player.getBukkit(), PlayerMsgId.P_5177, "/guide",
            "Sixth", "転職する");
    }

    /** 第5章の進行を復元したとき、現在の職業が対象であれば転職手順を補完します。 */
    @Test
    void sixthChapterReconcilesTheCurrentClassAfterProgressIsRestored() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(player.getBukkit().isOnline()).thenReturn(true);
        when(player.getClassId()).thenReturn("mage");
        GuideEntry first = tutorialGuide();
        GuideEntry second = secondChapter();
        GuideEntry third = thirdChapter();
        GuideEntry fourth = fourthChapter();
        GuideEntry fifth = fifthChapter();
        GuideEntry sixth = sixthChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenReturn(completedSteps(first, second, third, fourth, fifth));

        try (var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(player);
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.getFirst().run();
            assertTrue(fixture.service.isSixthChapterUnlocked(accountId));
            assertFalse(fixture.service.isGuideCompleted(accountId, sixth));
            fixture.syncTasks.getFirst().run();
        }

        assertTrue(fixture.service.isGuideCompleted(accountId, sixth));
        verify(fixture.inventoryService).queueLocalPlayerSave(accountId);
        verifyNoInteractions(fixture.messages);
    }

    /** 第7章は第6章の達成後に解放し、対象遺跡の踏破だけで一度完了します。 */
    @Test
    void seventhChapterUnlocksAfterClassChangeAndCompletesOnlyForTheTargetDungeon() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        var fifth = fifthChapter();
        var sixth = sixthChapter();
        var seventh = seventhChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth, seventh));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenReturn(completedSteps(first, second, third, fourth, fifth));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.removeFirst().run();

        assertFalse(fixture.service.isSeventhChapterUnlocked(accountId));
        fixture.service.sendNextStepHint(player);
        verify(fixture.messages, never()).send(player, PlayerMsgId.P_5185, seventh.title());
        fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, "swordsman");
        assertTrue(fixture.service.isSeventhChapterUnlocked(accountId));
        verify(fixture.messages).sendClickable(player.getBukkit(), PlayerMsgId.P_5176, "/guide",
            seventh.title(), seventh.steps().getFirst().text());

        fixture.service.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, "other_dungeon");
        assertFalse(fixture.service.isGuideCompleted(accountId, seventh));
        fixture.service.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins");
        fixture.service.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins");
        assertTrue(fixture.service.isGuideCompleted(accountId, seventh));
        assertFalse(fixture.service.isRewardGuideComplete(accountId, seventh));
        verify(fixture.messages).send(player, PlayerMsgId.P_5181, seventh.title());
    }

    /** 先行した踏破を保存し、第7章の完了は第6章を達成するまで案内しません。 */
    @Test
    void seventhChapterRetainsAnEarlyDungeonClearWithoutAnnouncingWhileLocked() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        var fifth = fifthChapter();
        var sixth = sixthChapter();
        var seventh = seventhChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth, seventh));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenReturn(completedSteps(first, second, third, fourth, fifth));
        fixture.service.loadProgressAsync(accountId);
        fixture.asyncTasks.removeFirst().run();

        fixture.service.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins");
        assertFalse(fixture.service.isSeventhChapterUnlocked(accountId));
        assertTrue(savedKeys(fixture, accountId).contains(new GuideStepKey(seventh.id(), "clear_moss_tomb_ruins")));
        verifyNoInteractions(fixture.messages);

        fixture.service.recordCondition(player, GuideConditionType.CLASS_CHANGED, "hunter");
        assertTrue(fixture.service.isSeventhChapterUnlocked(accountId));
        assertTrue(fixture.service.isGuideCompleted(accountId, seventh));
        verify(fixture.messages).send(player, PlayerMsgId.P_5181, seventh.title());
        verify(fixture.messages, never()).sendClickable(player.getBukkit(), PlayerMsgId.P_5176, "/guide",
            seventh.title(), seventh.steps().getFirst().text());
    }

    /** ログイン時に既存の踏破を照合し、照会の重複と前セッションの遅延結果を防ぎます。 */
    @Test
    void seventhChapterReconcilesPersistedClearOnlyForTheCurrentSession() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer firstSession = fixture.player(accountId);
        AstPlayer currentSession = fixture.player(accountId);
        for (AstPlayer player : List.of(firstSession, currentSession)) {
            when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
            when(player.getBukkit().isOnline()).thenReturn(true);
        }
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        var fifth = fifthChapter();
        var sixth = sixthChapter();
        var seventh = seventhChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth, seventh));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenReturn(completedSteps(first, second, third, fourth, fifth, sixth));
        var adventureRecords = mock(AdventureRecordService.class);
        var matching = new AdventureDungeonRecord(UUID.randomUUID(), accountId,
            "middle_earth_ruins", 1, Instant.EPOCH, Instant.EPOCH);
        when(adventureRecords.findDungeonRecords(accountId)).thenReturn(List.of(matching));
        fixture.service.setAdventureRecordService(adventureRecords);

        try (var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(firstSession);
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();
            fixture.service.reconcileSeventhChapterProgress(firstSession);
            assertEquals(1, fixture.asyncTasks.size());
            fixture.asyncTasks.removeFirst().run();

            fixture.service.releaseProgress(accountId);
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(currentSession);
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();
            assertFalse(fixture.service.isGuideCompleted(accountId, seventh));
            fixture.syncTasks.removeFirst().run();
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();
        }

        assertTrue(fixture.service.isGuideCompleted(accountId, seventh));
        verify(adventureRecords, times(2)).findDungeonRecords(accountId);
        verify(fixture.inventoryService).queueLocalPlayerSave(accountId);
        verifyNoInteractions(fixture.messages);
    }

    /** 踏破なしの応答をセッション内で再照会せず、その後の実際の踏破は直ちに達成へ反映します。 */
    @Test
    void seventhChapterCachesASuccessfulHistoryMissButStillRecordsLiveClears() {
        Fixture fixture = new Fixture();
        UUID accountId = UUID.randomUUID();
        AstPlayer player = fixture.player(accountId);
        when(player.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(player.getBukkit().isOnline()).thenReturn(true);
        var first = tutorialGuide();
        var second = secondChapter();
        var third = thirdChapter();
        var fourth = fourthChapter();
        var fifth = fifthChapter();
        var sixth = sixthChapter();
        var seventh = seventhChapter();
        fixture.service.replaceEntrySnapshot(List.of(first, second, third, fourth, fifth, sixth, seventh));
        when(fixture.progressRepository.findByAccountId(accountId))
            .thenReturn(completedSteps(first, second, third, fourth, fifth, sixth));
        var adventureRecords = mock(AdventureRecordService.class);
        var unrelated = new AdventureDungeonRecord(UUID.randomUUID(), accountId,
            "other_dungeon", 1, Instant.EPOCH, Instant.EPOCH);
        when(adventureRecords.findDungeonRecords(accountId)).thenReturn(List.of(unrelated));
        fixture.service.setAdventureRecordService(adventureRecords);

        try (var cache = mockStatic(AstPlayerCache.class)) {
            cache.when(() -> AstPlayerCache.getByAccount(accountId)).thenReturn(player);
            fixture.service.loadProgressAsync(accountId);
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();
            fixture.asyncTasks.removeFirst().run();
            fixture.syncTasks.removeFirst().run();

            assertFalse(fixture.service.isGuideCompleted(accountId, seventh));
            fixture.service.reconcileSeventhChapterProgress(player);
            assertTrue(fixture.asyncTasks.isEmpty());
            fixture.service.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins");
            assertTrue(fixture.service.isGuideCompleted(accountId, seventh));
        }

        verify(adventureRecords).findDungeonRecords(accountId);
    }

    /** 取り消された第6章の遺跡マスターや、報酬付きの定義を現行第7章として公開しません。 */
    @Test
    void seventhChapterMasterRequiresExpectedOrderConditionAndNoChapterReward() {
        Fixture fixture = new Fixture();
        var seventh = seventhChapter();
        var legacy = new GuideEntry(3, seventh.id(), "beginner", 60, "旧遺跡章", null, null, seventh.steps());
        var rewarded = new GuideEntry(3, seventh.id(), "beginner", 70, "報酬付き", null, null,
            seventh.steps(), new GuideRewards(1, List.of()));
        var wrongDungeon = new GuideEntry(3, seventh.id(), "beginner", 70, "別の遺跡", null, null,
            List.of(tutorialStep("clear_moss_tomb_ruins", GuideConditionType.DUNGEON_CLEARED, "other_dungeon")));
        when(fixture.guideRepository.findAll()).thenReturn(List.of(legacy, rewarded, wrongDungeon, seventh));

        assertEquals(List.of(seventh), fixture.service.loadEntrySnapshot());
    }

    /** 第7章の踏破条件を再現します。 */
    private static GuideEntry seventhChapter() {
        return new GuideEntry(3, GuideEntry.SEVENTH_CHAPTER_ID, "beginner", 70, "モス・トゥームの地下遺跡に挑もう",
            null, null, List.of(tutorialStep("clear_moss_tomb_ruins", GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins")));
    }

    /** 第5章の進行境界を再現するための最小定義です。 */
    private static GuideEntry fifthChapter() {
        return new GuideEntry(3, GuideEntry.FIFTH_CHAPTER_ID, "beginner", 50, "Fifth",
            null, null, List.of(
                tutorialStep("accept", GuideConditionType.QUEST_ACCEPTED, "quest"),
                tutorialStep("buy", GuideConditionType.SHOP_PURCHASED, "weapon"),
                tutorialStep("report", GuideConditionType.QUEST_COMPLETED, "quest")
            ));
    }

    /** 第6章の転職条件を再現するための最小定義です。 */
    private static GuideEntry sixthChapter() {
        return new GuideEntry(3, GuideEntry.SIXTH_CHAPTER_ID, "beginner", 60, "Sixth",
            null, null, List.of(new GuideStep("change_class", "転職する", List.of(),
                new GuideCondition(GuideConditionType.CLASS_CHANGED, null, List.of("swordsman", "hunter", "mage"), null), null)));
    }

    /** 第3章の手順と条件を再現します。 */
    private static GuideEntry thirdChapter() {
        return new GuideEntry(3, GuideEntry.THIRD_CHAPTER_ID, "beginner", 30, "Third", null, null, List.of(
            new GuideStep("enhance_simple_weapon", "enhance_simple_weapon", List.of(),
                new GuideCondition(GuideConditionType.ORB_USED, "40a00003"), null),
            new GuideStep("defeat_moss_shell", "defeat_moss_shell", List.of(),
                new GuideCondition(GuideConditionType.MOB_DEFEATED, "midgard_moss_shell"), null),
            new GuideStep("repair_weapon", "repair_weapon", List.of(),
                new GuideCondition(GuideConditionType.ORB_USED, "40a00011"), null)
        ));
    }

    /** 第4章の手順と条件を再現します。 */
    private static GuideEntry fourthChapter() {
        return new GuideEntry(3, GuideEntry.FOURTH_CHAPTER_ID, "beginner", 40, "Fourth", null, null, List.of(
            tutorialStep("unlock_meditation_node", GuideConditionType.SKILLTREE_NODE_UNLOCKED, "1047"),
            tutorialStep("unlock_pp_node", GuideConditionType.SKILLTREE_PP_NODE_UNLOCKED, null),
            tutorialStep("unlock_adventurer_cp_node", GuideConditionType.SKILLTREE_CP_NODE_UNLOCKED, null),
            tutorialStep("bind_meditation", GuideConditionType.SKILL_BOUND, "adventurer_meditation")
        ));
    }

    /** 解放条件とポイント種別を切り替えられるノードを用意します。 */
    private static SkillTreeNodeDefinition skillTreeNode(String id, SkillTreePointType type, int cost, String classId) {
        return new SkillTreeNodeDefinition(id, id, Material.STONE, List.of(), type, cost,
            new SkillTreeUnlockCondition(classId, 0), List.of());
    }

    /** 指定した章を達成済みにするための保存キー一覧です。 */
    private static Set<GuideStepKey> completedSteps(GuideEntry... chapters) {
        Set<GuideStepKey> completed = new HashSet<>();
        for (GuideEntry chapter : chapters) {
            for (GuideStep step : chapter.steps()) {
                completed.add(new GuideStepKey(chapter.id(), step.id()));
            }
        }
        return completed;
    }

    /** 指定した発動枠だけに習得個体を登録したプリセットを作成します。 */
    private static SkillBindPreset skillPreset(UUID accountId, int index, int slot, String binding) {
        List<String> skills = new ArrayList<>(Collections.nCopies(SkillBindPreset.ACTIVE_SLOT_COUNT, null));
        skills.set(slot, binding);
        return new SkillBindPreset(null, accountId, index, skills, List.of(), true, true, 0);
    }

    private static GuideEntry guide(String id, String title, String text, GuideConditionType condition, int order) {
        return new GuideEntry(3, id, "beginner", order, title, null, null,
            List.of(new GuideStep("step", text, List.of(), new GuideCondition(condition, null), null)));
    }

    private static GuideEntry repairGuide() {
        return new GuideEntry(3, "first_equipment_repair", "equipment", 10, "Repair", null, null,
            List.of(
                new GuideStep("notice_broken_equipment", "Broken", List.of(),
                    new GuideCondition(GuideConditionType.EQUIPMENT_BROKEN, null), null),
                new GuideStep("repair_with_sindri", "Use Sindri", List.of(),
                    new GuideCondition(GuideConditionType.ORB_USED, "40a00011"), null)
            ));
    }

    private static final class Fixture {
        private final AstralRecord plugin = mock(AstralRecord.class);
        private final Server server = mock(Server.class);
        private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
        private final GuideRepository guideRepository = mock(GuideRepository.class);
        private final GuideProgressRepository progressRepository = mock(GuideProgressRepository.class);
        private final InventoryService inventoryService;
        private final ItemService itemService = mock(ItemService.class);
        private final PlayerMessageService messages = mock(PlayerMessageService.class);
        private final List<Runnable> asyncTasks = new ArrayList<>();
        private final List<Runnable> syncTasks = new ArrayList<>();
        private final GuideService service;

        private Fixture() {
            this(mock(InventoryService.class));
        }

        private Fixture(InventoryService inventoryService) {
            this.inventoryService = inventoryService;
            when(plugin.getServer()).thenReturn(server);
            when(server.getScheduler()).thenReturn(scheduler);
            doAnswer(invocation -> {
                asyncTasks.add(invocation.getArgument(1));
                return mock(BukkitTask.class);
            }).when(scheduler).runTaskAsynchronously(eq(plugin), any(Runnable.class));
            doAnswer(invocation -> {
                syncTasks.add(invocation.getArgument(1));
                return mock(BukkitTask.class);
            }).when(scheduler).runTask(eq(plugin), any(Runnable.class));
            service = new GuideService(
                plugin,
                guideRepository,
                progressRepository,
                itemService,
                mock(PlayerClassService.class),
                mock(WorldService.class),
                messages,
                inventoryService
            );
            service.setSoundPlayers(ignored -> { }, ignored -> { });
        }

        private AstPlayer player(UUID accountId) {
            AstPlayer player = mock(AstPlayer.class);
            AccountModel account = mock(AccountModel.class);
            when(player.getAccount()).thenReturn(account);
            when(account.getUuid()).thenReturn(accountId);
            when(player.getBukkit()).thenReturn(mock(Player.class));
            return player;
        }

        /** 参加時に読み込み済みの習得個体と保存済みプリセットを用意します。 */
        private SkillBindPresetService loadSecondChapterSkillState(
            UUID accountId, String skillId, UUID learnedId, List<SkillBindPreset> accountPresets
        ) {
            var learned = new LearnedSkillService(plugin, mock(LearnedSkillRepository.class), inventoryService);
            SkillBindPresetService presets = mock(SkillBindPresetService.class);
            var instance = new LearnedSkillInstance(learnedId, accountId, skillId, 1, List.of(), 0, null, null);
            learned.applyInitialSkills(accountId, List.of(instance));
            when(presets.hasLoadedPresets(accountId)).thenReturn(true);
            when(presets.selectedPresetIndex(accountId)).thenReturn(1);
            when(presets.getPresets(accountId)).thenReturn(accountPresets);
            service.setSecondChapterSkillServices(learned, presets);
            return presets;
        }
    }
}
