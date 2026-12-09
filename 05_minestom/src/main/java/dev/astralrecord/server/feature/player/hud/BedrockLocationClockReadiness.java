package dev.astralrecord.server.feature.player.hud;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Predicate;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.tag.Tag;

/** Presentation readiness only. No direct/public backend should enable the proxy acknowledgement. */
public final class BedrockLocationClockReadiness {
    public static final String VERIFIED_ROUTE = "astralrecord.hud.verifiedVelocityPackRoute";
    public static final String CHANNEL = "astralrecord:network";
    private static final byte[] QUEST_UI_READY = message();
    private static final Tag<Boolean> PACK_READY = Tag.Transient("astralrecord:bedrock_location_clock_ready");
    private final Predicate<Player> route;
    private final Predicate<Player> current;

    public BedrockLocationClockReadiness(Predicate<Player> route, Predicate<Player> current) {
        this.route = route;
        this.current = current;
    }

    public static BedrockLocationClockReadiness install() {
        if (!safeRoute(Boolean.getBoolean(VERIFIED_ROUTE), MinecraftServer.process().auth()))
            return new BedrockLocationClockReadiness(player -> false, player -> false);
        var readiness = new BedrockLocationClockReadiness(player -> true,
                player -> MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid()) == player);
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPluginMessageEvent.class,
                event -> readiness.accept(event.getPlayer(), event.getIdentifier(), event.getMessage()));
        events.addListener(PlayerDisconnectEvent.class, event -> readiness.clear(event.getPlayer()));
        return readiness;
    }

    public static boolean safeRoute(boolean explicitlyVerified, Auth auth) {
        return explicitlyVerified && auth instanceof Auth.Velocity;
    }

    public boolean accept(Player player, String channel, byte[] payload) {
        if (!CHANNEL.equals(channel) || !Arrays.equals(QUEST_UI_READY, payload) || !trusted(player)) return false;
        player.setTag(PACK_READY, true);
        return true;
    }

    public boolean ready(Player player) { return trusted(player) && Boolean.TRUE.equals(player.getTag(PACK_READY)); }

    public void clear(Player player) { player.removeTag(PACK_READY); }

    private boolean trusted(Player player) {
        return player.isOnline() && !player.isRemoved() && BedrockInventoryBridge.isBedrock(player)
                && player.getPlayerConnection().getServerState() == ConnectionState.PLAY
                && player.getPlayerConnection().getClientState() == ConnectionState.PLAY
                && route.test(player) && current.test(player);
    }

    private static byte[] message() {
        var bytes = new ByteArrayOutputStream();
        try (var writer = new DataOutputStream(bytes)) {
            writer.writeUTF("bedrock_quest_hud_v2_ready");
            return bytes.toByteArray();
        } catch (IOException impossible) { throw new java.io.UncheckedIOException(impossible); }
    }
}
