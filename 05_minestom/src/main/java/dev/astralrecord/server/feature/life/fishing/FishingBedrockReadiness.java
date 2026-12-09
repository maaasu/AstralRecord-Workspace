package dev.astralrecord.server.feature.life.fishing;

import dev.astralrecord.server.feature.life.fishing.gui.FishingViewCapabilities;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.tag.Tag;

/** 確認済みの非公開 Velocity 経路がない場合、統合版は通常のフォールバックを使う。 */
public final class FishingBedrockReadiness {
    public static final String VERIFIED_ROUTE = "astralrecord.fishing.verifiedVelocityPackRoute";
    public static final String CHANNEL = "astralrecord:network";
    private static final byte[] MARKERS = message("fishing_ready");
    private static final byte[] SOUNDS = message("gameplay_sounds_ready");
    private static final Tag<Boolean> FISHING = Tag.Transient("astralrecord:fishing_bedrock_markers");
    private static final Tag<Boolean> AUDIO = Tag.Transient("astralrecord:fishing_bedrock_sounds");
    private final Predicate<Player> route, current;

    public FishingBedrockReadiness(Predicate<Player> route, Predicate<Player> current) {
        this.route = Objects.requireNonNull(route);
        this.current = Objects.requireNonNull(current);
    }

    public static FishingBedrockReadiness install(EventNode<Event> events) {
        if (!safeRoute(Boolean.getBoolean(VERIFIED_ROUTE), MinecraftServer.process().auth()))
            return new FishingBedrockReadiness(player -> false, player -> false);
        var readiness = new FishingBedrockReadiness(player -> true,
                player -> MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid()) == player);
        events.addListener(PlayerPluginMessageEvent.class, event ->
                readiness.accept(event.getPlayer(),event.getIdentifier(),event.getMessage()));
        events.addListener(PlayerDisconnectEvent.class, event -> readiness.clear(event.getPlayer()));
        return readiness;
    }

    public static boolean safeRoute(boolean operatorVerified, Auth auth) {
        return operatorVerified && auth instanceof Auth.Velocity;
    }

    public boolean accept(Player player, String channel, byte[] payload) {
        if (!CHANNEL.equals(channel) || !trusted(player)) return false;
        if (Arrays.equals(MARKERS,payload)) player.setTag(FISHING,true);
        else if (Arrays.equals(SOUNDS,payload)) player.setTag(AUDIO,true);
        else return false;
        return true;
    }

    public FishingViewCapabilities capabilities(Player player) {
        var fallback = FishingViewCapabilities.fallback(player);
        if (!trusted(player)) return fallback;
        return new FishingViewCapabilities(fallback.client(),false,
                Boolean.TRUE.equals(player.getTag(FISHING)),Boolean.TRUE.equals(player.getTag(AUDIO)));
    }

    public void clear(Player player) {
        player.removeTag(FISHING);
        player.removeTag(AUDIO);
    }

    private boolean trusted(Player player) {
        return player.isOnline() && !player.isRemoved() && BedrockInventoryBridge.isBedrock(player)
                && player.getPlayerConnection().getServerState()==ConnectionState.PLAY
                && player.getPlayerConnection().getClientState()==ConnectionState.PLAY
                && route.test(player) && current.test(player);
    }

    private static byte[] message(String value) {
        var data = value.getBytes(StandardCharsets.US_ASCII);
        var framed = new byte[data.length+2];
        framed[1]=(byte)data.length;
        System.arraycopy(data,0,framed,2,data.length);
        return framed;
    }
}
