package dev.astralrecord.server.infrastructure.scripting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.regex.Pattern;

/** 配布側の独立承認マニフェストハッシュを読み込みます。 */
public final class ScriptDeploymentSettings {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private ScriptDeploymentSettings() {}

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

    private static boolean digest(String value) {
        return value != null && SHA256.matcher(value).matches();
    }
}
