package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ScriptBundleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void boundValidatedBundlesAndStableGeneration() throws Exception {
        Path root = init();
        String a = script(root, "({id:'wizard_self_heal'})");
        String b = script(root, "({id:'sunbird'})");
        manifest(root, entry("skill", "wizard_self_heal", a) + "," + entry("boss", "sunbird", b));
        var bundle = ScriptBundle.read(root);
        assertEquals(ScriptBundle.Kind.SKILL, bundle.entries().getFirst().kind());
        assertEquals("({id:'sunbird'})", bundle.entries().getLast().source());
        assertEquals(bundle.fingerprint(), ScriptBundle.read(root).fingerprint());
        manifest(root, entry("boss", "sunbird", b));
        assertNotEquals(bundle.fingerprint(), ScriptBundle.read(root).fingerprint());
    }

    @Test public void rejectsDuplicatesWrongVersionAndTraversal() throws Exception {
        Path root = init();
        String a = script(root, "({})");
        String row = entry("mob", "npc:test", a);
        manifest(root, row + "," + row);
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
        manifest(root, row.replace("bundles/", "../"));
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
        Files.writeString(root.resolve("current.json"), "{\"schemaVersion\":1,\"apiVersion\":2,\"entries\":[]}");
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
        Files.writeString(root.resolve("current.json"),
                "{\"schemaVersion\":1,\"apiVersion\":1,\"apiVersion\":1,\"entries\":[]}");
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
    }

    @Test public void rejectsTamperedMissingAndOversizeFiles() throws Exception {
        Path root = init();
        String a = script(root, "({})");
        manifest(root, entry("skill", "spell", a));
        Path file = root.resolve("bundles/" + a + ".js");
        Files.writeString(file, "({invalid:true})");
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
        Files.write(file, new byte[512 * 1024 + 1]);
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
        Files.delete(file);
        assertThrows(IOException.class, () -> ScriptBundle.read(root));
    }

    private Path init() throws IOException {
        Path root = tmp.newFolder().toPath();
        Files.createDirectory(root.resolve("bundles"));
        return root;
    }
    static String script(Path root, String body) throws IOException {
        String sha = ScriptBundle.sha256(body.getBytes(StandardCharsets.UTF_8));
        Files.writeString(root.resolve("bundles/" + sha + ".js"), body);
        return sha;
    }
    static void manifest(Path root, String rows) throws IOException {
        Files.writeString(root.resolve("current.json"),
                "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[" + rows + "]}");
    }
    static String entry(String kind, String id, String sha) {
        return "{\"kind\":\"" + kind + "\",\"id\":\"" + id + "\",\"file\":\"bundles/" + sha
                + ".js\",\"sha256\":\"" + sha + "\"}";
    }
}
