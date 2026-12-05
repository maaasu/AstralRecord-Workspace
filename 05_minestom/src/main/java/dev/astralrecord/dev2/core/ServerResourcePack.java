package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.hud.HudGlyphs;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;

final class ServerResourcePack {
    private static final UUID PACK_ID = UUID.fromString("ce7f8854-90d8-548a-a433-3b3a653042b0");
    record Features(boolean actionRing, boolean questTracking, int locationHudVersion,
                    boolean profile, boolean wideCombatMeter) {
        static final Features NONE = new Features(false, false, 0, false, false);
    }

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

    static Features publishedFeatures(AstralApi api, JsonObject pack) {
        try {
            return features(pack.get("sha1").getAsString(), api.resourcePackManifest().getAsJsonObject("java"));
        } catch (IOException | RuntimeException unavailable) {
            return Features.NONE;
        }
    }

    static Features features(String sha1, JsonObject published) {
        if (published == null || !sha1.equalsIgnoreCase(property(published, "sha1"))) return Features.NONE;
        boolean pixelGlyphs = HudGlyphs.available();
        String location = property(published, "locationHud");
        int locationVersion = pixelGlyphs && "7".equals(location) ? 7 : pixelGlyphs && "6".equals(location) ? 6 : 0;
        return new Features(
                ActionRing.javaHudRevision().equals(property(published, "actionRingPanel"))
                        && "1".equals(property(published, "actionRingLabel")),
                pixelGlyphs && "4".equals(property(published, "questTrackingHud")),
                locationVersion,
                "6".equals(property(published, "profileHud")),
                "1".equals(property(published, "wideCombatMeter")));
    }

    private static String property(JsonObject published, String key) {
        var value = published.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    void offer(Player player, Session session) {
        // Floodgateの識別情報は署名を検証したVelocityのプロフィールから取得する。
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        if (!bedrock) {
            session.waitingForPack.set(true);
            player.sendResourcePacks(packRequest);
        }
    }

    void handle(
            PlayerResourcePackStatusEvent event,
            PlayerSessions sessions,
            InventoryMenus inventories,
            AstralApi api) {
        ResourcePackStatus status = event.getStatus();
        if (!PACK_ID.equals(event.getPackUuid()) || status.intermediate()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null || BedrockInventoryBridge.isBedrock(player)) return;
        boolean requested = session.waitingForPack.getAndSet(false);
        boolean loaded = status == ResourcePackStatus.SUCCESSFULLY_LOADED;
        if (!requested && (!session.guiPackReady || loaded)) return;
        session.guiPackReady = loaded;
        inventories.themeChanged(player);
        String key =
                switch (status) {
                    case SUCCESSFULLY_LOADED -> "pack_loaded";
                    case DECLINED -> "pack_declined";
                    default -> "pack_failed";
                };
        player.sendMessage(Component.text(api.message(session.language, key)));
        if (!loaded && (status != ResourcePackStatus.DECLINED || packRequest.required())) {
            System.err.printf("Javaリソースパックの適用に失敗しました。%s（%s）%n",
                    player.getUsername(), status);
        }
    }
}
