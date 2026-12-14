package dev.astralrecord.server.feature.account.history.telemetry;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.account.history.telemetry.CombatTelemetryTracker.ActorSnapshot;
import dev.astralrecord.server.feature.account.history.telemetry.CombatTelemetryTracker.ContextType;
import dev.astralrecord.server.feature.account.history.telemetry.CombatTelemetryTracker.HitInput;
import dev.astralrecord.server.feature.account.history.telemetry.CombatTelemetryTracker.SourceType;
import dev.astralrecord.server.feature.account.history.telemetry.CombatTelemetryTracker.TargetSnapshot;
import dev.astralrecord.server.feature.account.history.telemetry.LocalTelemetryWriter.Stream;
import dev.astralrecord.server.feature.challenge.ChallengeRuns;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Outcome;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.feature.economy.trade.TradeService.Offer;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/**
 * Minestom ゲームサーバーのプレイ統計・チャット履歴・攻略履歴・ビルド構成スナップショットを
 * ローカルファイルへ安全に記録するファサード。
 *
 * <p>すべての公開メソッドは例外を握りつぶして警告ログのみを出し、ゲームプレイ処理を絶対に中断しない。
 */
public final class PlayerTelemetryService implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(PlayerTelemetryService.class.getName());
    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cc}");
    private static final Set<String> SENSITIVE_COMMANDS = Set.of(
            "login", "register", "password", "passwd", "changepassword", "token", "secret");
    // 専用のチャットチャンネル（WHISPER / ITEM_SHARE / ADMIN_ANNOUNCE）へ構造化記録されるため COMMAND 側での二重記録と秘密本文混入を避ける。
    private static final Set<String> DEDICATED_CHAT_COMMANDS = Set.of(
            "msg", "message", "tell", "w", "whisper", "showitem", "si", "adminmessage", "adminmsg");
    private static final int MAX_TEXT_LENGTH = 1_000;

    private record LastSnapshot(UUID accountId, String hash) {}

    /** 1 プレイヤーの現在状態を取得するための軽量コンテキスト供給子。 */
    public interface ContextProvider {
        CharacterState character(Player player);
        String worldId(Instance instance);
        Run activeChallenge(Player player);
        int partySize(UUID userUuid);
        boolean isDummy(LivingEntity entity);
        boolean isAdmin(Player player);
        String masterRevision();
    }

    private final LocalTelemetryWriter writer;
    private final CombatTelemetryTracker combat;
    private final ContextProvider context;
    private final ConcurrentHashMap<UUID, LastSnapshot> lastSnapshotHashes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CharacterState> lastKnownCharacters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Instant> loginTimes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Instant> challengeStarts = new ConcurrentHashMap<>();
    private final ScheduledExecutorService sweeper;
    private final AtomicBoolean closed = new AtomicBoolean();

    public PlayerTelemetryService(Path serverRoot, String serverId, String channelName, ContextProvider context) {
        this.context = context;
        this.writer = new LocalTelemetryWriter(serverRoot, serverId, channelName);
        this.combat = new CombatTelemetryTracker(this::emitCombatRecord);
        this.sweeper = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("astral-telemetry-sweep").factory());
    }

    public void start() {
        safe(() -> {
            writer.start();
            sweeper.scheduleWithFixedDelay(
                    () -> safe(() -> combat.sweepIdle(CombatTelemetryTracker.FIELD_IDLE_TIMEOUT_MS)),
                    10L, 10L, TimeUnit.SECONDS);
        });
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) return;
        safe(() -> {
            sweeper.shutdownNow();
            try {
                sweeper.awaitTermination(1L, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            combat.flushAll("SERVER_STOP");
            writer.close();
        });
    }

    public Path telemetryRoot() {
        return writer.telemetryRoot();
    }

    public String serverId() {
        return writer.serverId();
    }

    /** エンベロープ組み立て済みのパフォーマンス計測レコードを perf ストリームへ非ブロッキングで投入する。 */
    public void recordPerf(Instant timestamp, JsonObject payload) {
        safe(() -> writer.enqueue(Stream.PERF, timestamp, payload));
    }

    public boolean inChallenge(Player player) {
        return player != null && context.activeChallenge(player) != null;
    }

    // =========================================================================
    // Combat stream
    // =========================================================================

    public void recordNormalAttack(Player player, LivingEntity target, String attackKind, String primaryElement,
                                   boolean missed, boolean critical, double healthDamage, double shieldDamage,
                                   double overkillDamage, boolean defeated) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            TargetSnapshot targetSnap = targetSnapshot(player, target);
            if (actor == null || targetSnap == null) return;
            combat.recordHit(new HitInput(targetSnap, actor, SourceType.NORMAL_ATTACK, 0L,
                    null, null, 0, List.of(), attackKind, primaryElement,
                    missed, critical, false, healthDamage, shieldDamage, overkillDamage,
                    0L, null, 0d, defeated));
        });
    }

    public void recordSkillHit(Player player, LivingEntity target, long castSeq, String skillId, String implId,
                               int skillLevel, Collection<String> sigils, String attackKind, String primaryElement,
                               boolean missed, boolean critical, boolean superCritical,
                               double healthDamage, double shieldDamage, double overkillDamage,
                               long castTimeMs, String resourceType, double resourceSpent, boolean defeated) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            TargetSnapshot targetSnap = targetSnapshot(player, target);
            if (actor == null || targetSnap == null) return;
            List<String> sigilList = sigils == null ? List.of() : List.copyOf(sigils);
            combat.recordHit(new HitInput(targetSnap, actor, SourceType.SKILL, castSeq,
                    skillId, implId, skillLevel, sigilList, attackKind, primaryElement,
                    missed, critical, superCritical, healthDamage, shieldDamage, overkillDamage,
                    castTimeMs, resourceType, resourceSpent, defeated));
        });
    }

    public void recordDotHit(Player player, LivingEntity target, String skillId, String implId,
                             String conditionType, double healthDamage, double overkillDamage, boolean defeated) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            TargetSnapshot targetSnap = targetSnapshot(player, target);
            if (actor == null || targetSnap == null) return;
            String effectiveSkill = skillId != null && !skillId.isBlank() ? skillId : conditionType;
            combat.recordHit(new HitInput(targetSnap, actor, SourceType.DOT, 0L,
                    effectiveSkill, implId, 0, List.of(), "DOT", conditionType,
                    false, false, false, healthDamage, 0d, overkillDamage,
                    0L, null, 0d, defeated));
        });
    }

    public void recordPetHit(Player owner, LivingEntity target, double healthDamage, double shieldDamage,
                             boolean critical, boolean defeated) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(owner);
            TargetSnapshot targetSnap = targetSnapshot(owner, target);
            if (actor == null || targetSnap == null) return;
            combat.recordHit(new HitInput(targetSnap, actor, SourceType.PET, 0L,
                    "pet_basic_attack", "pet_basic_attack", 0, List.of(), "PET", "NONE",
                    false, critical, false, healthDamage, shieldDamage, 0d,
                    0L, null, 0d, defeated));
        });
    }

    public void recordStarweaveHit(Player player, LivingEntity target, double healthDamage,
                                   boolean critical, boolean defeated) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            TargetSnapshot targetSnap = targetSnapshot(player, target);
            if (actor == null || targetSnap == null) return;
            combat.recordHit(new HitInput(targetSnap, actor, SourceType.STARWEAVE, 0L,
                    "starweave_followup", "starweave_followup", 0, List.of(), "RANGED", "NONE",
                    false, critical, false, healthDamage, 0d, 0d,
                    0L, null, 0d, defeated));
        });
    }

    public void recordSkillCastOutcome(Player player, String skillId, String implId, int skillLevel,
                                       Collection<String> sigils, boolean accepted, String outcomeReason,
                                       long castTimeMs, String resourceType, double resourceSpent) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            if (actor == null || skillId == null || skillId.isBlank()) return;
            List<String> sigilList = sigils == null ? List.of() : List.copyOf(sigils);
            if (!accepted) {
                combat.recordCastDenied(actor, skillId, implId, skillLevel, sigilList);
                return;
            }
            // バフ・回復・補助など非ダメージスキルも未使用扱いにならないよう活動ストリームへ使用実績を記録する。
            Instant now = Instant.now();
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "SKILL_CAST");
            obj.add("actor", actorJson(actor));
            obj.addProperty("skillId", skillId);
            if (implId != null) obj.addProperty("implId", implId);
            if (skillLevel > 0) obj.addProperty("skillLevel", skillLevel);
            if (!sigilList.isEmpty()) {
                var arr = new JsonArray();
                sigilList.forEach(arr::add);
                obj.add("sigilIds", arr);
            }
            if (castTimeMs > 0L) obj.addProperty("castTimeMs", castTimeMs);
            if (resourceType != null) obj.addProperty("resourceType", resourceType);
            if (resourceSpent > 0d) obj.addProperty("resourceSpent", round3(resourceSpent));
            if (outcomeReason != null) obj.addProperty("result", outcomeReason);
            Run run = context.activeChallenge(player);
            if (run != null) {
                obj.addProperty("challengeId", run.definition().id());
                obj.addProperty("runId", run.id().toString());
            } else {
                String world = context.worldId(player.getInstance());
                if (world != null) obj.addProperty("worldId", world);
            }
            writer.enqueue(Stream.ACTIVITY, now, obj);
        });
    }

    public void recordPlayerDamageTaken(Player victim, LivingEntity attacker, double amount, boolean lethal) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(victim);
            if (actor == null) return;
            UUID attackerId = attacker instanceof CombatMob mob ? mob.getUuid() : null;
            combat.recordDamageTaken(attackerId, actor, amount, lethal);
        });
    }

    public void recordPlayerDeathInCombat(Player victim, LivingEntity attacker) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(victim);
            if (actor == null) return;
            UUID attackerId = attacker instanceof CombatMob mob ? mob.getUuid() : null;
            combat.recordDeath(attackerId, actor);
        });
    }

    public void recordPlayerHeal(Player source, double amount) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(source);
            if (actor != null) combat.recordHealing(actor, amount);
        });
    }

    public void recordPlayerDodge(Player player, LivingEntity attacker, boolean evade) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            if (actor == null) return;
            UUID attackerId = attacker instanceof CombatMob mob ? mob.getUuid() : null;
            combat.recordDodge(attackerId, actor, evade);
        });
    }

    public void recordMobDefeated(CombatMob mob) {
        safe(() -> {
            if (mob != null) combat.flushMobDefeated(mob.getUuid(), mob.inChallenge());
        });
    }

    // =========================================================================
    // Chat stream
    // =========================================================================

    public void recordGlobalChat(Player sender, String message) {
        safe(() -> enqueueChat("GLOBAL", "global", sender, List.of(), message, null));
    }

    public void recordPartyChat(Player sender, UUID partyId, Collection<Player> members, String message) {
        safe(() -> {
            String roomId = partyId == null ? "party" : "party:" + partyId;
            enqueueChat("PARTY", roomId, sender, members == null ? List.of() : members, message, null);
        });
    }

    public void recordWhisper(Player sender, Player recipient, String message) {
        safe(() -> {
            String roomId = normalizedPairRoom(sender.getUuid(), recipient.getUuid());
            enqueueChat("WHISPER", roomId, sender, List.of(recipient), message, null);
        });
    }

    public void recordItemShare(Player sender, String itemId, String itemName) {
        safe(() -> {
            var meta = new JsonObject();
            if (itemId != null) meta.addProperty("itemId", itemId);
            if (itemName != null) meta.addProperty("itemName", plainText(itemName));
            enqueueChat("ITEM_SHARE", "global", sender, List.of(), "[アイテム共有] " + plainText(itemName), meta);
        });
    }

    public void recordAdminAnnouncement(Player senderOrNull, String message, int seconds) {
        safe(() -> {
            var meta = new JsonObject();
            meta.addProperty("durationSeconds", seconds);
            enqueueChat("ADMIN_ANNOUNCE", "global", senderOrNull, List.of(), plainText(message), meta);
        });
    }

    public void recordSystemMessage(String subType, Player relatedPlayerOrNull, String text) {
        safe(() -> {
            var meta = new JsonObject();
            if (subType != null) meta.addProperty("subType", subType);
            enqueueChat("SYSTEM", "system", relatedPlayerOrNull, List.of(), plainText(text), meta);
        });
    }

    public void recordCommand(Player sender, String rawCommand) {
        safe(() -> {
            if (sender == null || rawCommand == null || rawCommand.isBlank()) return;
            String sanitized = sanitizeCommand(rawCommand);
            String rootCmd = sanitized.startsWith("/") ? sanitized.substring(1) : sanitized;
            int space = rootCmd.indexOf(' ');
            String cmdName = (space < 0 ? rootCmd : rootCmd.substring(0, space)).toLowerCase(Locale.ROOT);
            if (DEDICATED_CHAT_COMMANDS.contains(cmdName)) return;
            // /party chat <msg> および /pt chat <msg> は PARTY チャンネルへ記録されるため重複除外する。
            if (("party".equals(cmdName) || "pt".equals(cmdName)) && space > 0) {
                String args = rootCmd.substring(space + 1).stripLeading();
                if (args.regionMatches(true, 0, "chat ", 0, 5) && !args.substring(5).isBlank()) return;
            }
            var meta = new JsonObject();
            meta.addProperty("command", cmdName);
            enqueueChat("COMMAND", "command", sender, List.of(), sanitized, meta);
        });
    }

    private void enqueueChat(String channel, String roomId, Player sender, Collection<Player> recipients,
                             String text, JsonObject meta) {
        String clean = sanitizeText(text);
        if (clean.isEmpty()) return;
        Instant now = Instant.now();
        var obj = baseEnvelope(now);
        obj.addProperty("msgId", UUID.randomUUID().toString());
        obj.addProperty("channel", channel);
        obj.addProperty("roomId", roomId);
        if (sender != null) {
            String worldId = context.worldId(sender.getInstance());
            if (worldId != null) obj.addProperty("worldId", worldId);
            obj.add("sender", chatUserJson(sender));
        }
        if (recipients != null && !recipients.isEmpty()) {
            var arr = new JsonArray();
            for (Player r : recipients) {
                if (r == null) continue;
                if (sender != null && r.getUuid().equals(sender.getUuid()) && !"PARTY".equals(channel)) continue;
                arr.add(chatRecipientJson(r));
            }
            if (!arr.isEmpty()) obj.add("recipients", arr);
        }
        obj.addProperty("text", clean);
        if (meta != null && !meta.isEmpty()) obj.add("meta", meta);
        writer.enqueue(Stream.CHAT, now, obj);
    }

    // =========================================================================
    // Challenge stream (VICTORY + DEFEAT + TIMEOUT + ABANDONED + STOPPED)
    // =========================================================================

    public void recordChallengeStarted(Run run) {
        safe(() -> {
            if (run == null) return;
            challengeStarts.put(run.id(), Instant.now());
        });
    }

    public void recordChallengeResolved(Run run, Outcome outcome, List<Player> eligible,
                                        ChallengeRuns.VictorySummary summary,
                                        Map<UUID, Double> distanceByPlayer, Map<UUID, Integer> samplesByPlayer) {
        safe(() -> {
            if (run == null || outcome == null) return;
            String outcomeName = outcome.name();
            combat.flushRun(run.id(), outcomeName);

            Instant endedAt = Instant.now();
            Instant startedAt = challengeStarts.remove(run.id());
            if (startedAt == null) startedAt = endedAt;
            long durationMs = Math.max(0L, endedAt.toEpochMilli() - startedAt.toEpochMilli());

            var obj = baseEnvelope(endedAt);
            obj.addProperty("runId", run.id().toString());
            obj.addProperty("challengeType", run.definition().type().name());
            obj.addProperty("challengeId", run.definition().id());
            obj.addProperty("challengeName", plainText(run.definition().name()));
            obj.addProperty("outcome", outcomeName);
            obj.addProperty("startedAt", startedAt.toString());
            obj.addProperty("endedAt", endedAt.toString());
            obj.addProperty("durationMs", durationMs);
            obj.addProperty("reachedStage", run.stage());

            Set<UUID> eligibleIds = new java.util.HashSet<>();
            if (eligible != null) {
                for (Player p : eligible) eligibleIds.add(p.getUuid());
            }

            var participantsArr = new JsonArray();
            List<Player> members = run.members();
            Set<UUID> emittedPlayers = new java.util.HashSet<>();
            for (Player member : members) {
                emittedPlayers.add(member.getUuid());
                participantsArr.add(challengeParticipantJson(member, summary,
                        eligibleIds.contains(member.getUuid()), distanceByPlayer, samplesByPlayer));
            }
            // 途中離脱等で members に残っていない戦績メンバーも漏らさず出力する。
            if (summary != null) {
                for (var member : summary.roster()) {
                    if (emittedPlayers.contains(member.id())) continue;
                    var pObj = new JsonObject();
                    pObj.addProperty("userUuid", member.id().toString());
                    pObj.addProperty("accountName", plainText(member.name()));
                    pObj.addProperty("damageDealt", round3(summary.damageFor(member.id())));
                    pObj.addProperty("damageTaken", round3(summary.takenFor(member.id())));
                    pObj.addProperty("healingDone", round3(summary.healingFor(member.id())));
                    pObj.addProperty("deaths", summary.deathsFor(member.id()));
                    pObj.addProperty("leftEarly", true);
                    participantsArr.add(pObj);
                }
            }
            obj.addProperty("partySize", Math.max(1, participantsArr.size()));
            obj.add("participants", participantsArr);
            writer.enqueue(Stream.CHALLENGE, endedAt, obj);
        });
    }

    public void recordChallengeClosed(UUID runId) {
        safe(() -> {
            if (runId == null) return;
            challengeStarts.remove(runId);
            combat.flushRun(runId, "CLOSED");
        });
    }

    // =========================================================================
    // Activity stream
    // =========================================================================

    public void recordLogin(Player player, CharacterState selected) {
        safe(() -> {
            if (player == null || selected == null) return;
            Instant now = Instant.now();
            loginTimes.put(player.getUuid(), now);
            lastKnownCharacters.put(player.getUuid(), selected);
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "SESSION_LOGIN");
            obj.add("actor", actorJson(actorSnapshot(player, selected)));
            if (player.getPlayerConnection().getRemoteAddress() instanceof InetSocketAddress peer
                    && peer.getAddress() != null) {
                String ipHash = writer.hashIp(peer.getAddress().getHostAddress());
                if (ipHash != null) obj.addProperty("ipHash", ipHash);
            }
            String world = context.worldId(player.getInstance());
            if (world != null) obj.addProperty("worldId", world);
            writer.enqueue(Stream.ACTIVITY, now, obj);
            recordSystemMessage("JOIN", player, selected.name() + " (" + player.getUsername() + ") がログインしました");
        });
    }

    public void recordLogout(Player player, CharacterState character) {
        safe(() -> {
            if (player == null) return;
            Instant now = Instant.now();
            Instant joined = loginTimes.remove(player.getUuid());
            combat.forgetPlayer(player.getUuid());
            lastSnapshotHashes.remove(player.getUuid());
            CharacterState remembered = lastKnownCharacters.remove(player.getUuid());
            CharacterState effective = character != null ? character : remembered;

            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "SESSION_LOGOUT");
            if (effective != null) {
                obj.add("actor", actorJson(actorSnapshot(player, effective)));
            } else {
                var actor = new JsonObject();
                actor.addProperty("userUuid", player.getUuid().toString());
                actor.addProperty("mcid", player.getUsername());
                obj.add("actor", actor);
            }
            if (joined != null) {
                obj.addProperty("sessionDurationMs", Math.max(0L, now.toEpochMilli() - joined.toEpochMilli()));
            }
            writer.enqueue(Stream.ACTIVITY, now, obj);
            String label = effective != null ? effective.name() + " (" + player.getUsername() + ")" : player.getUsername();
            recordSystemMessage("LEAVE", player, label + " がログアウトしました");
        });
    }

    public void recordPlayerDeath(Player victim, String causeMobId, String causeMobName, int causeMobLevel,
                                  boolean inChallenge, String challengeId) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(victim);
            if (actor == null) return;
            Instant now = Instant.now();
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "PLAYER_DEATH");
            obj.add("actor", actorJson(actor));
            if (causeMobId != null && !causeMobId.isBlank()) obj.addProperty("causeMobId", causeMobId);
            if (causeMobName != null && !causeMobName.isBlank()) obj.addProperty("causeMobName", plainText(causeMobName));
            if (causeMobLevel > 0) obj.addProperty("causeMobLevel", causeMobLevel);
            obj.addProperty("inChallenge", inChallenge);
            if (challengeId != null) obj.addProperty("challengeId", challengeId);
            String world = context.worldId(victim.getInstance());
            if (world != null) obj.addProperty("worldId", world);
            writer.enqueue(Stream.ACTIVITY, now, obj);
        });
    }

    public void recordTrade(UUID operationId, Player from, UUID fromAccount, String fromName,
                            Player to, UUID toAccount, String toName, Offer offer, MasterData.Snapshot definitions) {
        safe(() -> {
            if (from == null || to == null || offer == null) return;
            Instant now = Instant.now();
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "TRADE");
            if (operationId != null) obj.addProperty("operationId", operationId.toString());

            var source = new JsonObject();
            source.addProperty("userUuid", from.getUuid().toString());
            if (fromAccount != null) source.addProperty("accountId", fromAccount.toString());
            source.addProperty("mcid", from.getUsername());
            source.addProperty("accountName", fromName != null ? fromName : from.getUsername());
            obj.add("actor", source);

            var dest = new JsonObject();
            dest.addProperty("userUuid", to.getUuid().toString());
            if (toAccount != null) dest.addProperty("accountId", toAccount.toString());
            dest.addProperty("mcid", to.getUsername());
            dest.addProperty("accountName", toName != null ? toName : to.getUsername());
            obj.add("targetPlayer", dest);

            obj.addProperty("gold", offer.gold());
            var itemsArr = new JsonArray();
            for (var line : offer.items()) {
                var entry = line.entry();
                var itemObj = new JsonObject();
                itemObj.addProperty("itemId", entry.itemId());
                String displayName = entry.itemId();
                if (definitions != null) {
                    var def = definitions.item(entry.itemId());
                    if (def != null && def.has("name") && def.get("name").isJsonPrimitive()) {
                        displayName = plainText(def.get("name").getAsString());
                    }
                }
                itemObj.addProperty("itemName", displayName);
                itemObj.addProperty("quantity", line.quantity());
                itemsArr.add(itemObj);
            }
            obj.add("items", itemsArr);
            writer.enqueue(Stream.ACTIVITY, now, obj);
        });
    }

    public void recordLevelUp(Player player, int level, boolean rebirth, int classLevel) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            if (actor == null) return;
            Instant now = Instant.now();
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "LEVEL_UP");
            obj.add("actor", actorJson(actor));
            obj.addProperty("newLevel", level);
            obj.addProperty("newClassLevel", classLevel);
            obj.addProperty("rebirth", rebirth);
            writer.enqueue(Stream.ACTIVITY, now, obj);
        });
    }

    public void recordQuestComplete(Player player, String questId) {
        safe(() -> {
            ActorSnapshot actor = actorSnapshot(player);
            if (actor == null || questId == null || questId.isBlank()) return;
            Instant now = Instant.now();
            var obj = baseEnvelope(now);
            obj.addProperty("eventType", "QUEST_COMPLETE");
            obj.add("actor", actorJson(actor));
            obj.addProperty("questId", questId);
            writer.enqueue(Stream.ACTIVITY, now, obj);
        });
    }

    // =========================================================================
    // Snapshot stream (Skills / Loadout / Equipment — deduplicated by SHA-256)
    // =========================================================================

    public void recordBuildSnapshot(Player player, CharacterState character, SkillLoadout loadout,
                                    Set<String> unlockedTreeSkills) {
        safe(() -> {
            if (player == null || character == null) return;
            var body = new JsonObject();
            body.addProperty("userUuid", player.getUuid().toString());
            body.addProperty("accountId", character.accountId().toString());
            body.addProperty("mcid", player.getUsername());
            body.addProperty("accountName", character.name());
            body.addProperty("characterMode", character.mode());
            body.addProperty("classId", character.classId());
            body.addProperty("playerLevel", character.level());
            body.addProperty("classLevel", character.classLevel());
            body.addProperty("rebirth", character.rebirth());

            var learnedArr = new JsonArray();
            List<CharacterState.Skill> skills = loadout != null ? loadout.skills() : character.skills();
            var sortedSkills = new ArrayList<>(skills);
            sortedSkills.sort(java.util.Comparator.comparing(CharacterState.Skill::id));
            for (var s : sortedSkills) {
                var sObj = new JsonObject();
                sObj.addProperty("id", s.id());
                sObj.addProperty("level", s.level());
                if (!s.sigils().isEmpty()) {
                    var sigilsArr = new JsonArray();
                    s.sigils().stream().map(CharacterState.Sigil::id).sorted().forEach(sigilsArr::add);
                    sObj.add("sigils", sigilsArr);
                }
                learnedArr.add(sObj);
            }
            body.add("learnedSkills", learnedArr);

            if (loadout != null && loadout.selectedPreset() != null && loadout.selectedPreset().unlocked()) {
                var preset = loadout.selectedPreset();
                var activeArr = new JsonArray();
                for (int i = 0; i < Math.min(SkillLoadout.RING_SLOTS, preset.active().size()); i++) {
                    String resolvedId = resolveBindingSkillId(loadout, preset.active().get(i));
                    if (resolvedId != null) activeArr.add(resolvedId);
                }
                body.add("activeRingSlots", activeArr);

                String leftId = resolveBindingSkillId(loadout, preset.leftClick());
                if (leftId != null) body.addProperty("leftClickSkillId", leftId);

                var passiveArr = new JsonArray();
                for (String binding : preset.passive()) {
                    String resolvedId = resolveBindingSkillId(loadout, binding);
                    if (resolvedId != null) passiveArr.add(resolvedId);
                }
                body.add("passiveSlots", passiveArr);
            }

            if (unlockedTreeSkills != null && !unlockedTreeSkills.isEmpty()) {
                var treeArr = new JsonArray();
                var sorted = new ArrayList<>(unlockedTreeSkills);
                Collections.sort(sorted);
                sorted.forEach(treeArr::add);
                body.add("unlockedTreeSkills", treeArr);
            }

            var equipObj = new JsonObject();
            var held = character.hotbar().get(player.getHeldSlot() + 1);
            if (held != null) {
                var w = new JsonObject();
                w.addProperty("itemId", held.id());
                w.addProperty("enhance", extractEnhanceLevel(held.instance()));
                equipObj.add("WEAPON", w);
            }
            for (var eq : character.equipment()) {
                var slotKey = eq.slotType() + (eq.slot() > 0 ? "_" + eq.slot() : "");
                var itemObj = new JsonObject();
                itemObj.addProperty("itemId", eq.item().id());
                itemObj.addProperty("enhance", extractEnhanceLevel(eq.instance()));
                equipObj.add(slotKey, itemObj);
            }
            body.add("equipment", equipObj);

            lastKnownCharacters.put(player.getUuid(), character);
            String hash = sha256Hex(body.toString());
            LastSnapshot nextSnap = new LastSnapshot(character.accountId(), hash);
            LastSnapshot previous = lastSnapshotHashes.put(player.getUuid(), nextSnap);
            if (nextSnap.equals(previous)) return;

            Instant now = Instant.now();
            var envelope = baseEnvelope(now);
            for (var entry : body.entrySet()) {
                envelope.add(entry.getKey(), entry.getValue());
            }
            writer.enqueue(Stream.SNAPSHOT, now, envelope);
        });
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void emitCombatRecord(Instant timestamp, JsonObject body) {
        var envelope = baseEnvelope(timestamp);
        for (var entry : body.entrySet()) {
            envelope.add(entry.getKey(), entry.getValue());
        }
        writer.enqueue(Stream.COMBAT, timestamp, envelope);
    }

    private JsonObject baseEnvelope(Instant timestamp) {
        var obj = new JsonObject();
        obj.addProperty("v", LocalTelemetryWriter.SCHEMA_VERSION);
        obj.addProperty("ts", timestamp.toString());
        obj.addProperty("serverId", writer.serverId());
        String rev = context.masterRevision();
        if (rev != null && !rev.isBlank()) obj.addProperty("masterRev", rev);
        return obj;
    }

    private ActorSnapshot actorSnapshot(Player player) {
        if (player == null) return null;
        CharacterState ch = context.character(player);
        if (ch != null) lastKnownCharacters.put(player.getUuid(), ch);
        return ch == null ? null : actorSnapshot(player, ch);
    }

    private ActorSnapshot actorSnapshot(Player player, CharacterState ch) {
        var held = ch.hotbar().get(player.getHeldSlot() + 1);
        String weaponId = held == null ? null : held.id();
        int weaponEnhance = held == null ? 0 : extractEnhanceLevel(held.instance());
        return new ActorSnapshot(
                player.getUuid(),
                ch.accountId(),
                player.getUsername(),
                ch.name(),
                ch.mode(),
                ch.classId(),
                ch.level(),
                ch.classLevel(),
                ch.rebirth(),
                weaponId,
                weaponEnhance);
    }

    private TargetSnapshot targetSnapshot(Player player, LivingEntity target) {
        if (target == null) return null;
        if (context.isDummy(target)) {
            String world = context.worldId(target.getInstance());
            return new TargetSnapshot(target.getUuid(), "__training_dummy__", "トレーニングダミー", 0, 0d,
                    false, ContextType.DUMMY, world, null, null, 1);
        }
        if (target instanceof CombatMob mob) {
            Run run = mob.inChallenge() ? context.activeChallenge(player) : null;
            ContextType ctx = run == null
                    ? (mob.inChallenge() ? ContextType.DUNGEON : ContextType.FIELD)
                    : (run.definition().type() == ChallengeType.BOSS ? ContextType.BOSS : ContextType.DUNGEON);
            boolean boss = ctx == ContextType.BOSS;
            String worldId = run == null ? context.worldId(mob.getInstance()) : null;
            String challengeId = run == null ? null : run.definition().id();
            UUID runId = run == null ? null : run.id();
            int partySize = run != null ? Math.max(1, run.members().size()) : Math.max(1, context.partySize(player.getUuid()));
            return new TargetSnapshot(
                    mob.getUuid(),
                    mob.mobId(),
                    plainText(mob.historyName()),
                    mob.mobLevel(),
                    mob.maximumHealth(),
                    boss,
                    ctx,
                    worldId,
                    challengeId,
                    runId,
                    partySize);
        }
        return null;
    }

    private JsonObject chatUserJson(Player player) {
        var obj = new JsonObject();
        obj.addProperty("userUuid", player.getUuid().toString());
        obj.addProperty("mcid", player.getUsername());
        CharacterState ch = context.character(player);
        if (ch != null) {
            obj.addProperty("accountId", ch.accountId().toString());
            obj.addProperty("accountName", ch.name());
            obj.addProperty("classId", ch.classId());
            obj.addProperty("level", ch.level());
            obj.addProperty("characterMode", ch.mode());
        }
        obj.addProperty("isAdmin", context.isAdmin(player));
        return obj;
    }

    private JsonObject chatRecipientJson(Player player) {
        var obj = new JsonObject();
        obj.addProperty("userUuid", player.getUuid().toString());
        obj.addProperty("mcid", player.getUsername());
        CharacterState ch = context.character(player);
        if (ch != null) {
            obj.addProperty("accountId", ch.accountId().toString());
            obj.addProperty("accountName", ch.name());
        }
        return obj;
    }

    private JsonObject challengeParticipantJson(Player member, ChallengeRuns.VictorySummary summary, boolean isEligible,
                                                Map<UUID, Double> distanceByPlayer, Map<UUID, Integer> samplesByPlayer) {
        var pObj = new JsonObject();
        pObj.addProperty("userUuid", member.getUuid().toString());
        pObj.addProperty("mcid", member.getUsername());
        CharacterState ch = context.character(member);
        if (ch != null) {
            pObj.addProperty("accountId", ch.accountId().toString());
            pObj.addProperty("accountName", ch.name());
            pObj.addProperty("characterMode", ch.mode());
            pObj.addProperty("classId", ch.classId());
            pObj.addProperty("playerLevel", ch.level());
            pObj.addProperty("classLevel", ch.classLevel());
        }
        if (summary != null) {
            UUID id = member.getUuid();
            pObj.addProperty("damageDealt", round3(summary.damageFor(id)));
            pObj.addProperty("damageTaken", round3(summary.takenFor(id)));
            pObj.addProperty("healingDone", round3(summary.healingFor(id)));
            pObj.addProperty("deaths", summary.deathsFor(id));
        }
        if (distanceByPlayer != null && distanceByPlayer.containsKey(member.getUuid())) {
            pObj.addProperty("distanceMeters", round3(distanceByPlayer.get(member.getUuid())));
        }
        if (samplesByPlayer != null && samplesByPlayer.containsKey(member.getUuid())) {
            pObj.addProperty("movementSamples", samplesByPlayer.get(member.getUuid()));
        }
        pObj.addProperty("eligible", isEligible);
        pObj.addProperty("leftEarly", false);
        return pObj;
    }

    private static JsonObject actorJson(ActorSnapshot actor) {
        var obj = new JsonObject();
        obj.addProperty("userUuid", actor.userUuid().toString());
        obj.addProperty("accountId", actor.accountId().toString());
        obj.addProperty("mcid", actor.mcid());
        obj.addProperty("accountName", actor.accountName());
        obj.addProperty("characterMode", actor.characterMode());
        obj.addProperty("classId", actor.classId());
        obj.addProperty("playerLevel", actor.playerLevel());
        obj.addProperty("classLevel", actor.classLevel());
        obj.addProperty("rebirth", actor.rebirth());
        return obj;
    }

    private static String resolveBindingSkillId(SkillLoadout loadout, String binding) {
        if (binding == null || binding.isBlank()) return null;
        if (SkillLoadout.NORMAL_ATTACK.equals(binding)) return SkillLoadout.NORMAL_ATTACK;
        var skill = loadout.learned(binding);
        return skill == null ? null : skill.id();
    }

    private static int extractEnhanceLevel(JsonObject instance) {
        if (instance == null) return 0;
        for (String key : List.of("enhanceLevel", "enhance_level", "enhancement", "plus")) {
            var el = instance.get(key);
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                return Math.max(0, el.getAsInt());
            }
        }
        return 0;
    }

    private static String normalizedPairRoom(UUID a, UUID b) {
        String sa = a.toString();
        String sb = b.toString();
        return sa.compareTo(sb) <= 0 ? "dm:" + sa + ":" + sb : "dm:" + sb + ":" + sa;
    }

    private static String sanitizeCommand(String raw) {
        String clean = sanitizeText(raw);
        if (!clean.startsWith("/")) clean = "/" + clean;
        String withoutSlash = clean.substring(1).stripLeading();
        int space = withoutSlash.indexOf(' ');
        String name = (space < 0 ? withoutSlash : withoutSlash.substring(0, space)).toLowerCase(Locale.ROOT);
        if (SENSITIVE_COMMANDS.contains(name) && space > 0) {
            return "/" + name + " [REDACTED]";
        }
        return clean;
    }

    private static String sanitizeText(String raw) {
        if (raw == null) return "";
        String clean = CONTROL_CHARS.matcher(raw).replaceAll(" ").strip();
        if (clean.length() > MAX_TEXT_LENGTH) clean = clean.substring(0, MAX_TEXT_LENGTH);
        return clean;
    }

    private static String plainText(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(raw.replace('§', '&')));
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static double round3(double value) {
        if (!Double.isFinite(value)) return 0d;
        return Math.rint(value * 1_000d) / 1_000d;
    }

    private static void safe(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "ローカルテレメトリ記録でエラーが発生しました。", failure);
        }
    }
}
