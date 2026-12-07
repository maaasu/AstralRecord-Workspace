package dev.astralrecord.dev2.feature.scripting;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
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
            return new ScriptEngineBootstrap.TestDeployment(path.normalize(), current, Optional.ofNullable(lastGood));
        } catch (InvalidPathException malformed) {
            throw new IOException("Invalid isolated script deployment root", malformed);
        }
    }

    private static String present(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static boolean digest(String value) {
        return value != null && SHA256.matcher(value).matches();
    }
}
