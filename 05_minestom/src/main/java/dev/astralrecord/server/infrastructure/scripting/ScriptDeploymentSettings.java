package dev.astralrecord.server.infrastructure.scripting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Explicit JVM arguments for an isolated script-backed build. Does not trust any artifact by itself. */
public final class ScriptDeploymentSettings {
    public static final String ROOT = "astralrecord.scripting.test.root";
    public static final String CURRENT = "astralrecord.scripting.test.current-sha256";
    public static final String LAST_GOOD = "astralrecord.scripting.test.last-good-sha256";
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private ScriptDeploymentSettings() {}

    /** 外部設定がない配布JARは、承認済みの同梱TypeScriptから起動する。 */
    public static Optional<ScriptEngineBootstrap.TestDeployment> loadOptional(Function<String, String> read) throws IOException {
        Objects.requireNonNull(read);
        if (present(read.apply(ROOT)) == null && present(read.apply(CURRENT)) == null
                && present(read.apply(LAST_GOOD)) == null) return Optional.empty();
        return Optional.of(loadRequired(read));
    }

    public static ScriptEngineBootstrap.TestDeployment loadRequired(Function<String, String> read) throws IOException {
        Objects.requireNonNull(read);
        String root = present(read.apply(ROOT));
        String current = present(read.apply(CURRENT));
        String lastGood = present(read.apply(LAST_GOOD));
        if (root == null || !digest(current) || lastGood != null && !digest(lastGood))
            throw new IOException("Isolated scripting requires a root and approved SHA-256 manifest hashes");
        try {
            Path path = Path.of(root);
            if (!path.isAbsolute()) throw new IOException("Isolated script deployment root must be an absolute path");
            path = path.normalize();
            var receipt = readApprovedCurrent(path.resolve("approved-current.sha256"));
            return new ScriptEngineBootstrap.TestDeployment(path, receipt.orElse(current), Optional.ofNullable(lastGood),
                    receipt.isPresent());
        } catch (InvalidPathException malformed) {
            throw new IOException("Invalid isolated script deployment root", malformed);
        }
    }

    /** 起動・監視が参照する、配布側の独立承認。壊れた承認を無視して初期版には戻さない。 */
    public static Optional<String> readApprovedCurrent(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Approved current manifest digest must be a regular file");
        try (var input = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(67);
            String approved = new String(bytes, StandardCharsets.US_ASCII).strip();
            if (bytes.length > 66 || !digest(approved)) throw new IOException("Invalid approved current manifest digest");
            return Optional.of(approved);
        }
    }

    private static String present(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static boolean digest(String value) {
        return value != null && SHA256.matcher(value).matches();
    }
}
