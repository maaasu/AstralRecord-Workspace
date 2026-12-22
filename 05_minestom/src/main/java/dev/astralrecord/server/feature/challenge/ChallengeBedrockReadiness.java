package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.infrastructure.network.BedrockVelocityPackRoute;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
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
public final class ChallengeBedrockReadiness {
    private static final String CHANNEL = "astralrecord:network";
    private static final byte[] COUNTDOWN = utf("challenge_countdown_v1_ready");
    private static final byte[] CLEAR = utf("dungeon_clear_sound_v1_ready");
    private static final byte[] OVERHEAD = utf("mob_overhead_v1_ready");
    private static final byte[] STELLA_TABLE = utf("stella_map_table_v2_ready");
    private static final byte[] STELLA_TABLE_V3 = utf("stella_map_table_v3_ready");
    private static final byte[] REWARD_PLAQUE = utf("combat_reward_plaque_ready");
    private static final byte[] REWARD_PLAQUE_TIMING = utf("combat_reward_plaque_timing_ready");
    private static final byte[] REWARD_PLAQUE_WIDTH = utf("combat_reward_plaque_width_ready");
    private static final Tag<Boolean> REWARD_PACK = Tag.Transient("astralrecord:verified_combat_reward_plaque");
    private static final Tag<Boolean> REWARD_TIMING = Tag.Transient("astralrecord:verified_combat_reward_plaque_timing");
    private static final Tag<Boolean> REWARD_WIDTH = Tag.Transient("astralrecord:verified_combat_reward_plaque_width");
    private static final Tag<Boolean> COUNTDOWN_PACK = Tag.Transient("astralrecord:verified_challenge_countdown_pack");
    private static final Tag<Boolean> CLEAR_PACK = Tag.Transient("astralrecord:verified_dungeon_clear_pack");
    private static final Tag<Boolean> OVERHEAD_PACK = Tag.Transient("astralrecord:verified_mob_overhead_pack");
    private static final Tag<Boolean> STELLA_TABLE_PACK = Tag.Transient("astralrecord:verified_stella_map_table_v2");
    private static final Tag<Boolean> STELLA_TABLE_V3_PACK = Tag.Transient("astralrecord:verified_stella_map_table_v3");
    private final Predicate<Player> currentConnection;
    private final boolean countdownEnabled, clearEnabled, overheadEnabled;

    public ChallengeBedrockReadiness(Predicate<Player> currentConnection, boolean countdownEnabled, boolean clearEnabled, boolean overheadEnabled) {
        this.currentConnection = currentConnection;
        this.countdownEnabled = countdownEnabled;
        this.clearEnabled = clearEnabled;
        this.overheadEnabled = overheadEnabled;
    }

    /** 接続元を制限した Modern Forwarding と対象経路が運用で確認済みの場合だけ待ち受ける。 */
    public static ChallengeBedrockReadiness install() {
        var auth = MinecraftServer.process().auth();
        boolean verified = BedrockVelocityPackRoute.isVerified(auth);
        // 戦績プレート・測量卓の通知は、ほかの演出の有効化とは独立して Velocity から届く。
        if (!(auth instanceof Auth.Velocity)) return new ChallengeBedrockReadiness(player -> false, false, false, false);
        var readiness = new ChallengeBedrockReadiness(player ->
                MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid()) == player,
                verified, verified, verified);
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPluginMessageEvent.class, event ->
                readiness.accept(event.getPlayer(), event.getIdentifier(), event.getMessage()));
        events.addListener(PlayerDisconnectEvent.class, event -> readiness.clear(event.getPlayer()));
        return readiness;
    }

    public static boolean safeRoute(boolean explicit, Auth auth) {
        return explicit && auth instanceof Auth.Velocity;
    }

    public boolean accept(Player player, String channel, byte[] message) {
        if (!CHANNEL.equals(channel) || !current(player)) return false;
        if (countdownEnabled && Arrays.equals(COUNTDOWN, message)) player.setTag(COUNTDOWN_PACK, true);
        else if (clearEnabled && Arrays.equals(CLEAR, message)) player.setTag(CLEAR_PACK, true);
        else if (overheadEnabled && Arrays.equals(OVERHEAD, message)) player.setTag(OVERHEAD_PACK, true);
        else if (Arrays.equals(STELLA_TABLE_V3, message)) {
            player.setTag(STELLA_TABLE_V3_PACK, true);
            player.setTag(STELLA_TABLE_PACK, true);
        }
        else if (Arrays.equals(STELLA_TABLE, message)) player.setTag(STELLA_TABLE_PACK, true);
        else if (Arrays.equals(REWARD_PLAQUE, message)) player.setTag(REWARD_PACK, true);
        else if (Arrays.equals(REWARD_PLAQUE_TIMING, message)) player.setTag(REWARD_TIMING, true);
        else if (Arrays.equals(REWARD_PLAQUE_WIDTH, message)) player.setTag(REWARD_WIDTH, true);
        else return false;
        return true;
    }

    public boolean ready(Player player) {
        return countdownEnabled && current(player) && Boolean.TRUE.equals(player.getTag(COUNTDOWN_PACK));
    }

    public boolean dungeonClearReady(Player player) {
        return clearEnabled && current(player) && Boolean.TRUE.equals(player.getTag(CLEAR_PACK));
    }

    public boolean mobOverheadReady(Player player) {
        return overheadEnabled && current(player) && Boolean.TRUE.equals(player.getTag(OVERHEAD_PACK));
    }

    public boolean stellaMapTableReady(Player player) {
        return current(player) && Boolean.TRUE.equals(player.getTag(STELLA_TABLE_PACK));
    }

    public boolean stellaMapTableV3Ready(Player player) {
        return current(player) && Boolean.TRUE.equals(player.getTag(STELLA_TABLE_V3_PACK));
    }

    public void clear(Player player) {
        player.removeTag(REWARD_PACK);
        player.removeTag(REWARD_TIMING);
        player.removeTag(REWARD_WIDTH);
        player.removeTag(COUNTDOWN_PACK);
        player.removeTag(CLEAR_PACK);
        player.removeTag(OVERHEAD_PACK);
        player.removeTag(STELLA_TABLE_PACK);
        player.removeTag(STELLA_TABLE_V3_PACK);
    }

    public static boolean combatRewardPlaqueReady(Player player, boolean extendedTime, boolean extendedWidth) {
        return Boolean.TRUE.equals(player.getTag(REWARD_PACK))
                && (!extendedTime || Boolean.TRUE.equals(player.getTag(REWARD_TIMING)))
                && (!extendedWidth || Boolean.TRUE.equals(player.getTag(REWARD_WIDTH)));
    }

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
