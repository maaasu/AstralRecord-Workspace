package dev.astralrecord.server.feature.world.textdisplay;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.function.Function;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Paper の配置 YAML を検証して読み、Dev のデータディレクトリーへ保存する。 */
public final class DisplayDataFile {
    private static final System.Logger LOG = System.getLogger(DisplayDataFile.class.getName());

    public enum Origin { MISSING, DEV, PAPER_IMPORT }
    record Read<T>(T value, Origin origin) {}

    private final Path file;
    private final Path previous;

    public DisplayDataFile(Path root, Path previousDirectory, String name) {
        file = root.resolve("data").resolve(name);
        previous = previousDirectory == null ? null : previousDirectory.resolve(name);
    }

    public <T> T read(Function<Map<?, ?>, T> decode) throws IOException {
        return readWithOrigin(decode, false).value();
    }

    /** 表示だけは、旧版の配置の保存に失敗しても読めた内容を使う。 */
    <T> Read<T> readPlacements(Function<Map<?, ?>, T> decode) throws IOException {
        return readWithOrigin(decode, true);
    }

    private <T> Read<T> readWithOrigin(Function<Map<?, ?>, T> decode, boolean allowReadOnlyImport)
            throws IOException {
        try {
            boolean importPrevious = previous != null && Files.notExists(file) && Files.exists(previous);
            Path source = importPrevious ? previous : file;
            if (Files.notExists(source)) return new Read<>(decode.apply(Map.of()), Origin.MISSING);
            String encoded = Files.readString(source);
            T result = decode.apply(parse(encoded));
            if (importPrevious) {
                try {
                    save(encoded);
                } catch (IOException unavailable) {
                    if (!allowReadOnlyImport) throw unavailable;
                    LOG.log(System.Logger.Level.WARNING,
                            "旧版の配置を Dev に保存できません。旧版の配置を読み込んで表示します: " + file, unavailable);
                }
            }
            return new Read<>(result, importPrevious ? Origin.PAPER_IMPORT : Origin.DEV);
        } catch (RuntimeException cause) {
            throw new IOException(file.getFileName() + " の内容を読み込めません。", cause);
        }
    }

    public static Map<?, ?> readSettings(Path file) throws IOException {
        if (Files.notExists(file)) return Map.of();
        try {
            return parse(Files.readString(file));
        } catch (RuntimeException cause) {
            throw new IOException(file.getFileName() + " の内容を読み込めません。", cause);
        }
    }

    public void write(Map<?, ?> value) throws IOException {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        save(new Yaml(options).dump(value));
    }

    private static Map<?, ?> parse(String encoded) {
        var settings = new LoaderOptions();
        settings.setAllowDuplicateKeys(false);
        var loaded = new Yaml(new SafeConstructor(settings)).load(encoded);
        if (loaded == null) return Map.of();
        if (loaded instanceof Map<?, ?> object) return object;
        throw new IllegalArgumentException("YAML の先頭にマッピングが必要です。");
    }

    private void save(String value) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temporary, value);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                // アトミック移動非対応のファイルシステムでは通常の上書き移動へフォールバックする。
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
