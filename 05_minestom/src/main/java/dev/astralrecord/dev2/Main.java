package dev.astralrecord.dev2;

import dev.astralrecord.dev2.core.Dev2Server;
import dev.astralrecord.dev2.feature.builder.BuilderPlacement;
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
        System.out.println("[起動] AstralRecord Dev2 の起動を開始します。");
        Path root =
                Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .getParent();
        String secret =
                Files.readString(root.resolve("config/forwarding.secret"), StandardCharsets.UTF_8)
                        .strip();
        if (secret.isEmpty()) throw new IOException("Velocity転送用の共有鍵が設定されていません。");
        if (MinecraftServer.PROTOCOL_VERSION != 777)
            throw new IllegalStateException("26.3のプロトコル777が必要です。");
        String address = System.getenv().getOrDefault("DEV2_BIND", "0.0.0.0");
        int port = Integer.parseInt(System.getenv().getOrDefault("DEV2_PORT", "25574"));
        MinecraftServer server = MinecraftServer.init(new Auth.Velocity(secret));
        registerBlockEntityHandlers(MinecraftServer.getBlockManager());
        BuilderPlacement.register();
        MinecraftServer.setBrandName("AstralRecord Dev2");
        System.out.printf(Locale.ROOT,
                "[起動] 設定と Minestom の初期化が完了しました（%.3f 秒）　Minecraft %s / プロトコル %d%n",
                (System.nanoTime() - startupStartedAt) / 1_000_000_000.0,
                MinecraftServer.VERSION_NAME, MinecraftServer.PROTOCOL_VERSION);
        new Dev2Server(root).run(server, address, port, startupStartedAt);
    }

    static void registerBlockEntityHandlers(BlockManager blocks) {
        for (var type : BlockEntityType.values()) {
            // Anvilの保存時にブロックエンティティのIDを復元する。
            BlockHandler handler = type::key;
            blocks.registerHandler(type.key(), () -> handler);
        }
    }
}
