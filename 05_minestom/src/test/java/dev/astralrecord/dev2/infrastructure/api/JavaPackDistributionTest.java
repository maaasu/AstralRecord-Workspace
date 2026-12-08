package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class JavaPackDistributionTest {
    private static final String SHA1 = "a".repeat(40);
    private static final String REVISION = "b".repeat(64);
    private static final String MANAGED = """
            {"public_base":"https://assets.example.invalid","action_ring_panel":"%s"}
            """.formatted(REVISION);
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void usesAuthenticatedManifestButPublishesOnlyConfiguredPublicUrl() throws Exception {
        var api = api(MANAGED, request -> {
            assertEquals("GET", request.method());
            assertEquals("https://internal.example.invalid/api/resource-packs/manifest",
                    request.uri().toString());
            assertEquals("fixture-only", request.headers().firstValue("X-Api-Key").orElseThrow());
            return success(SHA1, REVISION, "\"1\"", "1");
        });

        JsonObject pack = api.resourcePack();
        assertEquals("https://assets.example.invalid/resource-packs/java/" + SHA1 + ".zip",
                pack.get("url").getAsString());
        assertEquals(SHA1, pack.get("sha1").getAsString());
        assertTrue(pack.get("force").getAsBoolean());
        assertTrue(pack.get("gui_theme").getAsBoolean());
        assertFalse(pack.get("gameplay_sounds").getAsBoolean());
        JsonObject publication = pack.getAsJsonObject("published_features");
        assertEquals(SHA1, publication.get("sha1").getAsString());
        assertEquals(REVISION, publication.get("actionRingPanel").getAsString());
        assertEquals("1", publication.get("actionRingLabel").getAsString());
        assertEquals("2", publication.get("actionRingCooldownHud").getAsString());
        assertFalse(publication.has("wideCombatMeter")); // JSON number is not a version string.
        assertFalse(publication.has("url"));
        assertFalse(pack.toString().contains("fixture-only"));
        assertFalse(pack.toString().contains("internal.example.invalid"));
    }

    @Test public void missingOrIncompatibleManifestCannotPublishManagedPack() throws Exception {
        assertThrows(IOException.class, () -> api(MANAGED,
                ignored -> new AstralApi.Reply(404, "")).resourcePack());
        assertThrows(IOException.class, () -> api(MANAGED,
                ignored -> success(SHA1, "c".repeat(64), "\"1\"", "\"1\"")).resourcePack());
        assertThrows(IOException.class, () -> api(MANAGED,
                ignored -> success("not-sha1", REVISION, "\"1\"", "\"1\"")).resourcePack());
        assertThrows(IOException.class, () -> api(MANAGED,
                ignored -> new AstralApi.Reply(200, "{")).resourcePack());
    }

    @Test public void optionalMarkersAreIndependentAndStrict() throws Exception {
        var pack = api(MANAGED,
                ignored -> success(SHA1, REVISION, "true", "\"1\"")).resourcePack();
        assertFalse(pack.get("gui_theme").getAsBoolean());
        assertTrue(pack.get("gameplay_sounds").getAsBoolean());
    }

    @Test public void managedPublicationKeepsTheFishingRodTipMarkerAsAVersionString() throws Exception {
        for (String marker : new String[]{"\"1\"", "1", "false", "null"}) {
            var pack = api(MANAGED, ignored -> new AstralApi.Reply(200, """
                    {"java":{"sha1":"%s","actionRingPanel":"%s","fishingRodTip":%s}}
                    """.formatted(SHA1, REVISION, marker))).resourcePack();
            var features = pack.getAsJsonObject("published_features");
            assertEquals(SHA1, features.get("sha1").getAsString());
            if (marker.equals("\"1\"")) assertEquals("1", features.get("fishingRodTip").getAsString());
            else assertFalse(features.has("fishingRodTip"));
        }
    }

    @Test public void fixedModeDoesNotCallManifestAndKeepsItsPolicy() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var pack = api("""
                {"url":"https://assets.example.invalid/fixed.zip","sha1":"%s","force":false,"published_features":{"profileHud":"6"}}
                """.formatted(SHA1), request -> {
            calls.incrementAndGet();
            throw new IOException("unexpected manifest");
        }).resourcePack();
        assertEquals(0, calls.get());
        assertEquals("https://assets.example.invalid/fixed.zip", pack.get("url").getAsString());
        assertFalse(pack.get("force").getAsBoolean());
        assertFalse(pack.has("gui_theme"));
        assertFalse(pack.has("published_features"));
    }

    @Test public void malformedPublicBaseFailsBeforeAnyRequest() {
        for (String base : new String[]{"http://assets.invalid", "https://foo@assets.invalid",
                "https://assets.invalid/path", "https://assets.invalid/?token=abc",
                "https://assets.invalid/#internal", "not a URI"}) {
            String config = MANAGED.replace("https://assets.example.invalid", base);
            assertThrows(base, IOException.class, () -> api(config, request -> {
                fail("manifest requested with invalid public base");
                return null;
            }));
        }
    }

    private AstralApi api(String distribution, AstralApi.Transport transport) throws IOException {
        Path root = temporary.newFolder().toPath();
        Path config = Files.createDirectories(root.resolve("config/lang")).getParent();
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), distribution);
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"https://internal.example.invalid/api","placement_base":"http://127.0.0.1/",
                 "api_key":"fixture-only"}
                """);
        return new AstralApi(root, transport);
    }

    private static AstralApi.Reply success(String sha1, String revision, String gui, String sounds) {
        return new AstralApi.Reply(200, """
                {"java":{"sha1":"%s","actionRingPanel":"%s","guiTheme":%s,"gameplaySounds":%s,
                         "actionRingLabel":"1","actionRingCooldownHud":"2","wideCombatMeter":1,"url":"https://internal.example.invalid/p.zip"}}
                """.formatted(sha1, revision, gui, sounds));
    }
}
