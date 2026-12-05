package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.timer.TaskSchedule;

final class ServerResourcePack {
    private static final Duration APPLY_TIMEOUT = Duration.ofSeconds(60);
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

    void configure(Player player, PlayerSessions sessions, AstralApi api) {
        configure(player, sessions, api, APPLY_TIMEOUT);
    }

    void configure(Player player, PlayerSessions sessions, AstralApi api, Duration timeout) {
        // 統合版パックの交渉はGeyser側。任意パックは従来通り入場後に案内する。
        if (!force || BedrockInventoryBridge.isBedrock(player)) return;
        Session session = sessions.begin(player);
        UUID requestId = reserve(session);
        if (requestId == null) return;
        try {
            session.language = api.playerLanguage(player.getUuid());
        } catch (IOException unavailable) {
            // 参加前は日本語を使用し、スポーン後に再取得する。
        }
        player.sendResourcePacks(request(requestId)
                // 拒否時はMinestom既定の理由ではなく、日本語の再参加案内を返す。
                .required(false)
                .callback((id, status, audience) -> {
                    if (!requestId.equals(id) || status.intermediate()
                            || !session.waitingForPack.compareAndSet(true, false)) return;
                    if (status == ResourcePackStatus.SUCCESSFULLY_LOADED) {
                        session.guiPackReady = guiTheme;
                    } else if (player.isOnline()) {
                        player.kick(notice(api, session, status == ResourcePackStatus.DECLINED
                                ? "pack_required_declined" : "pack_required_failed"));
                    }
                })
                .build());
        var waiting = player.getResourcePackFuture();
        if (waiting == null) return;
        var expiry = MinecraftServer.getSchedulerManager().scheduleTask(() -> {
            if (!session.waitingForPack.compareAndSet(true, false)) return;
            if (player.isOnline()) player.kick(notice(api, session, "pack_required_timeout"));
            waiting.complete(null);
        }, TaskSchedule.duration(timeout), TaskSchedule.stop());
        waiting.whenComplete((ignored, failure) -> expiry.cancel());
        // 要求発行中に切断した場合も、構成処理内に未完了の待ちを残さない。
        if (!player.isOnline()) waiting.complete(null);
    }

    void disconnected(Player player) {
        if (!force) return;
        var waiting = player.getResourcePackFuture();
        if (waiting != null) waiting.complete(null);
    }

    void offer(Player player, Session session) {
        if (force || BedrockInventoryBridge.isBedrock(player)) return;
        UUID requestId = reserve(session);
        if (requestId == null) return;
        player.sendResourcePacks(request(requestId).required(false).build());
        System.out.println("Javaリソースパックの適用を要求しました。");
    }

    private ResourcePackRequest.Builder request(UUID requestId) {
        return ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(requestId, url, hash))
                .replace(false);
    }

    private static UUID reserve(Session session) {
        synchronized (session) {
            if (session.packRequestId != null) return null;
            UUID requestId = UUID.randomUUID();
            session.waitingForPack.set(true);
            session.packRequestId = requestId;
            return requestId;
        }
    }

    private static Component notice(AstralApi api, Session session, String key) {
        try {
            return Component.text(api.message(session.language, key));
        } catch (IllegalArgumentException missing) {
            // 更新前の辞書でも、構成を止めずに再参加方法を案内する。
            return Component.text("リソースパックの適用が必要です。サーバーリソースパックを有効にして、もう一度接続してください。");
        }
    }

    void handle(
            PlayerResourcePackStatusEvent event,
            PlayerSessions sessions,
            InventoryMenus inventories,
            AstralApi api) {
        if (force || event.getStatus().intermediate()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null || !event.getPackUuid().equals(session.packRequestId)
                || BedrockInventoryBridge.isBedrock(player)) return;
        boolean requested = session.waitingForPack.getAndSet(false);
        boolean loaded =
                event.getStatus()
                        == ResourcePackStatus.SUCCESSFULLY_LOADED;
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
