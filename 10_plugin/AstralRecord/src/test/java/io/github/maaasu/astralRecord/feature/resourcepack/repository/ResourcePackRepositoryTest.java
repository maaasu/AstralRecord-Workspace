package io.github.maaasu.astralRecord.feature.resourcepack.repository;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourcePackRepositoryTest {
    @Test
    void onlyExactJavaCapabilityEnablesDungeonGeneration() throws IOException {
        JsonObject javaPack = new JsonObject();
        javaPack.addProperty("sha1", "0123456789abcdef0123456789abcdef01234567");
        JsonObject bedrock = new JsonObject();
        bedrock.addProperty("dungeonGeneration", "1");
        JsonObject manifest = new JsonObject();
        manifest.add("java", javaPack);
        manifest.add("bedrock", bedrock);

        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dungeonGeneration());
        javaPack.add("dungeonGeneration", JsonNull.INSTANCE);
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dungeonGeneration());
        javaPack.addProperty("dungeonGeneration", 1);
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dungeonGeneration());
        javaPack.addProperty("dungeonGeneration", "2");
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dungeonGeneration());
        javaPack.addProperty("dungeonGeneration", "1");
        assertTrue(ResourcePackRepository.parseJavaPack(manifest.toString()).dungeonGeneration());
    }

    @Test
    void requiresTheJavaEntryMarkerAndItsTwoAssetCapabilities() throws IOException {
        JsonObject javaPack = new JsonObject();
        javaPack.addProperty("sha1", "0123456789abcdef0123456789abcdef01234567");
        JsonObject bedrock = new JsonObject();
        bedrock.addProperty("challengeEntry", "1");
        JsonObject manifest = new JsonObject();
        manifest.add("java", javaPack);
        manifest.add("bedrock", bedrock);

        javaPack.addProperty("challengeCountdown", "1");
        assertTrue(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeCountdown());
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
        javaPack.addProperty("challengeEntry", "1");
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
        javaPack.addProperty("dungeonGeneration", "1");
        javaPack.addProperty("challengeEntry", 1);
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
        javaPack.addProperty("challengeEntry", "2");
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
        javaPack.addProperty("challengeEntry", "1");
        assertTrue(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
        javaPack.remove("challengeCountdown");
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).challengeEntry());
    }

    /** パック非対応とみなす型・版を確認し、対応するJava宣言だけで表示を許可します。 */
    @Test
    void onlyExactJavaCapabilityEnablesDodgeChargesHud() throws IOException {
        JsonObject javaPack = new JsonObject();
        javaPack.addProperty("sha1", "0123456789abcdef0123456789abcdef01234567");
        JsonObject bedrock = new JsonObject();
        bedrock.addProperty("dodgeChargesHud", "2");
        JsonObject manifest = new JsonObject();
        manifest.add("java", javaPack);
        manifest.add("bedrock", bedrock);

        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dodgeChargesHud());
        javaPack.add("dodgeChargesHud", JsonNull.INSTANCE);
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dodgeChargesHud());
        javaPack.addProperty("dodgeChargesHud", 2);
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dodgeChargesHud());
        javaPack.addProperty("dodgeChargesHud", "1");
        assertFalse(ResourcePackRepository.parseJavaPack(manifest.toString()).dodgeChargesHud());
        javaPack.addProperty("dodgeChargesHud", "2");
        assertTrue(ResourcePackRepository.parseJavaPack(manifest.toString()).dodgeChargesHud());
    }

    @Test
    void recognizesOnlySupportedStringVersionsOfLocationHud() {
        assertEquals(0, ResourcePackRepository.locationHudVersion(null));
        assertEquals(0, ResourcePackRepository.locationHudVersion(JsonNull.INSTANCE));
        assertEquals(0, ResourcePackRepository.locationHudVersion(new JsonPrimitive("2")));
        assertEquals(0, ResourcePackRepository.locationHudVersion(new JsonPrimitive("3")));
        assertEquals(4, ResourcePackRepository.locationHudVersion(new JsonPrimitive("4")));
        assertEquals(5, ResourcePackRepository.locationHudVersion(new JsonPrimitive("5")));
        assertEquals(6, ResourcePackRepository.locationHudVersion(new JsonPrimitive("6")));
        assertEquals(0, ResourcePackRepository.locationHudVersion(new JsonPrimitive(6)));
        assertEquals(7, ResourcePackRepository.locationHudVersion(new JsonPrimitive("7")));
        assertEquals(0, ResourcePackRepository.locationHudVersion(new JsonPrimitive(7)));
        assertEquals(0, ResourcePackRepository.locationHudVersion(new JsonPrimitive("8")));
    }

    @Test
    void recognizesQuestOnlyAndChapterCapableManifestMarkers() {
        assertEquals(2, ResourcePackRepository.questHudVersion(new JsonPrimitive("2")));
        assertEquals(3, ResourcePackRepository.questHudVersion(new JsonPrimitive("3")));
        assertEquals(4, ResourcePackRepository.questHudVersion(new JsonPrimitive("4")));
        assertEquals(0, ResourcePackRepository.questHudVersion(new JsonPrimitive("5")));
        assertEquals(0, ResourcePackRepository.questHudVersion(new JsonPrimitive(4)));
        assertEquals(0, ResourcePackRepository.questHudVersion(new JsonPrimitive(3)));
        assertEquals(0, ResourcePackRepository.questHudVersion(JsonNull.INSTANCE));
        assertEquals(0, ResourcePackRepository.questHudVersion(null));
    }
}
