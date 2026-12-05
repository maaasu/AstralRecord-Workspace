package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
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
    private static final UUID PACK_ID = UUID.fromString("ce7f8854-90d8-548a-a433-3b3a653042b0");
    private final ResourcePackRequest packRequest;

    ServerResourcePack(JsonObject pack) throws IOException {
        URI uri = URI.create(pack.get("url").getAsString());
        String sha1 = pack.get("sha1").getAsString();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("リソースパックの配信設定が不正です。");
        }
        ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1);
        packRequest =
                ResourcePackRequest.resourcePackRequest()
                        .packs(info)
                        .required(pack.get("force").getAsBoolean())
                        .replace(false)
                        .build();
    }

    static boolean hasActionRingArt(AstralApi api, JsonObject pack) {
        try {
            var published = api.resourcePackManifest().getAsJsonObject("java");
            return pack.get("sha1").getAsString().equalsIgnoreCase(published.get("sha1").getAsString())
                    && published.has("actionRingPanel") && !published.get("actionRingPanel").isJsonNull()
                    && ActionRing.javaHudRevision().equals(published.get("actionRingPanel").getAsString());
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    void offer(Player player, Session session) {
        // Floodgateの識別情報は署名を検証したVelocityのプロフィールから取得する。
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        if (!bedrock) {
            session.waitingForPack.set(true);
            player.sendResourcePacks(packRequest);
            System.out.println("Javaリソースパックの適用を要求しました。");
        }
    }

    void handle(
            PlayerResourcePackStatusEvent event,
            PlayerSessions sessions,
            InventoryMenus inventories,
            AstralApi api) {
        if (!PACK_ID.equals(event.getPackUuid()) || event.getStatus().intermediate()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null || BedrockInventoryBridge.isBedrock(player)) return;
        boolean requested = session.waitingForPack.getAndSet(false);
        boolean loaded =
                event.getStatus()
                        == net.kyori.adventure.resource.ResourcePackStatus.SUCCESSFULLY_LOADED;
        if (!requested && (!session.guiPackReady || loaded)) return;
        session.guiPackReady = loaded;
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
