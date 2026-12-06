package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.timer.TaskSchedule;

/** 全チャンネルのTabを描画するVelocityへ、確定済みの公開キャラクター情報だけを渡す。 */
final class TabProfiles {
    private static final String CHANNEL = "astralrecord:network";
    private static final int REFRESH_INTERVAL = 5;
    private static final int ADMIN_MODE = 2;

    private final PlayerSessions sessions;
    private final MasterData masters;
    private final String channelName;
    private final FieldAfk afk;
    private final Map<Player, Sent> sent = new HashMap<>();
    private long cycle;

    TabProfiles(PlayerSessions sessions, MasterData masters, String channelName, FieldAfk afk) {
        this.sessions = sessions;
        this.masters = masters;
        this.channelName = channelName;
        this.afk = afk;
    }

    void register() {
        var scheduler = MinecraftServer.getSchedulerManager();
        var task = scheduler.scheduleTask(this::publish, TaskSchedule.tick(20), TaskSchedule.tick(20));
        scheduler.buildShutdownTask(task::cancel);
    }

    private void publish() {
        cycle++;
        var players = new HashSet<>(MinecraftServer.getConnectionManager().getOnlinePlayers());
        sent.keySet().retainAll(players);
        var master = masters.snapshot();
        var jobs = new HashMap<String, JsonObject>();
        for (var player : players) {
            var connection = player.getPlayerConnection();
            if (!player.isOnline() || connection.getServerState() != ConnectionState.PLAY
                    || connection.getClientState() != ConnectionState.PLAY) continue;
            var session = sessions.get(player);
            if (session == null || session.joining || session.reloading || session.transferring) continue;
            var character = session.character;
            var previous = sent.get(player);
            if (character != null && !player.getUuid().equals(character.playerId())) continue;
            if (character == null && previous == null) continue;
            var info = character == null ? PublicProfile.unselected(player.getUsername())
                    : PublicProfile.from(character, jobs.computeIfAbsent(character.classId(), master::characterClass),
                            afk.isAfk(player));
            if (previous == null || !previous.profile().equals(info) || cycle - previous.cycle() >= REFRESH_INTERVAL) {
                player.sendPluginMessage(CHANNEL, encode(player.getUuid(), player.getUsername(), channelName, info));
                sent.put(player, new Sent(info, cycle));
            }
        }
    }

    private record Sent(PublicProfile profile, long cycle) {}

    record PublicProfile(String name, int classLevel, String job, boolean afk, boolean classLevelMax,
                         boolean accountNameOnly, Integer playerLevel) {
        static PublicProfile from(CharacterState character, JsonObject master, boolean afk) {
            String name = character.name() + "#" + character.slotIndex();
            if (character.mode() == ADMIN_MODE)
                return new PublicProfile(name, 0, "", false, false, true, character.level());
            var shortName = master == null ? null : master.get("shortName");
            String job = shortName == null || shortName.isJsonNull() || shortName.getAsString().isBlank()
                    ? character.className() : shortName.getAsString();
            var maxLevel = master == null ? null : master.get("maxLevel");
            boolean max = maxLevel != null && !maxLevel.isJsonNull()
                    && character.classLevel() >= maxLevel.getAsInt();
            return new PublicProfile(name, character.classLevel(), job.replaceAll("(?i)&([0-9a-fk-or])", "§$1"),
                    afk, max, false, character.level());
        }

        static PublicProfile unselected(String mcid) {
            return new PublicProfile(mcid, 0, "", false, false, true, null);
        }
    }

    /** PaperのBackendProtocol.sendMetadataと同じ順序。未取得の権限やVIPを推測しない。 */
    static byte[] encode(UUID playerId, String mcid, String channel, PublicProfile profile) {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeUTF("metadata");
            output.writeUTF(playerId.toString());
            output.writeUTF(mcid);
            output.writeUTF(channel);
            output.writeUTF(profile.name());
            output.writeInt(profile.classLevel());
            output.writeUTF(profile.job());
            output.writeBoolean(profile.afk());
            output.writeInt(0);
            output.writeBoolean(profile.classLevelMax());
            output.writeBoolean(profile.accountNameOnly());
            output.writeUTF("NONE");
            if (profile.playerLevel() != null) output.writeInt(profile.playerLevel());
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }
}
