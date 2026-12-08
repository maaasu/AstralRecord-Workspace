package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.VictorySummary;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public class ChallengeVictoryNoticeTest {
    @Test public void showsTheSameFixedRosterInChatButKeepsTheNearbyBedrockPlaqueIndividual() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var result = new VictorySummary(17, Map.of(first, 400.0, second, 100.0), Map.of(second, 1),
                Map.of(first, 20.0), Map.of(second, 30.0), java.util.List.of(
                        new dev.astralrecord.dev2.feature.challenge.ChallengeRuns.ResultMember(first, "ユリア#1"),
                        new dev.astralrecord.dev2.feature.challenge.ChallengeRuns.ResultMember(second, "ロア#2")));
        var plain = PlainTextComponentSerializer.plainText();
        var text = plain.serialize(ChallengeVictoryNotice.render(messages, "ja", true, "モルグラス", result, first));
        org.junit.Assert.assertTrue(text.contains("パーティー合計: 与ダメージ 500 / 被ダメージ 30 / 回復 20"));
        org.junit.Assert.assertTrue(text.contains("1位 ユリア#1（死亡 0回）"));
        org.junit.Assert.assertTrue(text.contains("2位 ロア#2（死亡 1回）"));
        org.junit.Assert.assertTrue(text.contains("与ダメージ 400（80.0%）"));
        assertEquals(text, plain.serialize(ChallengeVictoryNotice.render(messages, "ja", true, "モルグラス", result, second)));
        var plaque = plain.serialize(ChallengeVictoryNotice.plaque(messages, "ja", true, "モルグラス", result, second, 15));
        org.junit.Assert.assertTrue(plaque.contains("あなたの与ダメージ: 100"));
        org.junit.Assert.assertFalse(plaque.contains("ユリア"));
        var pages = ChallengeVictoryNotice.plaqueBook(messages, "ja", true, "モルグラス", result, second, 15,
                java.util.List.of(net.kyori.adventure.text.Component.text("ロアの報酬")));
        var reward = plain.serialize(pages.apply(12));
        var member = plain.serialize(pages.apply(9));
        org.junit.Assert.assertTrue(reward.contains("ロアの報酬"));
        org.junit.Assert.assertTrue(member.contains("パーティー戦績 (1/2)"));
        org.junit.Assert.assertTrue(member.contains("1位 ユリア#1"));
        org.junit.Assert.assertFalse(member.contains("ロアの報酬"));
        org.junit.Assert.assertTrue(member.contains("帰還まで 9秒"));
        assertEquals(6L, member.lines().count());
    }

    @Test public void rewardPagesKeepSixLinesAndFollowTheSameReturnCountdown() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var user = UUID.randomUUID();
        var result = new VictorySummary(12, Map.of(), Map.of(), Map.of(), Map.of(), java.util.List.of());
        var rows = java.util.List.<net.kyori.adventure.text.Component>of(net.kyori.adventure.text.Component.text("報酬1"),
                net.kyori.adventure.text.Component.text("報酬2"), net.kyori.adventure.text.Component.text("報酬3"),
                net.kyori.adventure.text.Component.text("報酬4"));
        var plain = PlainTextComponentSerializer.plainText();
        var pages = ChallengeVictoryNotice.plaqueBook(messages, "ja", true, "試験", result, user, 15, rows);
        var start = plain.serialize(pages.apply(15));
        var page1 = plain.serialize(pages.apply(11));
        var page2 = plain.serialize(pages.apply(7));
        org.junit.Assert.assertFalse(start.contains("報酬1"));
        org.junit.Assert.assertTrue(page1.contains("今回の報酬 (1/2)"));
        org.junit.Assert.assertTrue(page1.contains("報酬3"));
        org.junit.Assert.assertFalse(page1.contains("報酬4"));
        org.junit.Assert.assertTrue(page2.contains("今回の報酬 (2/2)"));
        org.junit.Assert.assertTrue(page2.contains("帰還まで 7秒"));
        org.junit.Assert.assertFalse(page2.contains("報酬1"));
        assertEquals(6L, page1.lines().count());
        assertEquals(6L, page2.lines().count());
        var settled = ChallengeVictoryNotice.plaqueBook(messages, "ja", false, "墓所", result, user, 15,
                java.util.List.of(net.kyori.adventure.text.Component.text("クリア報酬A")),
                java.util.List.of(net.kyori.adventure.text.Component.text("確定ドロップB")));
        var drop = plain.serialize(settled.apply(11));
        var clear = plain.serialize(settled.apply(7));
        org.junit.Assert.assertTrue(drop.contains("確定済みの討伐報酬 (1/1)"));
        org.junit.Assert.assertTrue(drop.contains("確定ドロップB"));
        org.junit.Assert.assertFalse(drop.contains("クリア報酬A"));
        org.junit.Assert.assertTrue(clear.contains("クリア報酬A"));
        assertEquals(6L, drop.lines().count());
    }

    @Test public void formatsPackIndependentResultForEachPlayerWithoutMixingTheirDamage() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var sender = UUID.randomUUID();
        var result = new VictorySummary(17, Map.of(sender, 123.5), Map.of(sender, 2), Map.of(sender, 42.5), Map.of(sender, 33.5), java.util.List.of());
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals("[AstralRecord] モルグラス を討伐しました。討伐時間: 17 秒\nあなたの与ダメージ: 123.5\nあなたの被ダメージ: 33.5\nあなたの回復量: 42.5\nあなたの死亡回数: 2 回",
                plain.serialize(ChallengeVictoryNotice.render(messages, "ja", true, "&aモルグラス", result, sender)));
        assertEquals("[AstralRecord] 墓所 をクリアしました。所要時間: 17 秒\nあなたの与ダメージ: 0\nあなたの被ダメージ: 0\nあなたの回復量: 0\nあなたの死亡回数: 0 回",
                plain.serialize(ChallengeVictoryNotice.render(messages, "ja", false, "墓所", result, UUID.randomUUID())));
    }
}
