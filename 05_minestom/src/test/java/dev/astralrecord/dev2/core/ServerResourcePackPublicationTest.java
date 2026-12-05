package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
import org.junit.Test;

public class ServerResourcePackPublicationTest {
    private static final String SHA = "a".repeat(40);

    @Test public void managedPackKeepsTheOfferedGenerationEvenWhenNoNewManifestCanBeRead() {
        JsonObject pack = managedPack(SHA);
        // APIを渡さなくても、管理配布で検証済みの情報だけで決まる。
        var features = ServerResourcePack.publishedFeatures(null, pack);
        assertTrue(features.actionRing());
        assertTrue(features.profile());
        assertTrue(features.wideCombatMeter());
    }

    @Test public void featuresFromAnotherArchiveAreNeverEnabled() {
        assertEquals(ServerResourcePack.Features.NONE,
                ServerResourcePack.publishedFeatures(null, managedPack("b".repeat(40))));
    }

    private static JsonObject managedPack(String publishedSha) {
        var pack = new JsonObject();
        pack.addProperty("sha1", SHA);
        var publication = new JsonObject();
        publication.addProperty("sha1", publishedSha);
        publication.addProperty("actionRingPanel", ActionRing.javaHudRevision());
        publication.addProperty("actionRingLabel", "1");
        publication.addProperty("profileHud", "6");
        publication.addProperty("wideCombatMeter", "1");
        pack.add("published_features", publication);
        return pack;
    }
}
