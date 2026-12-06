package dev.astralrecord.dev2.core;

import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class LoginBonusLabelsTest {
    @Test public void fullRewardDestinationExplainsHowToRetryWithoutMaskingOtherFailures() throws Exception {
        String noSpace = LoginBonusActions.claimFailureMessage("reward_no_space");
        var messages = dev.astralrecord.dev2.shared.text.MessageCatalog.load(java.nio.file.Path.of("."), "");
        String playerText = PlainTextComponentSerializer.plainText().serialize(messages.component("ja", noSpace));
        assertEquals("報酬を受け取る空きがありません。バッグを整理してから受け取ってください。", playerText);
        assertEquals("request_pending", LoginBonusActions.claimFailureMessage("reward_pending"));
        assertEquals("P_5074", LoginBonusActions.claimFailureMessage("read_only"));
        assertEquals("P_5074", LoginBonusActions.claimFailureMessage(null));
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
