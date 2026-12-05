package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;

final class ServerResourcePack {
    private final URI url;
    private final String hash;
    private final boolean force;
    private final boolean guiTheme;

    ServerResourcePack(JsonObject pack) throws IOException {
        URI uri = URI.create(pack.get("url").getAsString());
        String sha1 = pack.get("sha1").getAsString();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("リソースパックの配信設定が不正です。");
        }
        url = uri;
        hash = sha1;
        force = pack.has("force") && pack.get("force").getAsBoolean();
        guiTheme = !pack.has("gui_theme") || pack.get("gui_theme").getAsBoolean();
    }

    void offer(Player player, Session session) {
        // 統合版パックの交渉はGeyser側。Javaとは識別子を共有しない。
        if (BedrockInventoryBridge.isBedrock(player)) return;
        UUID requestId;
        synchronized (session) {
            if (session.packRequestId != null) return;
            requestId = UUID.randomUUID();
            session.waitingForPack.set(true);
            session.packRequestId = requestId;
        }
        // Paperと同様、ハッシュは配布物、UUIDはこの接続の要求を表す。
        var request = ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(requestId, url, hash))
                .required(force)
                .replace(false)
                .build();
        player.sendResourcePacks(request);
        System.out.println("Javaリソースパックの適用を要求しました。");
    }

    void handle(
            PlayerResourcePackStatusEvent event,
            PlayerSessions sessions,
            InventoryMenus inventories,
            AstralApi api) {
        if (event.getStatus().intermediate()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null || !event.getPackUuid().equals(session.packRequestId)
                || BedrockInventoryBridge.isBedrock(player)) return;
        boolean requested = session.waitingForPack.getAndSet(false);
        boolean loaded =
                event.getStatus()
                        == net.kyori.adventure.resource.ResourcePackStatus.SUCCESSFULLY_LOADED;
        if (!requested && (!session.guiPackReady || loaded)) return;
        session.guiPackReady = loaded && guiTheme;
        inventories.themeChanged(player);
        String key =
                switch (event.getStatus()) {
                    case SUCCESSFULLY_LOADED -> "pack_loaded";
                    case DECLINED -> "pack_declined";
                    default -> "pack_failed";
                };
        player.sendMessage(Component.text(api.message(session.language, key)));
        System.out.println("Javaリソースパック適用結果　" + event.getStatus());
    }
}
