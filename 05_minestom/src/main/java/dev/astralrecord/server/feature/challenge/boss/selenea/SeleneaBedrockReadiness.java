package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.tag.Tag;

/** Presentation-only acknowledgement from the private proxy route; not a player permission. */
public final class SeleneaBedrockReadiness {
    public static final String VERIFIED_ROUTE_FLAG="astralrecord.boss.selenea.verifiedVelocityPackRoute";
    public static final String CHANNEL = "astralrecord:network";
    private static final byte[] MESSAGE = asciiUtf("selenea_ready");
    private static final Tag<Boolean> PACK = Tag.Transient("astralrecord:verified_selenea_bedrock_pack");
    private final Predicate<Player> verifiedProxyRoute;
    private final Predicate<Player> currentBedrockSession;

    public SeleneaBedrockReadiness(Predicate<Player> verifiedProxyRoute, Predicate<Player> currentBedrockSession) {
        this.verifiedProxyRoute = verifiedProxyRoute;
        this.currentBedrockSession = currentBedrockSession;
    }

    /** The operator confirms a private Modern-Forwarding backend and the channel-filtering AstralRecord proxy. */
    public static SeleneaBedrockReadiness install() {
        if(!verifiedRoute(Boolean.getBoolean(VERIFIED_ROUTE_FLAG),MinecraftServer.process().auth())) {
            return new SeleneaBedrockReadiness(p->false,p->false);
        }
        var readiness=new SeleneaBedrockReadiness(p->true,
                p->MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(p.getUuid())==p);
        var events=MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPluginMessageEvent.class,
                event->readiness.accept(event.getPlayer(),event.getIdentifier(),event.getMessage()));
        events.addListener(PlayerDisconnectEvent.class,event->readiness.clear(event.getPlayer()));
        return readiness;
    }

    public static boolean verifiedRoute(boolean operatorVerified,Auth auth) {
        return operatorVerified && auth instanceof Auth.Velocity;
    }

    /** Invoke only from the backend listener behind the installed channel-filtering proxy. */
    public boolean accept(Player player, String channel, byte[] payload) {
        if (!CHANNEL.equals(channel) || !Arrays.equals(MESSAGE, payload) || !current(player)) return false;
        player.setTag(PACK,true);
        return true;
    }

    public boolean ready(Player player) { return current(player) && Boolean.TRUE.equals(player.getTag(PACK)); }

    public void clear(Player connection) { connection.removeTag(PACK); }

    private boolean current(Player p) {
        return p.isOnline() && !p.isRemoved() && p.getPlayerConnection().getServerState()==ConnectionState.PLAY
                && p.getPlayerConnection().getClientState()==ConnectionState.PLAY
                && verifiedProxyRoute.test(p) && currentBedrockSession.test(p);
    }

    private static byte[] asciiUtf(String value) {
        byte[] word = value.getBytes(StandardCharsets.US_ASCII);
        byte[] wire = new byte[word.length+2];
        wire[1]=(byte)word.length;
        System.arraycopy(word,0,wire,2,word.length);
        return wire;
    }
}
