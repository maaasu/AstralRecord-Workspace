package io.github.maaasu.astralRecord.feature.resourcepack.repository;

import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResourcePackRepositoryTest {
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
