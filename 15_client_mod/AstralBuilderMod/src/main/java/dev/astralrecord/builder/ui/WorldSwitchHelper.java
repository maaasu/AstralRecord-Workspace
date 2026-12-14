package dev.astralrecord.builder.ui;

import dev.astralrecord.builder.AstralBuilderClientMod;
import dev.astralrecord.builder.world.LocalSchematicCodec;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.storage.LevelResource;

/** マルチプレイ ⇔ チケット用シングルプレイ Void ワールド間のワンクリック移動を担うヘルパー。 */
public final class WorldSwitchHelper {
    private static final String DEFAULT_SERVER_ADDRESS = "play.astralrecord.com";
    private static final String DEFAULT_SERVER_NAME = "AstralRecord";

    private WorldSwitchHelper() {}

    /** 現在開いているシングルプレイワールドが建築チケット対応ワールドならそのメタ情報を返す（通常ワールドなら null）。 */
    public static TicketWorldMeta activeTicketWorld(Minecraft client) {
        IntegratedServer server = client.getSingleplayerServer();
        if (server == null) return null;
        try {
            return TicketWorldMeta.load(server.getWorldPath(LevelResource.ROOT));
        } catch (IOException ex) {
            return null;
        }
    }

    /** チケットを取得して Void ワールドを生成し、そのままワンクリックでシングルプレイへ移動する。 */
    public static void stageAndEnterTicketWorld(Minecraft client, String shortId, Consumer<String> onStatus, Consumer<String> onError) {
        ServerData currentServer = client.getCurrentServer();
        String returnAddress = currentServer != null && currentServer.ip != null && !currentServer.ip.isBlank()
                ? currentServer.ip : DEFAULT_SERVER_ADDRESS;
        String returnName = currentServer != null && currentServer.name != null && !currentServer.name.isBlank()
                ? currentServer.name : DEFAULT_SERVER_NAME;

        onStatus.accept("チケット " + shortId + " を取得して作業ワールドを準備中...");
        Thread.startVirtualThread(() -> {
            try {
                String folderName = AstralBuilderClientMod.stageTicketById(client, shortId, returnAddress, returnName);
                client.execute(() -> {
                    if (client.level != null) {
                        client.disconnect(new TitleScreen(), false, false);
                    }
                    client.createWorldOpenFlows().openWorld(folderName, () -> client.gui.setScreen(new TitleScreen()));
                });
            } catch (IOException ex) {
                client.execute(() -> onError.accept("作業ワールドの準備に失敗しました: " + ex.getMessage()));
            }
        });
    }

    /** シングルプレイのチケットワールドから編集を提出し、必要に応じてそのままサーバーへ戻る。 */
    public static void submitAndOptionallyReturn(
            Minecraft client, String note, boolean returnAfterSubmit,
            Consumer<String> onStatus, Consumer<String> onError) {
        IntegratedServer server = client.getSingleplayerServer();
        if (server == null) {
            onError.accept("チケット作業ワールド内でのみ実行できます。");
            return;
        }
        Path worldDir = server.getWorldPath(LevelResource.ROOT);
        onStatus.accept("編集範囲を書き出して提出中...");
        CompletableFuture<byte[]> exportFuture = new CompletableFuture<>();
        server.execute(() -> {
            try {
                TicketWorldMeta meta = TicketWorldMeta.load(worldDir);
                if (meta == null) {
                    exportFuture.completeExceptionally(new IOException("astral-ticket.json が見つかりません。"));
                    return;
                }
                exportFuture.complete(LocalSchematicCodec.exportFromLevel(server.overworld(), meta));
            } catch (Throwable t) {
                exportFuture.completeExceptionally(t);
            }
        });
        Thread.startVirtualThread(() -> {
            try {
                byte[] candidate = exportFuture.get();
                TicketWorldMeta meta = TicketWorldMeta.load(worldDir);
                int rev = AstralBuilderClientMod.uploadStagedCandidate(client, worldDir, note, candidate);
                String shortId = meta == null ? "" : meta.shortId();
                client.execute(() -> {
                    onStatus.accept("提出完了！ " + shortId + " (v" + rev + ")");
                    if (returnAfterSubmit && meta != null) {
                        returnToServer(client, meta);
                    }
                });
            } catch (Exception ex) {
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                client.execute(() -> onError.accept("提出エラー: " + cause.getMessage()));
            }
        });
    }

    /** シングルプレイのチケットワールドを保存・終了して元のサーバーへワンクリック帰還する。 */
    public static void returnToServer(Minecraft client, TicketWorldMeta meta) {
        String address = meta != null && meta.returnServerAddress() != null && !meta.returnServerAddress().isBlank()
                ? meta.returnServerAddress() : DEFAULT_SERVER_ADDRESS;
        String name = meta != null && meta.returnServerName() != null && !meta.returnServerName().isBlank()
                ? meta.returnServerName() : DEFAULT_SERVER_NAME;
        client.execute(() -> {
            if (client.level != null) {
                client.disconnectWithSavingScreen();
            }
            TitleScreen title = new TitleScreen();
            ServerAddress parsed = ServerAddress.parseString(address);
            ServerData data = new ServerData(name, address, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(title, client, parsed, data, false, null);
        });
    }
}
