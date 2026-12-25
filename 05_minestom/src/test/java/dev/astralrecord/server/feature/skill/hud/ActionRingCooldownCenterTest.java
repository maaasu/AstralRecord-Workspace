package dev.astralrecord.server.feature.skill.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.server.core.ServerResourcePack;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

final class ActionRingCooldownCenterTest {
    private static final String SHA1 = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void settingsDefaultsAndBedrockAvailability() {
        assertEquals("OFF", PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_DISPLAY.initial());
        assertFalse(PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_DISPLAY.bedrockAvailable());
        assertTrue(PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_OPACITY.isPercentage());
        assertEquals("40", PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_OPACITY.initial());
        assertFalse(PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_OPACITY.bedrockAvailable());
    }

    @Test
    void renderCenterEncodesMarker232AndOpacityStep() {
        var entries = List.of(new ActionRingCooldownGlyphs.Entry(0, 40, 100, true));
        assertEquals(Component.empty(), ActionRingCooldownGlyphs.renderCenter(entries, 0));

        assertEquals(4, ActionRingCooldownGlyphs.centerOpacityStep(1));
        assertEquals(4, ActionRingCooldownGlyphs.centerOpacityStep(11));
        assertTrue(ActionRingCooldownGlyphs.centerOpacityStep(1) / 31.0 >= 0.1);
        assertEquals(12, ActionRingCooldownGlyphs.centerOpacityStep(40));
        assertEquals(31, ActionRingCooldownGlyphs.centerOpacityStep(100));
        assertEquals(31, ActionRingCooldownGlyphs.centerOpacityStep(150));

        Component rendered = ActionRingCooldownGlyphs.renderCenter(entries, 40);
        int expectedStep = ActionRingCooldownGlyphs.centerOpacityStep(40);
        assertTrue(expectedStep >= 4 && expectedStep <= 31);

        boolean sawHub = false;
        boolean sawDigit = false;
        for (Component child : rendered.children()) {
            if (!(child instanceof TextComponent text) || text.color() == null) continue;
            TextColor color = text.color();
            if (color.red() == 0xFF && color.green() == 0xFF && color.blue() == 0xFF) continue;
            assertEquals(232, color.red());
            assertEquals(expectedStep, color.blue() >> 3);
            int layer = color.blue() & 7;
            if (color.green() == 8 && layer == 0) sawHub = true;
            if (layer == 1) sawDigit = true;
        }
        assertTrue(sawHub);
        assertTrue(sawDigit);
    }

    @Test
    void packFeaturesDifferentiateVersion2AndVersion3() {
        JsonObject v2 = new JsonObject();
        v2.addProperty("sha1", SHA1);
        v2.addProperty("actionRingCooldownHud", "2");
        var featuresV2 = ServerResourcePack.features(SHA1, v2);
        assertTrue(featuresV2.actionRingCooldown());
        assertEquals("", featuresV2.actionRingCooldownCenterSha1());

        JsonObject v3 = new JsonObject();
        v3.addProperty("sha1", SHA1);
        v3.addProperty("actionRingCooldownHud", "3");
        var featuresV3 = ServerResourcePack.features(SHA1, v3);
        assertTrue(featuresV3.actionRingCooldown());
        assertEquals(SHA1, featuresV3.actionRingCooldownCenterSha1());
    }
}
