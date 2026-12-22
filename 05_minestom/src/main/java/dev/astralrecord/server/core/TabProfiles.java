package dev.astralrecord.server.core;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.player.FieldAfk;

/** 全チャンネルのTabを描画するVelocityへ、確定済みの公開キャラクター情報だけを渡す。 */
public final class TabProfiles {
    private static final String CHANNEL = "astralrecord:network";
    private static final int PUBLISH_GROUPS = 4;
    private static final int REFRESH_INTERVAL = 5;
    private static final int ADMIN_MODE = 2;
    private static final java.util.regex.Pattern COLOR_CODE = java.util.regex.Pattern.compile("(?i)&([0-9a-fk-or])");

    private final PlayerSessions sessions;
    private final MasterData masters;
    private final String channelName;
    private final FieldAfk afk;
    private final TabAccountBenefits benefits;
    private final Map<Player, Sent> sent = new HashMap<>();
    private MasterData.Snapshot cachedClassMasters;
    private final Map<String, ClassMeta> cachedClasses = new HashMap<>();
    private int nextGroup;
    private long cycle;

    private record ClassMeta(String shortName, Integer maxLevel) {
        static final ClassMeta EMPTY = new ClassMeta(null, null);

        static ClassMeta from(JsonObject master) {
            if (master == null) return EMPTY;
            var shortNameEl = master.get("shortName");
            String shortName = (shortNameEl == null || shortNameEl.isJsonNull() || shortNameEl.getAsString().isBlank())
                    ? null : COLOR_CODE.matcher(shortNameEl.getAsString()).replaceAll("§$1");
            var maxLevelEl = master.get("maxLevel");
            Integer maxLevel = (maxLevelEl == null || maxLevelEl.isJsonNull()) ? null : maxLevelEl.getAsInt();
            return new ClassMeta(shortName, maxLevel);
        }
    }

    public TabProfiles(PlayerSessions sessions, MasterData masters, String channelName, FieldAfk afk) {
        this(sessions, masters, channelName, afk, null);
    }

    public TabProfiles(PlayerSessions sessions, MasterData masters, String channelName, FieldAfk afk, TabAccountBenefits benefits) {
        this.sessions = sessions;
        this.masters = masters;
        this.channelName = channelName;
        this.afk = afk;
        this.benefits = benefits;
    }

    public void register() {
        var scheduler = MinecraftServer.getSchedulerManager();
        var interval = TaskSchedule.tick(20 / PUBLISH_GROUPS);
        var task = scheduler.scheduleTask(Perf.section("core.tab_profiles").wrap(this::publish),
                interval, interval);
        scheduler.buildShutdownTask(() -> {
            task.cancel();
            if (benefits != null) benefits.close();
        });
    }

    private void publish() {
        // 接続ごとの判定は毎秒、変更のない情報の再送は5秒ごとに維持する。
        int group = nextGroup;
        nextGroup = (group + 1) % PUBLISH_GROUPS;
        if (group == 0) cycle++;
        boolean cleanup = nextGroup == 0;
        var players = MinecraftServer.getConnectionManager().getOnlinePlayers();
        if (cleanup) sent.keySet().removeIf(player -> !player.isOnline() || sessions.get(player) == null);
        if (players.isEmpty()) {
            if (cleanup && benefits != null) benefits.retainConnections(java.util.Set.of());
            return;
        }
        var master = masters.snapshot();
        if (cachedClassMasters != master) {
            cachedClasses.clear();
            cachedClassMasters = master;
        }
        // 特典の掃除には今回の送信対象だけでなく、公開可能な全接続を渡す。
        var benefitConnections = cleanup && benefits != null ? new HashSet<UUID>() : null;
        var now = benefits == null ? null : Instant.now();
        for (var player : players) {
            boolean due = Math.floorMod(player.getEntityId(), PUBLISH_GROUPS) == group;
            if (!due && benefitConnections == null) continue;
            var connection = player.getPlayerConnection();
            if (!player.isOnline() || connection.getServerState() != ConnectionState.PLAY
                    || connection.getClientState() != ConnectionState.PLAY) continue;
            var session = sessions.get(player);
            if (session == null || session.joining || session.reloading || session.transferring) continue;
            long generation = session.characterGeneration;
            var character = session.character;
            if (character != null && !player.getUuid().equals(character.playerId())) continue;
            if (character != null && benefitConnections != null) benefitConnections.add(session.connectionIdentity());
            if (!due) continue;
            var previous = sent.get(player);
            if (character == null && previous == null) continue;
            var tier = TabAccountBenefits.Tier.NONE;
            if (benefits != null && character != null) {
                var owner = new TabAccountBenefits.Owner(session.connectionIdentity(), character.accountId(), generation);
                benefits.refresh(player, owner, now);
                tier = benefits.currentTier(owner, now);
            }
            var info = character == null ? PublicProfile.unselected(player.getUsername())
                    : PublicProfile.fromCached(character, classMeta(master, character.classId()),
                            afk.isAfk(player), tier);
            if (!sessions.isCurrent(player, session) || !player.isOnline() || session.joining || session.reloading
                    || session.transferring || session.characterGeneration != generation || session.character != character) continue;
            if (previous == null || !previous.profile().equals(info) || cycle - previous.cycle() >= REFRESH_INTERVAL) {
                player.sendPluginMessage(CHANNEL, encode(player.getUuid(), player.getUsername(), channelName, info));
                sent.put(player, new Sent(info, cycle));
            }
        }
        if (benefitConnections != null) benefits.retainConnections(benefitConnections);
    }

    private ClassMeta classMeta(MasterData.Snapshot master, String classId) {
        if (classId == null) return ClassMeta.EMPTY;
        return cachedClasses.computeIfAbsent(classId, id -> ClassMeta.from(master.characterClass(id)));
    }

    private record Sent(PublicProfile profile, long cycle) {}

    public record PublicProfile(String name, int classLevel, String job, boolean afk, boolean classLevelMax,
                         boolean accountNameOnly, Integer playerLevel, TabAccountBenefits.Tier vipTier) {
        public PublicProfile(String name, int classLevel, String job, boolean afk, boolean classLevelMax,
                      boolean accountNameOnly, Integer playerLevel) {
            this(name, classLevel, job, afk, classLevelMax, accountNameOnly, playerLevel, TabAccountBenefits.Tier.NONE);
        }

        public static PublicProfile from(CharacterState character, JsonObject master, boolean afk) {
            return from(character, master, afk, TabAccountBenefits.Tier.NONE);
        }

        static PublicProfile fromCached(CharacterState character, ClassMeta meta, boolean afk, TabAccountBenefits.Tier tier) {
            String name = character.name() + "#" + character.slotIndex();
            if (character.mode() == ADMIN_MODE)
                return new PublicProfile(name, 0, "", false, false, true, character.level(), tier);
            String job = meta.shortName() != null
                    ? meta.shortName() : COLOR_CODE.matcher(character.className()).replaceAll("§$1");
            boolean max = meta.maxLevel() != null && character.classLevel() >= meta.maxLevel();
            return new PublicProfile(name, character.classLevel(), job, afk, max, false, character.level(), tier);
        }

        public static PublicProfile from(CharacterState character, JsonObject master, boolean afk, TabAccountBenefits.Tier tier) {
            String name = character.name() + "#" + character.slotIndex();
            if (character.mode() == ADMIN_MODE)
                return new PublicProfile(name, 0, "", false, false, true, character.level(), tier);
            var shortName = master == null ? null : master.get("shortName");
            String job = shortName == null || shortName.isJsonNull() || shortName.getAsString().isBlank()
                    ? character.className() : shortName.getAsString();
            var maxLevel = master == null ? null : master.get("maxLevel");
            boolean max = maxLevel != null && !maxLevel.isJsonNull()
                    && character.classLevel() >= maxLevel.getAsInt();
            return new PublicProfile(name, character.classLevel(), COLOR_CODE.matcher(job).replaceAll("§$1"),
                    afk, max, false, character.level(), tier);
        }

        public static PublicProfile unselected(String mcid) {
            return new PublicProfile(mcid, 0, "", false, false, true, null);
        }
    }

    /** PaperのBackendProtocol.sendMetadataと同じ順序。未取得の権限やVIPを推測しない。 */
    public static byte[] encode(UUID playerId, String mcid, String channel, PublicProfile profile) {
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
            output.writeUTF(profile.vipTier().name());
            if (profile.playerLevel() != null) output.writeInt(profile.playerLevel());
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }
}
