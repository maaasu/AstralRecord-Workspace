package dev.astralrecord.builder;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.astralrecord.builder.api.BuilderWebClient;
import dev.astralrecord.builder.config.AstralBuilderConfig;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** AstralBuilderMod のクライアントエントリーポイント。 */
public final class AstralBuilderClientMod implements ClientModInitializer {
    public static final String MOD_ID = "astral-builder-mod";
    private static final BuilderWebClient WEB_CLIENT = new BuilderWebClient();

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("astralbuild")
                        .then(ClientCommandManager.literal("list").executes(context -> {
                            fetchTicketsAsync(Minecraft.getInstance());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("stage")
                                .then(ClientCommandManager.argument("shortId", StringArgumentType.word())
                                        .executes(context -> {
                                            String shortId = StringArgumentType.getString(context, "shortId");
                                            stageTicketAsync(Minecraft.getInstance(), shortId);
                                            return 1;
                                        })))));
    }

    public static Path ticketWorkspaceDir(Minecraft client, String shortId) {
        String safe = shortId.replaceAll("[^A-Za-z0-9_-]", "_");
        return client.gameDirectory.toPath().resolve("saves").resolve("astral-ticket-" + safe);
    }

    public static void stageTicketForLocalEdit(Minecraft client, BuilderWebClient.TicketItem item) throws IOException {
        AstralBuilderConfig config = AstralBuilderConfig.loadOrCreate(client.gameDirectory.toPath().resolve("config"));
        byte[] sourceSchem = WEB_CLIENT.downloadSource(config, item.shortId());
        Path worldDir = ticketWorkspaceDir(client, item.shortId());
        Files.createDirectories(worldDir);
        item.toMeta().save(worldDir);
        Files.write(worldDir.resolve("source.schem"), sourceSchem);
    }

    public static int uploadStagedCandidate(Minecraft client, Path worldDir, String note, byte[] candidateSchem) throws IOException {
        TicketWorldMeta meta = TicketWorldMeta.load(worldDir);
        if (meta == null) throw new IOException("このワールドに astral-ticket.json が見つかりません。");
        AstralBuilderConfig config = AstralBuilderConfig.loadOrCreate(client.gameDirectory.toPath().resolve("config"));
        return WEB_CLIENT.uploadCandidate(config, meta.shortId(), note, candidateSchem);
    }

    private static void fetchTicketsAsync(Minecraft client) {
        sendChat(client, "[AstralBuilder] Web BFF (/api/builder-mod/tickets) からチケットを取得しています...");
        Thread.startVirtualThread(() -> {
            try {
                AstralBuilderConfig config = AstralBuilderConfig.loadOrCreate(client.gameDirectory.toPath().resolve("config"));
                var items = WEB_CLIENT.listTickets(config);
                sendChat(client, "[AstralBuilder] オープン中のチケット: " + items.size() + " 件");
                for (var item : items) {
                    String title = item.title() == null ? "（名称未設定）" : item.title();
                    sendChat(client, "  • " + item.shortId() + " [" + item.status() + "] " + title + " (" + item.worldId() + ")");
                }
            } catch (IOException ex) {
                sendChat(client, "[AstralBuilder] エラー: " + ex.getMessage());
            }
        });
    }

    private static void stageTicketAsync(Minecraft client, String shortId) {
        sendChat(client, "[AstralBuilder] チケット " + shortId + " の source.schem を取得しています...");
        Thread.startVirtualThread(() -> {
            try {
                AstralBuilderConfig config = AstralBuilderConfig.loadOrCreate(client.gameDirectory.toPath().resolve("config"));
                var items = WEB_CLIENT.listTickets(config);
                var matched = items.stream().filter(i -> i.shortId().equalsIgnoreCase(shortId)).findFirst().orElse(null);
                if (matched == null) {
                    sendChat(client, "[AstralBuilder] チケットが見つかりません: " + shortId);
                    return;
                }
                stageTicketForLocalEdit(client, matched);
                sendChat(client, "[AstralBuilder] saves/astral-ticket-" + matched.shortId() + "/ へ source.schem と座標情報を保存しました。");
            } catch (IOException ex) {
                sendChat(client, "[AstralBuilder] エラー: " + ex.getMessage());
            }
        });
    }

    private static void sendChat(Minecraft client, String message) {
        client.execute(() -> {
            if (client.gui != null) {
                client.gui.getChat().addMessage(Component.literal(message));
            }
        });
    }
}
