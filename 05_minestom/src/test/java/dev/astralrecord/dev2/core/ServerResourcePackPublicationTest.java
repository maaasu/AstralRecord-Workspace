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
        assertTrue(features.actionRingCooldown());
        assertTrue(features.profile());
        assertTrue(features.wideCombatMeter());
    }

    @Test public void featuresFromAnotherArchiveAreNeverEnabled() {
        assertEquals(ServerResourcePack.Features.NONE,
                ServerResourcePack.publishedFeatures(null, managedPack("b".repeat(40))));
    }

    @Test public void cooldownRequiresItsOwnCompatibleMarkerNotTheCentralSelector() {
        var pack = managedPack(SHA);
        var publication = pack.getAsJsonObject("published_features");
        publication.remove("actionRingPanel");
        var features = ServerResourcePack.publishedFeatures(null, pack);
        assertTrue(features.actionRingCooldown());
        assertFalse(features.actionRing());
        publication.addProperty("actionRingCooldownHud", "1");
        assertFalse(ServerResourcePack.publishedFeatures(null, pack).actionRingCooldown());
        publication.remove("actionRingCooldownHud");
        assertFalse(ServerResourcePack.publishedFeatures(null, pack).actionRingCooldown());
    }

    @Test public void sunbirdRequiresTheExactPublishedBodyRevisionAndArchive() {
        var pack = managedPack(SHA);
        var publish = pack.getAsJsonObject("published_features");
        assertFalse(ServerResourcePack.publishedFeatures(null, pack).sunbirdPresentation());
        publish.addProperty("sunbirdPresentation", "1");
        assertFalse(ServerResourcePack.publishedFeatures(null, pack).sunbirdPresentation());
        publish.addProperty("sunbirdPresentation", "2");
        assertTrue(ServerResourcePack.publishedFeatures(null, pack).sunbirdPresentation());
        publish.addProperty("sha1", "b".repeat(40));
        assertFalse(ServerResourcePack.publishedFeatures(null, pack).sunbirdPresentation());
    }

    @Test public void skillSpritesRequireTheExactStringRevisionAndTheSameArchive() {
        var pack = managedPack(SHA);
        var publish = pack.getAsJsonObject("published_features");
        assertEquals("", ServerResourcePack.publishedFeatures(null, pack).skillEffectsSha1());
        publish.addProperty("skillEffects", 1);
        assertEquals("", ServerResourcePack.publishedFeatures(null, pack).skillEffectsSha1());
        publish.addProperty("skillEffects", "2");
        assertEquals("", ServerResourcePack.publishedFeatures(null, pack).skillEffectsSha1());
        publish.addProperty("skillEffects", "1");
        assertEquals(SHA, ServerResourcePack.publishedFeatures(null, pack).skillEffectsSha1());
        publish.addProperty("sha1", "b".repeat(40));
        assertEquals("", ServerResourcePack.publishedFeatures(null, pack).skillEffectsSha1());
    }

    private static JsonObject managedPack(String publishedSha) {
        var pack = new JsonObject();
        pack.addProperty("sha1", SHA);
        var publication = new JsonObject();
        publication.addProperty("sha1", publishedSha);
        publication.addProperty("actionRingPanel", ActionRing.javaHudRevision());
        publication.addProperty("actionRingLabel", "1");
        publication.addProperty("actionRingCooldownHud", "2");
        publication.addProperty("profileHud", "6");
        publication.addProperty("wideCombatMeter", "1");
        pack.add("published_features", publication);
        return pack;
    }
}
