package dev.astralrecord.server.infrastructure.scripting;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Verifies an entire content-addressed generation before the runtime sees any code. */
public record ScriptBundle(String fingerprint, List<Entry> entries) {
    public enum Kind { SKILL, BOSS, MOB }
    public record Entry(Kind kind, String id, String sha256, String source) {}
    private record Reference(Kind kind, String id, String file, String hash) {}
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_.:-]{0,127}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final int MAX_MANIFEST = 512 * 1024;
    private static final int MAX_BUNDLE = 512 * 1024;
    private static final int MAX_GENERATION = 32 * 1024 * 1024;
    private static final int MAX_ENTRIES = 1024;
    private static final String BUNDLED_ROOT = "/dev/astralrecord/server/infrastructure/scripting/seed/";

    @FunctionalInterface public interface BundledResources { InputStream open(String name) throws IOException; }
    @FunctionalInterface private interface ArtifactBytes { byte[] read(String name, int limit) throws IOException; }

    public ScriptBundle { entries = List.copyOf(entries); }

    public static ScriptBundle read(Path directory) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        Path bundles = root.resolve("bundles");
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(bundles, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("script artifact directory missing or symbolic");
        }
        return readArtifacts((name, limit) -> bytes(root.resolve(name), limit));
    }

    /** The application owns this fixed resource namespace; no filesystem extraction or root from a manifest. */
    public static ScriptBundle readBundled() throws IOException {
        return readBundled(ScriptBundle.class::getResourceAsStream);
    }

    public static ScriptBundle readBundled(BundledResources resources) throws IOException {
        return readArtifacts((name, limit) -> {
            try (var input = resources.open(BUNDLED_ROOT + name)) {
                if (input == null) throw new IOException("missing bundled script artifact: " + name);
                return boundedBytes(input, limit);
            }
        });
    }

    private static ScriptBundle readArtifacts(ArtifactBytes artifacts) throws IOException {
        byte[] manifest = artifacts.read("current.json", MAX_MANIFEST);
        var references = parse(utf8(manifest));
        var result = new ArrayList<Entry>();
        int remaining = MAX_GENERATION;
        for (var ref : references) {
            byte[] content = artifacts.read(ref.file(), Math.min(remaining, MAX_BUNDLE));
            remaining -= content.length;
            if (content.length == 0 || !sha256(content).equals(ref.hash())) {
                throw new IOException("invalid script bytes: " + ref.kind() + "/" + ref.id());
            }
            result.add(new Entry(ref.kind(), ref.id(), ref.hash(), utf8(content)));
        }
        return new ScriptBundle(sha256(manifest), result);
    }

    private static List<Reference> parse(String manifest) throws IOException {
        try (var in = new JsonReader(new StringReader(manifest))) {
            in.setStrictness(Strictness.STRICT);
            in.beginObject();
            var fields = new HashSet<String>();
            var keys = new HashSet<String>();
            var result = new ArrayList<Reference>();
            while (in.hasNext()) {
                String key = unique(in, fields);
                switch (key) {
                    case "schemaVersion", "apiVersion" -> {
                        if (in.peek() != JsonToken.NUMBER || !"1".equals(in.nextString())) {
                            throw new IOException("unsupported script manifest version: " + key);
                        }
                    }
                    case "entries" -> {
                        in.beginArray();
                        while (in.hasNext()) {
                            if (result.size() >= MAX_ENTRIES) throw new IOException("too many scripts");
                            var entry = readReference(in);
                            if (!keys.add(entry.kind() + "/" + entry.id())) throw new IOException("duplicate script ID");
                            result.add(entry);
                        }
                        in.endArray();
                    }
                    default -> throw new IOException("unknown script manifest field");
                }
            }
            in.endObject();
            if (fields.size() != 3 || in.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("incomplete script manifest");
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException("invalid script manifest", e);
        }
    }

    private static Reference readReference(JsonReader in) throws IOException {
        in.beginObject();
        var fields = new HashSet<String>();
        String kind = "", id = "", file = "", hash = "";
        while (in.hasNext()) {
            var key = unique(in, fields);
            if (in.peek() != JsonToken.STRING) throw new IOException("invalid script entry type");
            String value = in.nextString();
            switch (key) {
                case "kind" -> kind = value;
                case "id" -> id = value;
                case "file" -> file = value;
                case "sha256" -> hash = value;
                default -> throw new IOException("unknown script entry field");
            }
        }
        in.endObject();
        Kind type = switch (kind) {
            case "skill" -> Kind.SKILL;
            case "boss" -> Kind.BOSS;
            case "mob" -> Kind.MOB;
            default -> throw new IOException("unknown script kind");
        };
        if (!ID.matcher(id).matches() || !SHA256.matcher(hash).matches()
                || !file.equals("bundles/" + hash + ".js")) {
            throw new IOException("invalid script ID, digest or path");
        }
        return new Reference(type, id, file, hash);
    }

    private static String unique(JsonReader in, Set<String> fields) throws IOException {
        String key = in.nextName();
        if (!fields.add(key)) throw new IOException("duplicate script manifest field");
        return key;
    }

    private static byte[] bytes(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("missing or symbolic script file");
        try (SeekableByteChannel channel = Files.newByteChannel(path,
                Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
             var input = java.nio.channels.Channels.newInputStream(channel)) {
            return boundedBytes(input, limit);
        }
    }

    private static byte[] boundedBytes(InputStream input, int limit) throws IOException {
        var bytes = input.readNBytes(limit + 1);
        if (bytes.length > limit) throw new IOException("script artifact exceeds size limit");
        return bytes;
    }

    private static String utf8(byte[] bytes) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
