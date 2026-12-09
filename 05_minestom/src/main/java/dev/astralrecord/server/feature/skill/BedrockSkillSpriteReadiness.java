package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.skill.input.ActionRingIcons;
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
public final class BedrockSkillSpriteReadiness {
    private static final String VERIFIED_ROUTE = "astralrecord.skillEffects.verifiedVelocityPackRoute";
    private static final String CHANNEL = "astralrecord:network";
    private static final byte[] READY = utf("skill_effects_v2_ready");
    private static final Tag<Boolean> PACK = Tag.Transient("astralrecord:verified_skill_effect_sprite_pack");
    private static final Tag<Boolean> ICON_PACK = Tag.Transient("astralrecord:verified_skill_icon_pack");
    private static final byte[] ICON_READY = iconNotification(ActionRingIcons.bedrockRevision());
    private static final Tag<Boolean> TOOLTIP_PACK = Tag.Transient("astralrecord:verified_skill_tooltip_pack");
    private static final byte[] TOOLTIP_READY = utf("skill_tooltips_v1_ready");
    private final Predicate<Player> currentConnection;
    private final boolean effectsEnabled;

    public BedrockSkillSpriteReadiness(Predicate<Player> currentConnection) {
        this(currentConnection, true);
    }

    private BedrockSkillSpriteReadiness(Predicate<Player> currentConnection, boolean effectsEnabled) {
        this.currentConnection = currentConnection;
        this.effectsEnabled = effectsEnabled;
    }

    /** Velocity のパック通知を接続ごとに受ける。戦闘演出には運用環境での経路確認も必要。 */
    public static BedrockSkillSpriteReadiness install() {
        var auth = MinecraftServer.process().auth();
        if (!(auth instanceof Auth.Velocity)) return new BedrockSkillSpriteReadiness(player -> false, false);
        var readiness = new BedrockSkillSpriteReadiness(player ->
                MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid()) == player,
                safeRoute(Boolean.getBoolean(VERIFIED_ROUTE), auth));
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
        if (effectsEnabled && Arrays.equals(READY, message)) player.setTag(PACK, true);
        else if (Arrays.equals(ICON_READY, message)) player.setTag(ICON_PACK, true);
        else if (Arrays.equals(TOOLTIP_READY, message)) player.setTag(TOOLTIP_PACK, true);
        else return false;
        return true;
    }

    public boolean ready(Player player) { return current(player) && Boolean.TRUE.equals(player.getTag(PACK)); }

    public boolean iconsReady(Player player) { return current(player) && Boolean.TRUE.equals(player.getTag(ICON_PACK)); }

    public boolean tooltipsReady(Player player) { return current(player) && Boolean.TRUE.equals(player.getTag(TOOLTIP_PACK)); }

    public void clear(Player player) {
        player.removeTag(PACK);
        player.removeTag(ICON_PACK);
        player.removeTag(TOOLTIP_PACK);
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

    public static byte[] iconNotification(String revision) {
        byte[] type = utf("action_ring_hud_ready");
        byte[] version = utf(revision);
        return ByteBuffer.allocate(type.length + version.length).put(type).put(version).array();
    }
}
