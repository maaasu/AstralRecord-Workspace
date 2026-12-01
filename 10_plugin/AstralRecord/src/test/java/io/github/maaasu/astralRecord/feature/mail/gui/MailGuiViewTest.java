package io.github.maaasu.astralRecord.feature.mail.gui;

import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.mail.model.MailEntry;
import io.github.maaasu.astralRecord.feature.mail.model.MailFilter;
import io.github.maaasu.astralRecord.feature.mail.model.MailReward;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailGuiViewTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 12, 0);
    private static final MailReward REWARD = new MailReward("sample_material", "material", 2);
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    @Test
    void ordersSectionsAndFormatsColoredBodyAndReward() {
        var mail = mail("&c本文の一行目\n\n次の段落", NOW.plusDays(3), true, false, false, List.of(REWARD));
        var item = DesignTestFixtures.item(REWARD.itemId(), "&b紅石", ItemCategory.MATERIAL, 64);

        List<Component> lore = MailGuiView.createMailLore(mail, NOW, id -> item);

        assertEquals(
            List.of("メール情報", "本文", "添付報酬", "操作"),
            lore.stream().map(PLAIN::serialize).filter(line -> line.startsWith("❖ "))
                .map(line -> line.substring(2, line.indexOf("  "))).toList()
        );
        assertEquals(NamedTextColor.RED, lineContaining(lore, "本文の一行目").color());
        assertEquals("本文の一行目", PLAIN.serialize(lineContaining(lore, "本文の一行目")));
        assertTrue(LEGACY.serialize(lineContaining(lore, "未読")).contains("&e&l未読"));
        assertEquals(" ▸ 受信日 2026/11/29 12:00", PLAIN.serialize(lineContaining(lore, "受信日")));
        assertEquals(" ▸ 紅石 ×2", PLAIN.serialize(lineContaining(lore, "紅石")));
        assertTrue(PLAIN.serialize(SkillLore.decorateMaterials(
            lineContaining(lore, "紅石"), Component.text("素材字形"), variant -> Component.empty()
        )).contains("素材字形"));
        assertTrue(PLAIN.serialize(lineContaining(lore, "左クリック")).contains("報酬を受け取る"));
        assertTrue(PLAIN.serialize(lineContaining(lore, "ドロップキー")).contains("一覧から削除"));
    }

    @Test
    void highlightsDeadlineAtSeventyTwoHours() {
        var within = mail("", NOW.plusDays(3), false, false, false, List.of());
        var outside = mail("", NOW.plusDays(3).plusSeconds(1), false, false, false, List.of());

        String withinLine = LEGACY.serialize(lineContaining(MailGuiView.createMailLore(within, NOW, id -> null), "期限"));
        String outsideLine = LEGACY.serialize(lineContaining(MailGuiView.createMailLore(outside, NOW, id -> null), "期限"));

        assertTrue(withinLine.contains("&c2026/12/03 12:00"));
        assertFalse(outsideLine.contains("&c2026/12/03 12:00"));
    }

    @Test
    void omitsEmptySectionsAndShowsReadOnlyActionWithoutRewards() {
        var mail = mail("   ", null, true, true, false, List.of());

        List<Component> lore = MailGuiView.createMailLore(mail, NOW, id -> null);
        List<String> lines = lore.stream().map(PLAIN::serialize).toList();

        assertFalse(lines.stream().anyMatch(line -> line.contains("期限") || line.startsWith("❖ 本文")
            || line.startsWith("❖ 添付報酬")));
        assertEquals("左クリック: 既読にする", PLAIN.serialize(lineContaining(lore, "左クリック")));
    }

    @Test
    void marksReadAndReceiveOnReadRewardsWithoutDisplayingUnknownId() {
        var received = mail("", null, true, true, false, List.of(REWARD));
        var readOnly = mail("", null, false, true, false, List.of(REWARD));

        Component receivedReward = lineContaining(MailGuiView.createMailLore(received, NOW, id -> null), "不明な報酬");
        Component readOnlyReward = lineContaining(MailGuiView.createMailLore(readOnly, NOW, id -> null), "不明な報酬");

        assertEquals(" ▸ 不明な報酬 ×2（受け取り済み）", PLAIN.serialize(receivedReward));
        assertEquals(" ▸ 不明な報酬 ×2", PLAIN.serialize(readOnlyReward));
    }

    @Test
    void doesNotMarkRemainingAttachmentsReceivedAfterWebCurrencyClaim() {
        var mail = mail("", null, true, false, true, List.of(REWARD));

        List<Component> lore = MailGuiView.createMailLore(mail, NOW, id -> null);

        assertEquals(" ▸ 不明な報酬 ×2", PLAIN.serialize(lineContaining(lore, "不明な報酬")));
        assertTrue(lore.stream().map(PLAIN::serialize).anyMatch(line -> line.contains("Webで受け取り済み")));
    }

    @Test
    void displaysSelectedFilterAndSwitchAction() {
        List<String> lore = MailGuiView.createFilterLore(MailFilter.UNREAD).stream().map(PLAIN::serialize).toList();

        assertEquals(List.of(" ▸ 現在の選択 未読", "クリックで切り替え"), lore);
    }

    private static MailEntry mail(
        String body, LocalDateTime expiresAt, boolean receiveOnRead, boolean read, boolean currencyClaimed,
        List<MailReward> rewards
    ) {
        return new MailEntry("sample_mail", "PAPER", null, "お知らせ", body, NOW.minusDays(1), expiresAt,
            receiveOnRead, rewards, read, read ? NOW : null, currencyClaimed);
    }

    private static Component lineContaining(List<Component> lore, String text) {
        return lore.stream().filter(line -> PLAIN.serialize(line).contains(text)).findFirst().orElseThrow();
    }
}
