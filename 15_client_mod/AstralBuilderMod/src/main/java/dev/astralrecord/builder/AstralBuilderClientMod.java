package dev.astralrecord.builder;

import dev.astralrecord.builder.api.BuilderWebClient;
import dev.astralrecord.builder.config.AstralBuilderConfig;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** AstralBuilderMod のクライアントエントリーポイント。 */
public final class AstralBuilderClientMod implements ClientModInitializer {
    public static final String MOD_ID = "astral-builder-mod";
    private static final BuilderWebClient WEB_CLIENT = new BuilderWebClient();
    private static KeyMapping openTicketsKey;

    @Override
    public void onInitializeClient() {
        openTicketsKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.astral_builder.open_tickets",
                GLFW.GLFW_KEY_B,
                "category.astral_builder"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openTicketsKey.consumeClick()) {
                if (client.player != null) {
                    client.player.displayClientMessage(
                            Component.literal("[AstralBuilder] Web BFF (/api/builder-mod/tickets) からチケットを取得します..."),
                            false);
                }
                fetchTicketsAsync(client);
            }
        });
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
        Thread.startVirtualThread(() -> {
            try {
                AstralBuilderConfig config = AstralBuilderConfig.loadOrCreate(client.gameDirectory.toPath().resolve("config"));
                var items = WEB_CLIENT.listTickets(config);
                client.execute(() -> {
                    if (client.player == null) return;
                    client.player.displayClientMessage(
                            Component.literal("[AstralBuilder] オープン中のチケット: " + items.size() + " 件"), false);
                    for (var item : items) {
                        String title = item.title() == null ? "（名称未設定）" : item.title();
                        client.player.displayClientMessage(
                                Component.literal("  • " + item.shortId() + " [" + item.status() + "] " + title
                                        + " (" + item.worldId() + ")"), false);
                    }
                });
            } catch (IOException ex) {
                client.execute(() -> {
                    if (client.player != null) {
                        client.player.displayClientMessage(
                                Component.literal("[AstralBuilder] エラー: " + ex.getMessage()), false);
                    }
                });
            }
        });
    }
}
