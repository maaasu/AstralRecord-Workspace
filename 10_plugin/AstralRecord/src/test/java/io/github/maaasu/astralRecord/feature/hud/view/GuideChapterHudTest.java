package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.boss.service.BossChallengeService;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCondition;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.hud.model.QuestHudLayout;
import io.github.maaasu.astralRecord.feature.hud.model.QuestHudLayout.Kind;
import io.github.maaasu.astralRecord.feature.hud.model.QuestHudLayout.Row;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.quest.service.QuestService;
import io.github.maaasu.astralRecord.feature.quest.service.QuestService.HudObjective;
import io.github.maaasu.astralRecord.feature.quest.service.QuestService.HudQuest;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GuideChapterHudTest {
    @Test
    void hudAdvancesToTheFirstIncompleteStepOfEachUnlockedChapter() {
        var guide = mock(GuideService.class);
        var pack = mock(ResourcePackService.class);
        var player = mock(Player.class);
        var ast = mock(AstPlayer.class, RETURNS_DEEP_STUBS);
        var uuid = UUID.randomUUID();
        var account = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(ast.getBukkit()).thenReturn(player);
        when(ast.getAccount().getUuid()).thenReturn(account);
        when(ast.getAccount().getMode()).thenReturn(AccountMode.PLAYER);
        when(pack.hasJavaQuestHud(uuid)).thenReturn(true);
        when(pack.hasJavaGuideHud(uuid)).thenReturn(true);
        when(guide.isGuideDisplayEnabled(ast)).thenReturn(true);
        when(guide.isFirstChapterCompleted(account)).thenReturn(true);
        when(guide.isInitialGuideOpened(account)).thenReturn(true);
        when(guide.resolveText(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        var report = new GuideStep("report", "報告する", List.of(), new GuideCondition(GuideConditionType.QUEST_COMPLETED, null), null);
        var learn = new GuideStep("learn", "習得する", List.of(), new GuideCondition(GuideConditionType.SKILL_LEARNED, null), null);
        var bind = new GuideStep("bind", "設定する", List.of(), new GuideCondition(GuideConditionType.SKILL_BOUND, null), null);
        var cast = new GuideStep("cast", "アストラルエッジを発動する", List.of(),
            new GuideCondition(GuideConditionType.SKILL_CAST, null), null);
        var second = new GuideEntry(3, GuideEntry.SECOND_CHAPTER_ID, "beginner", 20, "村長の依頼",
            null, null, List.of(learn, bind, cast, report));
        var enhance = new GuideStep("enhance", "武器を強化する", List.of(),
            new GuideCondition(GuideConditionType.ORB_USED, null), null);
        var third = new GuideEntry(3, GuideEntry.THIRD_CHAPTER_ID, "beginner", 30, "武器を強化しよう",
            null, null, List.of(enhance));
        var unlock = new GuideStep("unlock", "メディテーションを解放する", List.of(),
            new GuideCondition(GuideConditionType.SKILLTREE_NODE_UNLOCKED, "1047"), null);
        var fourth = new GuideEntry(3, GuideEntry.FOURTH_CHAPTER_ID, "beginner", 40, "スキルツリーで冒険者を育てよう",
            null, null, List.of(unlock));
        var changeClass = new GuideStep("change_class", "転職する", List.of(),
            new GuideCondition(GuideConditionType.CLASS_CHANGED, "swordsman"), null);
        var sixth = new GuideEntry(3, GuideEntry.SIXTH_CHAPTER_ID, "beginner", 60, "自分に合った職業に転職しよう",
            null, null, List.of(changeClass));
        var clearRuins = new GuideStep("clear_moss_tomb_ruins", "遺跡を踏破する", List.of(),
            new GuideCondition(GuideConditionType.DUNGEON_CLEARED, "middle_earth_ruins"), null);
        var seventh = new GuideEntry(3, GuideEntry.SEVENTH_CHAPTER_ID, "beginner", 70, "モス・トゥームの地下遺跡に挑もう",
            null, null, List.of(clearRuins));
        when(guide.getById(seventh.id())).thenReturn(seventh);
        when(guide.nextIncompleteStep(account, seventh)).thenReturn(clearRuins);
        when(guide.getById(sixth.id())).thenReturn(sixth);
        when(guide.nextIncompleteStep(account, sixth)).thenReturn(changeClass);
        when(guide.getById(second.id())).thenReturn(second);
        when(guide.getById(third.id())).thenReturn(third);
        when(guide.getById(fourth.id())).thenReturn(fourth);
        when(guide.nextIncompleteStep(account, fourth)).thenReturn(unlock);
        when(guide.nextIncompleteStep(account, third)).thenReturn(enhance);
        when(guide.nextIncompleteStep(account, second)).thenReturn(cast);
        when(guide.completedStepCount(account, second)).thenReturn(2);

        try (var cache = mockStatic(AstPlayerCache.class); var view = mockConstruction(PlayerHudView.class)) {
            cache.when(() -> AstPlayerCache.get(player)).thenReturn(ast);
            var hud = new PlayerHudService(null, null, null, null, mock(PlayerSettingService.class), null,
                mock(BossChallengeService.class), null, null, pack);
            hud.setQuestService(mock(QuestService.class));
            hud.setGuideHud(guide, (ignored, step) -> null);
            var renderer = ArgumentCaptor.<Function<Player, Component>>captor();
            verify(view.constructed().getFirst()).setQuestHudRenderer(renderer.capture());
            var format = QuestHudGlyphs.Format.CHAPTER_V3;
            var secondHud = QuestHudGlyphs.render(QuestHudGlyphs.guideRows(2, second.title(), 2, 4, 3, cast.text(), format), format);
            assertEquals(secondHud, renderer.getValue().apply(player));

            when(guide.nextIncompleteStep(account, second)).thenReturn(null);
            assertEquals(Component.empty(), renderer.getValue().apply(player));
            when(guide.isThirdChapterUnlocked(account)).thenReturn(true);
            var thirdHud = QuestHudGlyphs.render(QuestHudGlyphs.guideRows(3, third.title(), 0, 1, 1, enhance.text(), format), format);
            assertEquals(thirdHud, renderer.getValue().apply(player));

            when(guide.nextIncompleteStep(account, third)).thenReturn(null);
            assertEquals(Component.empty(), renderer.getValue().apply(player));
            when(guide.isFourthChapterUnlocked(account)).thenReturn(true);
            var fourthHud = QuestHudGlyphs.render(QuestHudGlyphs.guideRows(4, fourth.title(), 0, 1, 1, unlock.text(), format), format);
            assertEquals(fourthHud, renderer.getValue().apply(player));

            when(guide.nextIncompleteStep(account, fourth)).thenReturn(null);
            assertEquals(Component.empty(), renderer.getValue().apply(player));
            when(guide.isSixthChapterUnlocked(account)).thenReturn(true);
            var sixthHud = QuestHudGlyphs.render(
                QuestHudGlyphs.guideRows(6, sixth.title(), 0, 1, 1, changeClass.text(), format), format);
            assertEquals(sixthHud, renderer.getValue().apply(player));

            when(guide.nextIncompleteStep(account, sixth)).thenReturn(null);
            assertEquals(Component.empty(), renderer.getValue().apply(player));
            when(guide.isSeventhChapterUnlocked(account)).thenReturn(true);
            var seventhHud = QuestHudGlyphs.render(
                QuestHudGlyphs.guideRows(7, seventh.title(), 0, 1, 1, clearRuins.text(), format), format);
            assertEquals(seventhHud, renderer.getValue().apply(player));
            when(guide.nextIncompleteStep(account, seventh)).thenReturn(null);
            assertEquals(Component.empty(), renderer.getValue().apply(player));
        }
    }

    @Test
    void showsChapterNumberAndProgressSeparatelyFromTheCurrentStepAndItsAction() {
        var rows = QuestHudGlyphs.guideRows("グラスボアを1体倒そう", 2, 6, 3, "バンドルをホットバーへ");
        assertEquals(List.of(new Row(Kind.GUIDE_TITLE, "第1章 グラスボアを1体倒そう", "2/6", -1),
            new Row(Kind.GUIDE_ACTION, "次のステップ 3", "", -1),
            new Row(Kind.GUIDE_CONTINUATION, "バンドルをホットバーへ", "", -1)), rows);
        assertTrue(QuestHudGlyphs.guideRows("章", -1, 6, 1, "操作").isEmpty());
        assertTrue(QuestHudGlyphs.guideRows("章", 6, 6, 6, "操作").isEmpty());
        var nextChapter = QuestHudGlyphs.guideRows(2, "章", 1, 2, 2, "操作", QuestHudGlyphs.Format.CHAPTER_V3);
        assertEquals(new Row(Kind.GUIDE_TITLE, "第2章 章", "1/2", -1), nextChapter.getFirst());
    }

    @Test
    void preservesQuestValuesAndOverflowWhenGuideTextWraps() {
        var guide = QuestHudGlyphs.guideRows("とても長い章タイトル".repeat(4), 1, 6, 4,
            "雑貨商ミナで簡素な武器を買う\n(12, 34, 56)");
        assertEquals(5, guide.size());
        assertEquals("次のステップ 4", guide.get(2).label());
        assertEquals("(12, 34, 56)", guide.getLast().label());
        var goals = IntStream.range(0, 8).mapToObj(i -> new HudObjective("草花" + i, 1, 2)).toList();
        List<HudQuest> quests = List.of(new HudQuest("採集", goals, null), new HudQuest("調査", goals, null));
        var questRows = QuestHudLayout.rows(quests, QuestHudLayout.MAX_ROWS - guide.size());
        assertEquals(10, guide.size() + questRows.size());
        assertEquals("1/2", questRows.get(1).value());
        assertEquals(Kind.OVERFLOW, questRows.getLast().kind());
        assertEquals(10, QuestHudLayout.rows(quests).size());
    }

    @Test
    void encodesNewGuideAndShadowBitsOnlyOnCapableConnections() {
        var guide = QuestHudGlyphs.guideRows("案内", 1, 6, 2, "メール");
        var modern = QuestHudGlyphs.render(guide, true);
        assertTrue(modern.children().stream().anyMatch(c -> isText(c) && (c.color().blue() & 16) != 0
            && c.shadowColor() != null && (c.shadowColor().value() & 48) == 48));
        var quest = List.of(new Row(Kind.TITLE, "依頼", "", -1));
        var legacy = QuestHudGlyphs.render(quest, false);
        assertTrue(legacy.children().stream().filter(GuideChapterHudTest::isText)
            .allMatch(c -> (c.color().blue() & 48) == 0 && (c.shadowColor().value() & 48) == 0));
        assertTrue(QuestHudLayout.bedrockText(quest).contains("依頼"));
        assertEquals(" ", QuestHudLayout.bedrockText(List.of()));
    }

    private static boolean isText(Component component) {
        return component.color() != null && component.color().red() >= 180 && component.color().red() < 220;
    }
}
