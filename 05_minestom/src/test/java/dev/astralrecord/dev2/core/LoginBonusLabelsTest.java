package dev.astralrecord.dev2.core;

import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class LoginBonusLabelsTest {
    @Test public void failuresReachTheSameCharacterWithoutReopeningAfterAnotherMenu() {
        var observed = new java.util.ArrayList<String>();
        var feedback = (Runnable) () -> observed.add("failure");
        var refresh = (Runnable) () -> observed.add("refresh");
        LoginBonusActions.deliverClaimFailure(() -> true, () -> false, feedback, refresh);
        assertEquals(java.util.List.of("failure"), observed);
        LoginBonusActions.deliverClaimFailure(() -> false, () -> true, feedback, refresh);
        assertEquals(java.util.List.of("failure"), observed);
        LoginBonusActions.deliverClaimFailure(() -> true, () -> true, feedback, refresh);
        assertEquals(java.util.List.of("failure", "failure", "refresh"), observed);
    }

    @Test public void fullRewardDestinationExplainsHowToRetryWithoutMaskingOtherFailures() throws Exception {
        String noSpace = LoginBonusActions.claimFailureMessage("reward_no_space");
        var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of("."), "");
        String playerText = PlainTextComponentSerializer.plainText().serialize(messages.component("ja", noSpace));
        assertEquals("報酬を受け取る空きがありません。バッグを整理してから受け取ってください。", playerText);
        assertEquals("request_pending", LoginBonusActions.claimFailureMessage("reward_pending"));
        assertEquals("P_5074", LoginBonusActions.claimFailureMessage("read_only"));
        assertEquals("P_5074", LoginBonusActions.claimFailureMessage(null));
    }

    @Test public void confirmedFridayStorageNoticeWorksWithAnOlderDictionary() throws Exception {
        var folder = java.nio.file.Files.createTempDirectory("login-bonus-locale");
        try {
            var dir = java.nio.file.Files.createDirectories(folder.resolve("config/lang"));
            var ja = dir.resolve("ja.json");
            java.nio.file.Files.writeString(ja, "{\"P_5940\":\"&8[&6AstralRecord&8]\"}");
            var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(folder, "");
            var plain = PlainTextComponentSerializer.plainText();
            assertEquals("[AstralRecord] ログインボーナスのフレイヤのオーブを2個ストレージに送りました。",
                    plain.serialize(LoginBonusActions.fridayStorageNotice(messages, "ja", JsonNull.INSTANCE, 2)));
            assertEquals("[AstralRecord] ログインボーナスのマスターのオーブを3個ストレージに送りました。",
                    plain.serialize(LoginBonusActions.fridayStorageNotice(messages, "ja", new JsonPrimitive("§dマスターのオーブ"), 3)));
        } finally {
            java.nio.file.Files.deleteIfExists(folder.resolve("config/lang/ja.json"));
            java.nio.file.Files.deleteIfExists(folder.resolve("config/lang"));
            java.nio.file.Files.deleteIfExists(folder.resolve("config"));
            java.nio.file.Files.deleteIfExists(folder);
        }
    }

    @Test public void ordinaryApiNullsDoNotLeakInternalRewardIds() {
        java.util.function.Function<String, Component> labels = key -> Component.text(switch (key) {
            case "currency_name_99a00001" -> "ルーンの金片";
            case "currency_name_astrald" -> "アストラルド";
            case "login_bonus_freya" -> "フレイヤのオーブ";
            default -> throw new AssertionError(key);
        });
        assertEquals(Component.text("ルーンの金片"), LoginBonusActions.rewardLabel("99a00001", JsonNull.INSTANCE, labels));
        assertEquals(Component.text("アストラルド"), LoginBonusActions.rewardLabel("99a00008", null, labels));
        assertEquals(Component.text("フレイヤのオーブ"), LoginBonusActions.rewardLabel("40a00002", new JsonPrimitive(""), labels));
        var override = LoginBonusActions.rewardLabel("99a00008", new JsonPrimitive("§dマスター名"), labels);
        assertEquals("マスター名", PlainTextComponentSerializer.plainText().serialize(override));
        assertEquals(NamedTextColor.LIGHT_PURPLE, override.color());
    }
}
