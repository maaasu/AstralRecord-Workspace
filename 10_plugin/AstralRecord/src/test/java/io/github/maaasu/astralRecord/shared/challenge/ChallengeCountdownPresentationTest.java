package io.github.maaasu.astralRecord.shared.challenge;

import org.junit.jupiter.api.Test;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.mockito.ArgumentCaptor;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import java.time.Duration;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ChallengeCountdownPresentationTest {
    /**
     * 名称の既存色と制御文字を除去し、指定色を妨げず20コードポイントに制限する。
     */
    @Test
    void normalizesNameBeforeApplyingChallengeColor() {
        assertEquals("セレネア", ChallengeCountdownPresentation.normalizeName("§x§f§f§0§0§0§0&lセレネア\n"));
        assertEquals("あ".repeat(19) + "…", ChallengeCountdownPresentation.normalizeName("あ".repeat(25)));
        assertEquals("あいう", ChallengeCountdownPresentation.normalizeName("あ\u200bいう"));
    }

    /**
     * Java名前font未収録のコードポイントを安全に置換し、通常の日本語名と省略記号を保つ。
     */
    @Test
    void replacesUnsupportedNameGlyphs() {
        assertEquals("セレネア…?", ChallengeCountdownPresentation.fontName("セレネア…😀"));
    }

    /**
     * 旧パックは専用文字と音を使わず、JE/BE対応時だけ専用表示と短音を送る。
     */
    @Test
    void routesOnlySupportedConnectionsToCustomPresentation() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(null, 0, 0, 0));
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            ChallengeCountdownPresentation.show(player, "§cセレネア", true, 3, false, false);
        }
        verify(player).playSound(any(Location.class), eq("minecraft:block.note_block.hat"), eq(SoundCategory.PLAYERS), eq(.8F), eq(1.2F));
        ArgumentCaptor<Title> title = ArgumentCaptor.forClass(Title.class);
        verify(player).showTitle(title.capture());
        assertEquals("セレネア", PlainTextComponentSerializer.plainText().serialize(title.getValue().subtitle()));
        assertEquals(0xF3C970, title.getValue().subtitle().color().value());
        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "セレネア", true, 3, true, false);
        verify(player).showTitle(title.capture());
        assertEquals(Key.key("astralrecord:challenge_countdown"), title.getValue().title().font());
        verify(player).playSound(any(Location.class), eq("astralrecord:challenge.countdown.three"), eq(SoundCategory.PLAYERS), eq(.8F), eq(1F));
        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "星の遺跡", false, 0, false, true);
        verify(player).showTitle(title.capture());
        assertEquals("arcd1:d:0", PlainTextComponentSerializer.plainText().serialize(title.getValue().title()));
        assertEquals(0x71E1DA, title.getValue().subtitle().color().value());
        verify(player).playSound(any(Location.class), eq("astralrecord:challenge.countdown.start"), eq(SoundCategory.PLAYERS), eq(.8F), eq(1F));
        ChallengeCountdownPresentation.clear(player);
    }

    /**
     * 対応済みのJava版は一回のタイトルで図を送り、図が未準備の場合は数字の位置を保つ。
     */
    @Test
    void usesTheSamePlaqueWithOrWithoutTheMapOnSupportedJava() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(null, 0, 0, 0));
        Component map = Component.text("\uE200\uE0FF").font(Key.key("astralrecord:dungeon_generation"));

        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 3, true, false, true, map);
        ArgumentCaptor<Title> shown = ArgumentCaptor.forClass(Title.class);
        verify(player, times(1)).showTitle(shown.capture());
        Title title = shown.getValue();
        assertEquals(Key.key("astralrecord:challenge_entry"), title.title().font());
        assertEquals(map.font(Key.key("astralrecord:challenge_entry_map")), title.title().children().get(1));
        assertEquals(Key.key("astralrecord:challenge_countdown_name"), title.subtitle().font());
        assertEquals(Duration.ZERO, title.times().fadeIn());
        assertEquals(Duration.ofMillis(2750), title.times().stay());
        verify(player, times(1)).playSound(any(Location.class), eq("astralrecord:challenge.countdown.three"),
                eq(SoundCategory.PLAYERS), eq(.8F), eq(1F));
        ChallengeCountdownPresentation.clear(player);
        verify(player, times(1)).clearTitle();

        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 3, true, false, true, null);
        verify(player).showTitle(shown.capture());
        Title noMap = shown.getValue();
        assertEquals(title.title().children(java.util.List.of()), noMap.title().children(java.util.List.of()));
        assertEquals(1, noMap.title().children().size());
        assertEquals(title.subtitle(), noMap.subtitle());
        assertEquals(title.times(), noMap.times());

        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 3, true, false, true, Component.empty());
        verify(player).showTitle(shown.capture());
        assertEquals(noMap, shown.getValue());

        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 3, true, false, false, map);
        verify(player).showTitle(shown.capture());
        assertEquals(Key.key("astralrecord:challenge_countdown"), shown.getValue().title().font());
        assertEquals(Duration.ofSeconds(1), shown.getValue().times().stay());

        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 3, false, true, false, map);
        verify(player).showTitle(shown.capture());
        assertEquals("arcd1:d:3", PlainTextComponentSerializer.plainText().serialize(shown.getValue().title()));
        assertEquals(Duration.ofSeconds(1), shown.getValue().times().stay());
        ChallengeCountdownPresentation.clear(player);
    }

    /**
     * ボス戦と開始時の主行には地図を付けず、挑戦名は副行へ送る。
     */
    @Test
    void bossAndStartNeverSendTheMapFont() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(null, 0, 0, 0));
        Component map = Component.text("\uE200\uE0FF").font(Key.key("astralrecord:dungeon_generation"));
        ArgumentCaptor<Title> shown = ArgumentCaptor.forClass(Title.class);

        ChallengeCountdownPresentation.show(player, "月の試練", true, 2, true, false, true, map);
        verify(player).showTitle(shown.capture());
        assertEquals(Key.key("astralrecord:challenge_entry"), shown.getValue().title().font());
        assertEquals(1, shown.getValue().title().children().size());

        clearInvocations(player);
        ChallengeCountdownPresentation.show(player, "石の遺跡", false, 0, true, false, true, map);
        verify(player).showTitle(shown.capture());
        assertEquals(Key.key("astralrecord:challenge_entry"), shown.getValue().title().font());
        assertEquals(1, shown.getValue().title().children().size());
        assertEquals("石の遺跡", PlainTextComponentSerializer.plainText().serialize(shown.getValue().subtitle()));
        assertEquals(Duration.ofSeconds(1), shown.getValue().times().stay());
        verify(player, times(1)).playSound(any(Location.class), eq("astralrecord:challenge.countdown.start"),
                eq(SoundCategory.PLAYERS), eq(.8F), eq(1F));
        ChallengeCountdownPresentation.clear(player);
    }

    /**
     * 中断は表示と全短音を一度回収し、開始音を予約したり二重clearしたりしない。
     */
    @Test
    void cancelsPresentationWithoutSchedulingLateStartSound() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(null, 0, 0, 0));
        ChallengeCountdownPresentation.show(player, "セレネア", true, 2, true, false);
        clearInvocations(player);
        ChallengeCountdownPresentation.clear(player);
        ChallengeCountdownPresentation.clear(player);
        verify(player, times(1)).clearTitle();
        verify(player, times(5)).stopSound(anyString(), eq(SoundCategory.PLAYERS));
        verify(player, never()).playSound(any(Location.class), anyString(), any(SoundCategory.class), anyFloat(), anyFloat());
    }
}
