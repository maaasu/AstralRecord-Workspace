package io.github.maaasu.astralRecord.feature.menu.view.screen;

import io.github.maaasu.astralRecord.feature.guide.model.GuideCompletionRewardStatus;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCondition;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.feature.guide.model.GuideRewards;
import io.github.maaasu.astralRecord.feature.guide.service.GuideCompletionRewardService;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.view.MenuInventoryHolder;
import io.github.maaasu.astralRecord.feature.menu.view.screen.GuideScreenView.DetailChapter;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GuideScreenViewTest {
    @Test
    void chapterLabelsRouteToTheirMatchingPhysicalButtons() {
        String active = GuideScreenView.TUTORIAL_PREFIX + "receive_welcome_mail";
        for (int row = 0; row < 4; row++) {
            for (int col = 1; col <= 7; col++) {
                assertEquals(22, GuideScreenView.panelControlSlot(row * 9 + col, null));
            }
        }
        for (int slot = 19; slot <= 25; slot++) {
            assertEquals(22, GuideScreenView.panelControlSlot(slot, active));
        }
        assertEquals(45, GuideScreenView.panelControlSlot(46, active));
        assertEquals(49, GuideScreenView.panelControlSlot(50, active));
        assertEquals(51, GuideScreenView.panelControlSlot(51, active));
        assertEquals(29, GuideScreenView.panelControlSlot(29, active));
        assertEquals(38, GuideScreenView.panelControlSlot(38, active));
        assertEquals(19, GuideScreenView.panelControlSlot(19, GuideScreenView.TUTORIAL_LOADING));
        assertEquals(54, GuideScreenView.panelControlSlot(54, active));
        assertEquals(GuideScreenView.FIRST_CHAPTER_SLOT,
            GuideScreenView.panelControlSlot(GuideScreenView.FIRST_CHAPTER_SLOT, GuideScreenView.CHAPTER_LIST));
        for (DetailChapter chapter : DetailChapter.values()) {
            int chapterSlot = chapter.listSlot();
            assertEquals(chapterSlot, GuideScreenView.panelControlSlot(chapterSlot, GuideScreenView.CHAPTER_LIST));
            assertEquals(chapter, DetailChapter.fromListSlot(chapterSlot));
            assertEquals(chapter, DetailChapter.fromContentId(chapter.contentId(null)));
            assertEquals(24, GuideScreenView.panelControlSlot(24, chapter.contentId(null)));
        }
        assertNull(DetailChapter.fromContentId(active));
        assertNull(DetailChapter.fromListSlot(GuideScreenView.FIRST_CHAPTER_SLOT));
    }

    @Test
    void rewardButtonsResolveOnlyTheirOwnChapter() {
        String list = GuideScreenView.CHAPTER_LIST;
        assertEquals(GuideEntry.FIRST_CHAPTER_ID, GuideScreenView.rewardGuideId(29, list));
        assertEquals(GuideEntry.SECOND_CHAPTER_ID, GuideScreenView.rewardGuideId(33, list));
        assertEquals(GuideEntry.THIRD_CHAPTER_ID, GuideScreenView.rewardGuideId(40, list));
        assertNull(GuideScreenView.rewardGuideId(51, list));
        assertEquals(GuideEntry.THIRD_CHAPTER_ID,
            GuideScreenView.rewardGuideId(51, DetailChapter.THIRD.contentId(null)));
        assertNull(GuideScreenView.rewardGuideId(51, GuideScreenView.TUTORIAL_LOAD_FAILED));
    }

    @Test
    void previewsRewardsBeforeCompletionAndDistinguishesConfirmedUnavailability() {
        var accountId = UUID.randomUUID();
        var chapter = new GuideEntry(3, GuideEntry.SECOND_CHAPTER_ID, "beginner", 20, "第2章", null, null,
            List.of(), new GuideRewards(800, List.of(new GuideRewards.Item("40a00011", "orb", 2))));
        var guide = mock(GuideService.class);
        var rewards = mock(GuideCompletionRewardService.class);
        var inventory = mock(Inventory.class);
        var holder = new MenuInventoryHolder(MenuScreen.GUIDE, -1, 0, DetailChapter.SECOND.contentId(null));
        when(inventory.getHolder()).thenReturn(holder);
        var chest = mock(ItemStack.class);
        var lore = new AtomicReference<List<String>>();
        var plain = PlainTextComponentSerializer.plainText();
        when(guide.resolveGuiText("{item:40a00011}", NamedTextColor.WHITE)).thenReturn(Component.text("シンドリのオーブ"));
        var screen = new GuideScreenView();

        try (var items = mockStatic(GuiItems.class)) {
            items.when(() -> GuiItems.create(eq(Material.CHEST), any(Component.class), anyList())).thenAnswer(call -> {
                List<Component> lines = call.getArgument(2);
                lore.set(lines.stream().map(plain::serialize).toList());
                return chest;
            });
            screen.drawReward(inventory, 51, chapter, guide, accountId, rewards);
            verify(inventory).setItem(51, chest);
            assertSame(chapter.rewards(), holder.displayedGuideRewards().get(chapter.id()));
            assertEquals(List.of("800 ゴールド", "シンドリのオーブ ×2", "", "チャプター完了後に受け取れます"), lore.get());

            when(guide.isGuideCompleted(accountId, chapter)).thenReturn(true);
            when(rewards.getCachedStatus(accountId, chapter.id()))
                .thenReturn(new GuideCompletionRewardStatus(accountId, chapter.id(), false, true, false, false, null));
            screen.drawReward(inventory, 51, chapter, guide, accountId, rewards);
            assertEquals("現在この報酬を受け取れません", lore.get().getLast());
        }
    }

    @Test
    void titleSeparatesEarnedCountFromNumberOfFirstIncompleteStep() {
        var condition = new GuideCondition(GuideConditionType.MAIN_MENU_OPENED, null);
        var chapter = new GuideEntry(3, GuideEntry.FIRST_CHAPTER_ID, "beginner", 10, "章", null, null,
            List.of(new GuideStep("open_menu", "開く", List.of(), condition, null),
                    new GuideStep("receive_welcome_mail", "受取", List.of(), condition, null)));
        var current = GuideScreenView.TUTORIAL_PREFIX + "receive_welcome_mail";
        assertEquals("第1章 4/6 ▶ 2 メールを開く", GuideScreenView.title(false, current, 4, chapter));
        assertTrue(GuideScreenView.isCurrentStepSlot(29, chapter, current));
        assertFalse(GuideScreenView.isCurrentStepSlot(28, chapter, current));
        assertEquals("第1章 6/6 チャプター完了",
            GuideScreenView.title(false, GuideScreenView.TUTORIAL_COMPLETE, 6, chapter));
    }
}
