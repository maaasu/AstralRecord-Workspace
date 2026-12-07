package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Predicate;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.tag.Tag;

/** Geyser 経由で演出を使えるかだけを表す。権限や戦闘判定には使わない。 */
final class ChallengeCountdownBedrockReadiness {
    private static final String VERIFIED_ROUTE = "astralrecord.challengeCountdown.verifiedVelocityPackRoute";
    private static final String CHANNEL = "astralrecord:network";
    private static final byte[] READY = utf("challenge_countdown_v1_ready");
    private static final Tag<Boolean> PACK = Tag.Transient("astralrecord:verified_challenge_countdown_pack");
    private final Predicate<Player> currentConnection;

    ChallengeCountdownBedrockReadiness(Predicate<Player> currentConnection) {
        this.currentConnection = currentConnection;
    }

    /** 接続元を制限した Modern Forwarding と対象経路が運用で確認済みの場合だけ待ち受ける。 */
    static ChallengeCountdownBedrockReadiness install() {
        if (!safeRoute(Boolean.getBoolean(VERIFIED_ROUTE), MinecraftServer.process().auth()))
            return new ChallengeCountdownBedrockReadiness(player -> false);
        var readiness = new ChallengeCountdownBedrockReadiness(player ->
                MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid()) == player);
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPluginMessageEvent.class, event ->
                readiness.accept(event.getPlayer(), event.getIdentifier(), event.getMessage()));
        events.addListener(PlayerDisconnectEvent.class, event -> readiness.clear(event.getPlayer()));
        return readiness;
    }

    static boolean safeRoute(boolean explicit, Auth auth) {
        return explicit && auth instanceof Auth.Velocity;
    }

    boolean accept(Player player, String channel, byte[] message) {
        if (!CHANNEL.equals(channel) || !Arrays.equals(READY, message) || !current(player)) return false;
        player.setTag(PACK, true);
        return true;
    }

    boolean ready(Player player) { return current(player) && Boolean.TRUE.equals(player.getTag(PACK)); }

    void clear(Player player) { player.removeTag(PACK); }

    private boolean current(Player player) {
        return player.isOnline() && !player.isRemoved() && BedrockInventoryBridge.isBedrock(player)
                && player.getPlayerConnection().getServerState() == ConnectionState.PLAY
                && player.getPlayerConnection().getClientState() == ConnectionState.PLAY
                && currentConnection.test(player);
    }

    private static byte[] utf(String word) {
        byte[] data = word.getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(data.length + 2).putShort((short) data.length).put(data).array();
    }

}
