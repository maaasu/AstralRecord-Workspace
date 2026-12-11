package dev.astralrecord.server;

import dev.astralrecord.server.core.Dev2Server;
import dev.astralrecord.server.feature.world.builder.BuilderPlacement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.block.BlockEntityType;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.instance.block.BlockManager;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        long startupStartedAt = System.nanoTime();
        TimestampedPrintStream.install();
        StandardLogChannels.install();
        String brand = propOrEnv("astral.brand", "ASTRAL_BRAND", "AstralRecord");
        System.out.printf(Locale.ROOT, "[起動] %s の起動を開始します。%n", brand);
        Path root =
                Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .getParent();
        String secret =
                Files.readString(root.resolve("config/forwarding.secret"), StandardCharsets.UTF_8)
                        .strip();
        if (secret.isEmpty()) throw new IOException("Velocity転送用の共有鍵が設定されていません。");
        if (MinecraftServer.PROTOCOL_VERSION != 777)
            throw new IllegalStateException("26.3のプロトコル777が必要です。");
        String address = propOrEnv("astral.bind", "ASTRAL_BIND", envOrDefault("DEV2_BIND", "0.0.0.0"));
        int port = Integer.parseInt(propOrEnv("astral.port", "ASTRAL_PORT", envOrDefault("DEV2_PORT", "25574")));
        warnIfMinestomJfrDisabled();
        MinecraftServer server = MinecraftServer.init(new Auth.Velocity(secret));
        registerBlockEntityHandlers(MinecraftServer.getBlockManager());
        BuilderPlacement.register();
        MinecraftServer.setBrandName(brand);
        System.out.printf(Locale.ROOT,
                "[起動] 設定と Minestom の初期化が完了しました（%.3f 秒）　Minecraft %s / プロトコル %d%n",
                (System.nanoTime() - startupStartedAt) / 1_000_000_000.0,
                MinecraftServer.VERSION_NAME, MinecraftServer.PROTOCOL_VERSION);
        new Dev2Server(root).run(server, address, port, startupStartedAt);
    }

    private static String propOrEnv(String prop, String env, String fallback) {
        String value = System.getProperty(prop);
        if (value != null && !value.isBlank()) return value.trim();
        return envOrDefault(env, fallback);
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * Minestom は {@code org.graalvm.nativeimage.VMRuntime} を読み込めるとネイティブイメージと判断し、
     * tick 時間やチャンク読込の JFR イベントを記録しない。配布 JAR では除外しているため、依存の更新で戻ったら知らせる。
     */
    static void warnIfMinestomJfrDisabled() {
        try {
            Class.forName("org.graalvm.nativeimage.VMRuntime", false, Main.class.getClassLoader());
            System.err.println("[起動] org.graalvm.nativeimage.VMRuntime が含まれているため、"
                    + "Minestom の JFR イベント（ServerTickTime など）は記録されません。pom.xml の shade 設定を確認してください。");
        } catch (ClassNotFoundException expected) {
            // 通常の配布物。Minestom の JFR イベントを記録できる。
        }
    }

    static void registerBlockEntityHandlers(BlockManager blocks) {
        for (var type : BlockEntityType.values()) {
            // Anvilの保存時にブロックエンティティのIDを復元する。
            BlockHandler handler = type::key;
            blocks.registerHandler(type.key(), () -> handler);
        }
    }
}
