package dev.astralrecord.dev2.feature.textdisplay;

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

/** Paper の配置 YAML を検証して読み、Dev2 のデータディレクトリーへ保存する。 */
public final class DisplayDataFile {
    private final Path file;
    private final Path previous;

    public DisplayDataFile(Path root, Path previousDirectory, String name) {
        file = root.resolve("data").resolve(name);
        previous = previousDirectory.resolve(name);
    }

    public <T> T read(Function<Map<?, ?>, T> decode) throws IOException {
        try {
            boolean importPrevious = Files.notExists(file) && Files.exists(previous);
            Path source = importPrevious ? previous : file;
            if (Files.notExists(source)) return decode.apply(Map.of());
            String encoded = Files.readString(source);
            T result = decode.apply(parse(encoded));
            if (importPrevious) save(encoded);
            return result;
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
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
