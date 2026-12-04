package dev.astralrecord.dev2.feature.login;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.junit.Test;

public final class LoginPresentationTest {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final class Recorder implements Audience {
        final List<String> events = new ArrayList<>();
        final List<Component> messages = new ArrayList<>();
        @Override public void sendMessage(Component component) {
            messages.add(component);
            events.add(PLAIN.serialize(component));
        }
        @Override public void showTitle(Title title) { events.add("タイトル " + PLAIN.serialize(title.title())); }
        @Override public void clearTitle() { events.add("解除"); }
    }

    @Test public void normalLoginUsesActualCharacterAndElapsedTime() throws Exception {
        LoginPresentation login = new LoginPresentation(Path.of("."));
        Recorder player = new Recorder();
        var attempt = login.begin(player, UUID.randomUUID(), "ja", 1_000_000L);
        JsonObject job = new JsonObject();
        job.addProperty("shortName","&b剣"); job.addProperty("maxLevel", 100);
        Component label = login.accountLabel("ja","&a旅人{0}", 3, 0,"剣士",100,job);
        login.complete(attempt,label,true, component -> player.events.add("全体 " + PLAIN.serialize(component)), 126_000_000L);
        login.unread(player,"ja",2);
        login.complete(attempt,label,true, component -> fail("重複通知"), 150_000_000L);
        assertEquals(List.of(
            "[AstralRecord] プレイヤーデータをロード中です。完了までその場でお待ちください。",
            "タイトル プレイヤーデータロード中",
            "全体 [+] [Dev2] [剣 Lv.max] &a旅人{0}#3 が冒険の世界へ降り立ちました。",
            "解除",
            "[AstralRecord] プレイヤーデータのロードが完了しました。 (125ms)",
            "[AstralRecord] 本サーバーでプレイする場合は公式webサイトの利用規約に同意したこととなります。まだ確認していない場合は、確認してください。https://astralrecord.com/",
            "[AstralRecord] 同IPアカウントのログインを確認しています。サブアカウントである場合は禁止されているため、監視を行う場合があります。心当たりがない場合は、管理者へ報告ください。",
            "[AstralRecord] 未読メールが2件あります。クリックするか /menu mail を入力してメールを開けます。"), player.events);
    }

    @Test public void unreadNoticeRunsMailMenuCommandOnlyForPositiveCount() throws Exception {
        var login = new LoginPresentation(Path.of("."));
        var player = new Recorder();
        login.unread(player, "ja", 0);
        assertTrue(player.messages.isEmpty());

        login.unread(player, "ja", 3);
        assertEquals(List.of("[AstralRecord] 未読メールが3件あります。クリックするか /menu mail を入力してメールを開けます。"), player.events);
        var notice = player.messages.getFirst();
        assertNull(notice.clickEvent());
        assertEquals(ClickEvent.runCommand("/menu mail"), notice.children().getLast().clickEvent());
    }

    @Test public void optionalDataAndFailuresDoNotInventSuccessfulEvents() throws Exception {
        LoginPresentation login = new LoginPresentation(Path.of("."));
        Recorder player = new Recorder();
        var attempt = login.begin(player,UUID.randomUUID(),"en",0);
        Component label = login.accountLabel("en","管理",0,2,"不要",1,null);
        assertEquals("[Dev2] 管理#0",PLAIN.serialize(label));
        login.complete(attempt,label,null, ignored -> {}, 1);
        int size = player.events.size();
        login.unread(player,"en",0);
        assertEquals(size,player.events.size());
        assertFalse(player.events.toString().contains("同IP"));
        for (var status : List.of(CharacterLoad.Status.USER_NOT_FOUND, CharacterLoad.Status.NO_SELECTION,
                CharacterLoad.Status.SELECTED_UNAVAILABLE, CharacterLoad.Status.OWNER_MISMATCH)) {
            Recorder other = new Recorder();
            var failed = login.begin(other,UUID.randomUUID(),"ja",0);
            login.failed(failed,status);
            login.complete(failed,label,false, ignored -> fail("未完了を全体通知"), 1);
            assertTrue(other.events.contains("解除"));
            assertFalse(other.events.toString().contains("規約"));
            assertFalse(other.events.toString().contains("完了しました"));
        }
        Recorder gone = new Recorder();
        var stale = login.begin(gone,UUID.randomUUID(),"ja",0);
        login.cancel(stale);
        login.complete(stale,label,false, ignored -> fail("切断後の通知"), 1);
        assertEquals(2,gone.events.size());
    }
}
