package dev.astralrecord.server.feature.account.history.telemetry;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * モブ・ボス・トレーニングダミー単位の戦闘エンカウンターを集約し、
 * 討伐・離脱・挑戦終了・シャットダウン時に 1 戦闘 = 1 レコードとして出力する集約器。
 *
 * <p>ティック負荷と出力容量を抑えつつ、同一敵・同レベル帯・職業×スキル別の実効 DPS・DPC・DPR・
 * 会心率・超星会心率・命中率・被ダメージ・回復量・シジル内訳を保持する。
 */
public final class CombatTelemetryTracker {
    public static final long FIELD_IDLE_TIMEOUT_MS = 15_000L;
    public static final long CHALLENGE_IDLE_TIMEOUT_MS = 120_000L;
    private static final int MAX_ACTIVE_ENCOUNTERS = 4_096;
    private static final int MAX_TRACKED_CAST_SEQS = 512;

    public enum ContextType { FIELD, DUNGEON, BOSS, DUMMY }
    public enum SourceType { NORMAL_ATTACK, SKILL, DOT, PET, STARWEAVE, OTHER }

    public record TargetSnapshot(
            UUID entityUuid,
            String mobId,
            String mobName,
            int mobLevel,
            double mobMaxHp,
            boolean boss,
            ContextType contextType,
            String worldId,
            String challengeId,
            UUID runId,
            int partySize) {}

    public record ActorSnapshot(
            UUID userUuid,
            UUID accountId,
            String mcid,
            String accountName,
            int characterMode,
            String classId,
            int playerLevel,
            int classLevel,
            boolean rebirth,
            String weaponItemId,
            int weaponEnhance) {}

    public record HitInput(
            TargetSnapshot target,
            ActorSnapshot actor,
            SourceType sourceType,
            long castSeq,
            String skillId,
            String implId,
            int skillLevel,
            List<String> sigilIds,
            String attackKind,
            String primaryElement,
            boolean missed,
            boolean critical,
            boolean superCritical,
            double healthDamage,
            double shieldDamage,
            double overkillDamage,
            long castTimeMs,
            String resourceType,
            double resourceSpent,
            boolean defeated) {}

    private record SourceKey(
            SourceType sourceType,
            String skillId,
            String implId,
            int skillLevel,
            String sigilsJoined) {}

    private static final class SourceAcc {
        final SourceKey key;
        final List<String> sigilIds;
        String attackKind;
        String primaryElement;
        int casts;
        int castDenied;
        int hits;
        int misses;
        int crits;
        int superCrits;
        double totalDamage;
        double healthDamage;
        double shieldDamage;
        double overkillDamage;
        double minHit = Double.POSITIVE_INFINITY;
        double maxHit;
        long castTimeMsTotal;
        String resourceType;
        double resourceSpent;

        SourceAcc(SourceKey key, List<String> sigilIds) {
            this.key = key;
            this.sigilIds = sigilIds;
        }

        void record(HitInput in, boolean firstCastOccurrence) {
            String ak = blankToNull(in.attackKind());
            if (ak != null && this.attackKind == null) this.attackKind = ak;
            String pe = blankToNull(in.primaryElement());
            if (pe != null && (this.primaryElement == null || "NONE".equals(this.primaryElement))) {
                this.primaryElement = pe;
            }
            if (in.sourceType() == SourceType.SKILL) {
                if (in.castSeq() <= 0L || firstCastOccurrence) {
                    casts++;
                    castTimeMsTotal += Math.max(0L, in.castTimeMs());
                    if (in.resourceType() != null && !in.resourceType().isBlank()) {
                        this.resourceType = in.resourceType();
                    }
                    if (in.resourceSpent() > 0d && Double.isFinite(in.resourceSpent())) {
                        resourceSpent += in.resourceSpent();
                    }
                }
            } else if (in.sourceType() == SourceType.NORMAL_ATTACK
                    || in.sourceType() == SourceType.PET
                    || in.sourceType() == SourceType.STARWEAVE) {
                casts++;
            }

            if (in.missed()) {
                misses++;
                return;
            }
            double hp = sanitizeNonNegative(in.healthDamage());
            double sh = sanitizeNonNegative(in.shieldDamage());
            double total = hp + sh;
            hits++;
            if (in.critical()) crits++;
            if (in.superCritical()) superCrits++;
            totalDamage += total;
            healthDamage += hp;
            shieldDamage += sh;
            overkillDamage += sanitizeNonNegative(in.overkillDamage());
            if (total > 0d) {
                if (total < minHit) minHit = total;
                if (total > maxHit) maxHit = total;
            }
        }

        JsonObject toJson() {
            var obj = new JsonObject();
            obj.addProperty("sourceType", key.sourceType().name());
            if (key.skillId() != null) obj.addProperty("skillId", key.skillId());
            if (key.implId() != null) obj.addProperty("implId", key.implId());
            if (key.skillLevel() > 0) obj.addProperty("skillLevel", key.skillLevel());
            if (!sigilIds.isEmpty()) {
                var arr = new JsonArray();
                sigilIds.forEach(arr::add);
                obj.add("sigilIds", arr);
            }
            if (attackKind != null) obj.addProperty("attackKind", attackKind);
            if (primaryElement != null) obj.addProperty("primaryElement", primaryElement);
            obj.addProperty("casts", casts);
            if (castDenied > 0) obj.addProperty("castDenied", castDenied);
            obj.addProperty("hits", hits);
            obj.addProperty("misses", misses);
            obj.addProperty("crits", crits);
            obj.addProperty("superCrits", superCrits);
            obj.addProperty("totalDamage", round3(totalDamage));
            obj.addProperty("healthDamage", round3(healthDamage));
            obj.addProperty("shieldDamage", round3(shieldDamage));
            if (overkillDamage > 0d) obj.addProperty("overkillDamage", round3(overkillDamage));
            obj.addProperty("minHit", Double.isFinite(minHit) ? round3(minHit) : 0d);
            obj.addProperty("maxHit", round3(maxHit));
            if (castTimeMsTotal > 0L) obj.addProperty("castTimeMsTotal", castTimeMsTotal);
            if (resourceType != null) obj.addProperty("resourceType", resourceType);
            if (resourceSpent > 0d) obj.addProperty("resourceSpent", round3(resourceSpent));
            return obj;
        }
    }

    private static final class ParticipantAcc {
        ActorSnapshot latest;
        long firstActivityNanos;
        long lastActivityNanos;
        double damageTaken;
        double healingDone;
        int deaths;
        int dodges;
        int evades;
        final Map<SourceKey, SourceAcc> sources = new LinkedHashMap<>();

        ParticipantAcc(ActorSnapshot actor, long nowNanos) {
            this.latest = actor;
            this.firstActivityNanos = nowNanos;
            this.lastActivityNanos = nowNanos;
        }

        void touch(ActorSnapshot actor, long nowNanos) {
            if (actor != null) this.latest = actor;
            this.lastActivityNanos = nowNanos;
        }

        JsonObject toJson(long encounterEndNanos) {
            var obj = new JsonObject();
            obj.addProperty("userUuid", latest.userUuid().toString());
            obj.addProperty("accountId", latest.accountId().toString());
            obj.addProperty("mcid", latest.mcid());
            obj.addProperty("accountName", latest.accountName());
            obj.addProperty("characterMode", latest.characterMode());
            obj.addProperty("classId", latest.classId());
            obj.addProperty("playerLevel", latest.playerLevel());
            obj.addProperty("classLevel", latest.classLevel());
            obj.addProperty("rebirth", latest.rebirth());
            if (latest.weaponItemId() != null) obj.addProperty("weaponItemId", latest.weaponItemId());
            if (latest.weaponEnhance() > 0) obj.addProperty("weaponEnhance", latest.weaponEnhance());
            long endRef = Math.max(lastActivityNanos, encounterEndNanos);
            long engagedMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(Math.max(0L, endRef - firstActivityNanos)));
            obj.addProperty("engagedMs", engagedMs);
            obj.addProperty("damageTaken", round3(damageTaken));
            obj.addProperty("healingDone", round3(healingDone));
            obj.addProperty("deaths", deaths);
            obj.addProperty("dodges", dodges);
            obj.addProperty("evades", evades);
            var sourceArr = new JsonArray();
            for (SourceAcc s : sources.values()) {
                sourceArr.add(s.toJson());
            }
            obj.add("sources", sourceArr);
            return obj;
        }
    }

    private static final class ActiveEncounter {
        final UUID encounterId = UUID.randomUUID();
        final Instant startedAt;
        final long startedNanos;
        volatile long lastActivityNanos;
        boolean emitted;
        TargetSnapshot target;
        int maxPartySize;
        final Map<UUID, ParticipantAcc> participants = new LinkedHashMap<>();

        ActiveEncounter(TargetSnapshot target, Instant now, long nowNanos) {
            this.target = target;
            this.startedAt = now;
            this.startedNanos = nowNanos;
            this.lastActivityNanos = nowNanos;
            this.maxPartySize = Math.max(1, target.partySize());
        }
    }

    private final ConcurrentHashMap<UUID, ActiveEncounter> encounters = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, UUID> lastTargetByPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, LinkedHashSet<Long>> seenCastSeqsByPlayer = new ConcurrentHashMap<>();
    private final BiConsumer<Instant, JsonObject> emitter;

    public CombatTelemetryTracker(BiConsumer<Instant, JsonObject> emitter) {
        this.emitter = Objects.requireNonNull(emitter, "emitter");
    }

    public int activeEncounterCount() {
        return encounters.size();
    }

    private boolean claimCastSeq(UUID userUuid, long castSeq) {
        if (userUuid == null || castSeq <= 0L) return true;
        LinkedHashSet<Long> set = seenCastSeqsByPlayer.computeIfAbsent(userUuid, ignored -> new LinkedHashSet<>());
        synchronized (set) {
            if (set.contains(castSeq)) return false;
            if (set.size() >= MAX_TRACKED_CAST_SEQS) {
                var it = set.iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            set.add(castSeq);
            return true;
        }
    }

    public void recordHit(HitInput input) {
        if (input == null || input.target() == null || input.actor() == null) return;
        Instant now = Instant.now();
        long nowNanos = System.nanoTime();
        TargetSnapshot target = input.target();
        if (encounters.size() >= MAX_ACTIVE_ENCOUNTERS && !encounters.containsKey(target.entityUuid())) {
            sweepIdle(FIELD_IDLE_TIMEOUT_MS);
            if (encounters.size() >= MAX_ACTIVE_ENCOUNTERS) return;
        }

        // AoE 複数ターゲット同時命中や継承弓追撃で casts・castTime・resourceSpent が二重計上されないよう
        // プレイヤー単位の FIFO ウィンドウで castSeq を重複排除する。
        boolean firstCastOccurrence = input.sourceType() != SourceType.SKILL
                || input.castSeq() <= 0L
                || claimCastSeq(input.actor().userUuid(), input.castSeq());

        for (int attempt = 0; attempt < 4; attempt++) {
            ActiveEncounter enc = encounters.computeIfAbsent(target.entityUuid(),
                    ignored -> new ActiveEncounter(target, now, nowNanos));
            lastTargetByPlayer.put(input.actor().userUuid(), target.entityUuid());

            boolean flushDefeated = false;
            synchronized (enc) {
                if (enc.emitted) {
                    // 直前に sweepIdle / flushRun で除去・出力済みのため新しいエンカウンターを再取得する。
                    encounters.remove(target.entityUuid(), enc);
                    continue;
                }
                enc.lastActivityNanos = nowNanos;
                if (target.partySize() > enc.maxPartySize) enc.maxPartySize = target.partySize();
                ParticipantAcc p = enc.participants.computeIfAbsent(input.actor().accountId(),
                        ignored -> new ParticipantAcc(input.actor(), nowNanos));
                p.touch(input.actor(), nowNanos);

                List<String> sortedSigils = normalizeSigils(input.sigilIds());
                SourceKey key = new SourceKey(
                        input.sourceType() == null ? SourceType.OTHER : input.sourceType(),
                        blankToNull(input.skillId()),
                        blankToNull(input.implId()),
                        Math.max(0, input.skillLevel()),
                        String.join(",", sortedSigils));
                SourceAcc acc = p.sources.computeIfAbsent(key, k -> new SourceAcc(k, sortedSigils));
                acc.record(input, firstCastOccurrence);
                if (input.defeated()) {
                    flushDefeated = true;
                }
            }
            if (flushDefeated && encounters.remove(target.entityUuid(), enc)) {
                emitEncounter(enc, target.boss() ? "VICTORY" : "KILL", now, nowNanos);
            }
            return;
        }
    }

    public void recordCastDenied(ActorSnapshot actor, String skillId, String implId, int skillLevel, List<String> sigilIds) {
        if (actor == null || skillId == null || skillId.isBlank()) return;
        UUID targetId = lastTargetByPlayer.get(actor.userUuid());
        if (targetId == null) return;
        ActiveEncounter enc = encounters.get(targetId);
        if (enc == null) return;
        long nowNanos = System.nanoTime();
        if (TimeUnit.NANOSECONDS.toMillis(nowNanos - enc.lastActivityNanos) > FIELD_IDLE_TIMEOUT_MS) return;
        synchronized (enc) {
            if (enc.emitted) return;
            ParticipantAcc p = enc.participants.get(actor.accountId());
            if (p == null) return;
            List<String> sortedSigils = normalizeSigils(sigilIds);
            SourceKey key = new SourceKey(SourceType.SKILL, skillId, blankToNull(implId),
                    Math.max(0, skillLevel), String.join(",", sortedSigils));
            SourceAcc acc = p.sources.computeIfAbsent(key, k -> new SourceAcc(k, sortedSigils));
            acc.castDenied++;
        }
    }

    public void recordDamageTaken(UUID attackerEntityUuid, ActorSnapshot victim, double amount, boolean lethal) {
        if (victim == null) return;
        double dmg = sanitizeNonNegative(amount);
        UUID targetId = attackerEntityUuid != null && encounters.containsKey(attackerEntityUuid)
                ? attackerEntityUuid : lastTargetByPlayer.get(victim.userUuid());
        if (targetId == null) return;
        ActiveEncounter enc = encounters.get(targetId);
        if (enc == null) return;
        long nowNanos = System.nanoTime();
        synchronized (enc) {
            if (enc.emitted) return;
            enc.lastActivityNanos = nowNanos;
            lastTargetByPlayer.put(victim.userUuid(), targetId);
            ParticipantAcc p = enc.participants.computeIfAbsent(victim.accountId(),
                    ignored -> new ParticipantAcc(victim, nowNanos));
            p.touch(victim, nowNanos);
            p.damageTaken += dmg;
            if (lethal) p.deaths++;
        }
    }

    public void recordDeath(UUID attackerEntityUuid, ActorSnapshot victim) {
        if (victim == null) return;
        UUID targetId = attackerEntityUuid != null && encounters.containsKey(attackerEntityUuid)
                ? attackerEntityUuid : lastTargetByPlayer.get(victim.userUuid());
        if (targetId == null) return;
        ActiveEncounter enc = encounters.get(targetId);
        if (enc == null) return;
        long nowNanos = System.nanoTime();
        synchronized (enc) {
            if (enc.emitted) return;
            enc.lastActivityNanos = nowNanos;
            ParticipantAcc p = enc.participants.computeIfAbsent(victim.accountId(),
                    ignored -> new ParticipantAcc(victim, nowNanos));
            p.touch(victim, nowNanos);
            p.deaths++;
        }
    }

    public void recordHealing(ActorSnapshot source, double amount) {
        if (source == null) return;
        double heal = sanitizeNonNegative(amount);
        if (heal <= 0d) return;
        UUID targetId = lastTargetByPlayer.get(source.userUuid());
        if (targetId == null) return;
        ActiveEncounter enc = encounters.get(targetId);
        if (enc == null) return;
        long nowNanos = System.nanoTime();
        synchronized (enc) {
            if (enc.emitted) return;
            ParticipantAcc p = enc.participants.get(source.accountId());
            if (p != null) {
                p.healingDone += heal;
                p.lastActivityNanos = nowNanos;
            }
        }
    }

    public void recordDodge(UUID attackerEntityUuid, ActorSnapshot player, boolean evade) {
        if (player == null) return;
        UUID targetId = attackerEntityUuid != null && encounters.containsKey(attackerEntityUuid)
                ? attackerEntityUuid : lastTargetByPlayer.get(player.userUuid());
        if (targetId == null) return;
        ActiveEncounter enc = encounters.get(targetId);
        if (enc == null) return;
        synchronized (enc) {
            if (enc.emitted) return;
            ParticipantAcc p = enc.participants.get(player.accountId());
            if (p != null) {
                if (evade) p.evades++;
                else p.dodges++;
            }
        }
    }

    public void flushMobDefeated(UUID entityUuid, boolean boss) {
        if (entityUuid == null) return;
        ActiveEncounter enc = encounters.remove(entityUuid);
        if (enc != null) {
            emitEncounter(enc, boss ? "VICTORY" : "KILL", Instant.now(), System.nanoTime());
        }
    }

    public void flushRun(UUID runId, String outcome) {
        if (runId == null) return;
        Instant now = Instant.now();
        long nowNanos = System.nanoTime();
        String label = outcome == null || outcome.isBlank() ? "STOPPED" : outcome;
        var toFlush = new ArrayList<ActiveEncounter>();
        for (var entry : encounters.entrySet()) {
            ActiveEncounter enc = entry.getValue();
            if (runId.equals(enc.target.runId()) && encounters.remove(entry.getKey(), enc)) {
                toFlush.add(enc);
            }
        }
        for (ActiveEncounter enc : toFlush) {
            emitEncounter(enc, label, now, nowNanos);
        }
    }

    public void sweepIdle(long fieldIdleTimeoutMs) {
        Instant now = Instant.now();
        long nowNanos = System.nanoTime();
        var expired = new ArrayList<ActiveEncounter>();
        for (var entry : encounters.entrySet()) {
            ActiveEncounter enc = entry.getValue();
            long idleMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, nowNanos - enc.lastActivityNanos));
            long limit = (enc.target.contextType() == ContextType.BOSS || enc.target.contextType() == ContextType.DUNGEON)
                    ? CHALLENGE_IDLE_TIMEOUT_MS
                    : fieldIdleTimeoutMs;
            if (idleMs >= limit && encounters.remove(entry.getKey(), enc)) {
                expired.add(enc);
            }
        }
        for (ActiveEncounter enc : expired) {
            String outcome = enc.target.contextType() == ContextType.DUMMY ? "DUMMY_SESSION" : "DISENGAGE";
            emitEncounter(enc, outcome, now, enc.lastActivityNanos);
        }
    }

    public void flushAll(String outcome) {
        Instant now = Instant.now();
        long nowNanos = System.nanoTime();
        var all = new ArrayList<ActiveEncounter>();
        for (var key : encounters.keySet().toArray(UUID[]::new)) {
            ActiveEncounter enc = encounters.remove(key);
            if (enc != null) all.add(enc);
        }
        lastTargetByPlayer.clear();
        seenCastSeqsByPlayer.clear();
        for (ActiveEncounter enc : all) {
            emitEncounter(enc, outcome, now, nowNanos);
        }
    }

    public void forgetPlayer(UUID userUuid) {
        if (userUuid != null) {
            lastTargetByPlayer.remove(userUuid);
            seenCastSeqsByPlayer.remove(userUuid);
        }
    }

    private void emitEncounter(ActiveEncounter enc, String outcome, Instant endedAt, long endedNanos) {
        JsonObject payload;
        synchronized (enc) {
            if (enc.emitted || enc.participants.isEmpty()) return;
            enc.emitted = true;
            long durationMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(Math.max(0L, endedNanos - enc.startedNanos)));
            payload = new JsonObject();
            payload.addProperty("encounterId", enc.encounterId.toString());
            payload.addProperty("contextType", enc.target.contextType().name());
            if (enc.target.worldId() != null) payload.addProperty("worldId", enc.target.worldId());
            if (enc.target.challengeId() != null) payload.addProperty("challengeId", enc.target.challengeId());
            if (enc.target.runId() != null) payload.addProperty("runId", enc.target.runId().toString());
            payload.addProperty("outcome", outcome);
            payload.addProperty("startedAt", enc.startedAt.toString());
            payload.addProperty("endedAt", endedAt.toString());
            payload.addProperty("durationMs", durationMs);
            payload.addProperty("partySize", Math.max(enc.maxPartySize, enc.participants.size()));

            var targetObj = new JsonObject();
            targetObj.addProperty("mobId", enc.target.mobId());
            targetObj.addProperty("mobName", enc.target.mobName());
            targetObj.addProperty("mobLevel", enc.target.mobLevel());
            targetObj.addProperty("mobMaxHp", round3(enc.target.mobMaxHp()));
            targetObj.addProperty("isBoss", enc.target.boss());
            payload.add("target", targetObj);

            var participantsArr = new JsonArray();
            for (ParticipantAcc p : enc.participants.values()) {
                participantsArr.add(p.toJson(endedNanos));
            }
            payload.add("participants", participantsArr);
        }
        emitter.accept(endedAt, payload);
    }

    private static List<String> normalizeSigils(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        var list = new ArrayList<String>(raw.size());
        for (String id : raw) {
            if (id != null && !id.isBlank()) list.add(id.strip());
        }
        Collections.sort(list);
        return list;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static double sanitizeNonNegative(double value) {
        return Double.isFinite(value) && value > 0d ? value : 0d;
    }

    private static double round3(double value) {
        if (!Double.isFinite(value)) return 0d;
        return Math.rint(value * 1_000d) / 1_000d;
    }
}
