package dev.astralrecord.server.feature.account.history;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.State;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.account.history.telemetry.PlayerTelemetryService;
import dev.astralrecord.server.feature.account.history.PlayerActivityHistoryService.BossClearEvent;
import dev.astralrecord.server.feature.account.history.PlayerActivityHistoryService.BossParticipant;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.account.history.PlayerActivityHistoryService.DungeonClearEvent;
import dev.astralrecord.server.feature.account.history.PlayerActivityHistoryService.DungeonParticipant;
import dev.astralrecord.server.feature.account.history.PlayerActivityHistoryService.TradeItem;
import dev.astralrecord.server.feature.economy.trade.TradeService.Offer;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.tag.Tag;

/** ゲーム内の確定値を取得し、運営用履歴の失敗をゲーム側の処理から分離する。 */
public final class PlayerActivityEvents {
    private static final System.Logger LOG = System.getLogger(PlayerActivityEvents.class.getName());
    private static final Tag<PlayerActivityEvents> EVENTS = Tag.Transient("astralrecord.activity_events");
    private static final double MAX_MOVEMENT_SEGMENT_METERS = 32d;
    private final Function<Player, CharacterState> character;
    private final ConcurrentHashMap<UUID, DungeonStart> dungeons = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, BossFight> bosses = new ConcurrentHashMap<>();
    private volatile PlayerActivityHistoryService history;
    private volatile PlayerTelemetryService telemetry;

    public void telemetry(PlayerTelemetryService telemetry) {
        this.telemetry = telemetry;
    }

    public record DungeonMovementSnapshot(Map<UUID, Double> distances, Map<UUID, Integer> samples) {
        public static final DungeonMovementSnapshot EMPTY = new DungeonMovementSnapshot(Map.of(), Map.of());
    }

    /** 攻略結果のテレメトリ用に、dungeons バケットロック内で移動距離・サンプル数の不変スナップショットを取り出す。 */
    public DungeonMovementSnapshot dungeonMovementSnapshot(UUID runId) {
        if (runId == null) return DungeonMovementSnapshot.EMPTY;
        var result = new DungeonMovementSnapshot[] { DungeonMovementSnapshot.EMPTY };
        dungeons.computeIfPresent(runId, (key, start) -> {
            var dist = new LinkedHashMap<UUID, Double>();
            var samp = new LinkedHashMap<UUID, Integer>();
            start.participants().forEach((id, m) -> {
                if (m.samples > 0) dist.put(id, m.distance);
                samp.put(id, m.samples);
            });
            result[0] = new DungeonMovementSnapshot(Map.copyOf(dist), Map.copyOf(samp));
            return start;
        });
        return result[0];
    }

    private record DungeonStart(Instant at, Instance instance, Map<UUID, DungeonMovement> participants) {}

    // ラン単位の compute と remove で、加算と踏破時のスナップショットを直列化する。
    private static final class DungeonMovement {
        private final ActivityPlayerSnapshot player;
        private double distance;
        private int samples;

        private DungeonMovement(ActivityPlayerSnapshot player) {
            this.player = player;
        }

        private DungeonParticipant snapshot() {
            return new DungeonParticipant(player, samples == 0 ? null : distance, samples);
        }
    }

    private static final class BossFight {
        final LinkedHashMap<UUID, Contribution> participants = new LinkedHashMap<>();
        Instant started;
    }

    private static final class Contribution {
        final ActivityPlayerSnapshot player;
        double damage;
        int deaths;
        PendingHit last;

        Contribution(ActivityPlayerSnapshot player) { this.player = player; }

        void settle() {
            if (last != null && !last.event.isCancelled()) {
                // Minestom は全リスナー終了後に float の表示 HP から確定量を引く。
                float after = Math.max(0, last.before - last.event.getDamage().getAmount());
                double lost = last.actualBefore - (float) (after * last.scale);
                if (lost > 0 && Double.isFinite(lost)) damage += lost;
            }
            last = null;
        }
    }

    private record PendingHit(EntityDamageEvent event, float before, float actualBefore, double scale) {}

    public PlayerActivityEvents(Function<Player, CharacterState> character) {
        this.character = character;
    }

    public void start(AstralApi api) {
        try {
            start(new PlayerActivityHistoryService(api));
        } catch (RuntimeException failure) {
            warn(failure);
        }
    }

    void start(PlayerActivityHistoryService service) {
        service.start();
        history = service;
    }

    public void stop() {
        var service = history;
        history = null;
        bosses.clear();
        dungeons.clear();
        if (service != null) {
            try {
                service.stop();
            } catch (RuntimeException failure) {
                warn(failure);
            }
        }
    }

    public void connected(Player player) {
        try {
            player.setTag(EVENTS, this);
        } catch (RuntimeException failure) {
            warn(failure);
        }
    }

    public void loggedIn(Player player, CharacterState selected) {
        var local = this.telemetry;
        if (local != null) local.recordLogin(player, selected);
        record(service -> {
            if (player.getPlayerConnection().getRemoteAddress() instanceof InetSocketAddress peer
                    && peer.getAddress() != null) {
                service.recordIpObservation(snapshot(player, selected.accountId(), selected.name()),
                        peer.getAddress().getHostAddress(), Instant.now());
            }
        });
    }

    public void traded(UUID operation, Player from, UUID fromAccount, String fromName,
                       Player to, UUID toAccount, String toName, Offer offer, MasterData.Snapshot definitions) {
        var local = this.telemetry;
        if (local != null) local.recordTrade(operation, from, fromAccount, fromName, to, toAccount, toName, offer, definitions);
        record(service -> {
            var items = new ArrayList<TradeItem>();
            for (var line : offer.items()) {
                var entry = line.entry();
                var stack = ItemAppearance.from(definitions.item(entry.itemId())).stack(1, entry.instanceId() != null);
                String material = stack.material().key().value().toUpperCase(Locale.ROOT);
                long remaining = line.quantity();
                while (remaining > 0) {
                    long count = Math.min(remaining, stack.maxStackSize());
                    items.add(new TradeItem(entry.itemId(), material, count));
                    remaining -= count;
                }
            }
            service.recordTrade(operation, Instant.now(), snapshot(from, fromAccount, fromName),
                    snapshot(to, toAccount, toName), items, offer.gold());
        });
    }

    public void admitted(UUID id, ChallengeType type, List<Player> players) {
        record(service -> {
            if (type == ChallengeType.BOSS) {
                var fight = new BossFight();
                for (Player member : players) {
                    var player = snapshot(member);
                    if (player == null) return;
                    fight.participants.put(player.userUuid(), new Contribution(player));
                }
                if (!fight.participants.isEmpty()) bosses.putIfAbsent(id, fight);
                return;
            }
            if (type != ChallengeType.DUNGEON) return;
            admitted(id, players.stream().map(this::snapshot).filter(Objects::nonNull).toList());
        });
    }

    void admitted(UUID id, List<ActivityPlayerSnapshot> players) {
        var participants = new LinkedHashMap<UUID, DungeonMovement>();
        players.forEach(player -> participants.put(player.userUuid(), new DungeonMovement(player)));
        if (!participants.isEmpty()) dungeons.put(id, new DungeonStart(null, null, participants));
    }

    public void started(Run run) {
        record(service -> bosses.computeIfPresent(run.id(), (id, fight) -> {
            if (fight.started == null) fight.started = Instant.now();
            return fight;
        }));
        var entrants = run.members().stream().map(Player::getUuid).collect(java.util.stream.Collectors.toSet());
        record(service -> started(run.id(), run.instance(), entrants));
    }

    void started(UUID id, Instance instance) {
        started(id, instance, null);
    }

    void started(UUID id, Instance instance, java.util.Set<UUID> entrants) {
        dungeons.computeIfPresent(id, (key, admitted) -> {
            if (admitted.at() != null) return admitted;
            if (entrants != null) admitted.participants().keySet().retainAll(entrants);
            admitted.participants().values().forEach(movement -> movement.samples = 1);
            return new DungeonStart(Instant.now(), instance, admitted.participants());
        });
    }

    /** クライアントの移動イベントから、同じインスタンス内の攻略中の移動を記録する。 */
    public void moved(Run run, Player player, Instance instance, Pos from, Pos to) {
        if (run.state() != State.RUNNING || instance != run.instance() || !run.members().contains(player)
                || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return; // 復活待ち・観戦中の飛行は数えない
        moved(run.id(), player.getUuid(), instance, from, to);
    }

    void moved(UUID id, UUID player, Instance instance, Pos from, Pos to) {
        if (instance == null) return;
        double segment = from.distance(to);
        if (!Double.isFinite(segment) || segment == 0d || segment > MAX_MOVEMENT_SEGMENT_METERS) return;
        dungeons.computeIfPresent(id, (key, start) -> {
            if (start.instance() == instance) {
                DungeonMovement movement = start.participants().get(player);
                if (movement != null) {
                    movement.distance += segment;
                    movement.samples++;
                }
            }
            return start;
        });
    }

    public void cleared(Run run) {
        record(service -> {
            if (run.definition().type() == ChallengeType.BOSS) {
                var fight = bosses.remove(run.id());
                if (fight == null || fight.started == null) return;
                var participants = new ArrayList<BossParticipant>();
                for (var participant : fight.participants.values()) {
                    participant.settle();
                    participants.add(new BossParticipant(participant.player, participant.damage, participant.deaths));
                }
                String name = PlainTextComponentSerializer.plainText().serialize(
                        LegacyComponentSerializer.legacyAmpersand().deserialize(run.definition().name().replace('§', '&')));
                service.recordBossClear(new BossClearEvent(run.id(), run.definition().id(), name,
                        fight.started, Instant.now(), participants));
                return;
            }
            var event = cleared(run.id(), run.definition().id(), run.definition().name());
            if (event != null) service.recordDungeonClear(event);
        });
    }

    DungeonClearEvent cleared(UUID id, String dungeonId, String dungeonName) {
        var start = dungeons.remove(id);
        if (start == null || start.at() == null) return null;
        var participants = start.participants().values().stream().map(DungeonMovement::snapshot).toList();
        return new DungeonClearEvent(id, dungeonId, dungeonName, start.at(), Instant.now(), participants);
    }

    public void closed(UUID id) {
        bosses.remove(id);
        dungeons.remove(id);
    }

    /** 各参加者の最後の一撃だけを保留し、後続リスナーの取消・補正も反映する。 */
    public void bossDamage(Run run, CombatMob mob, EntityDamageEvent event) {
        record(service -> {
            if (event.isCancelled() || !(event.getDamage().getAttacker() instanceof Player player)
                    || player.getInstance() != run.instance() || mob.getInstance() != run.instance()) return;
            bosses.computeIfPresent(run.id(), (id, fight) -> {
                var participant = fight.participants.get(player.getUuid());
                if (participant != null && fight.started != null) {
                    participant.settle();
                    participant.last = new PendingHit(event, mob.getHealth(), mob.currentHealth(),
                            mob.maximumHealth() / mob.getAttributeValue(Attribute.MAX_HEALTH));
                }
                return fight;
            });
        });
    }

    public void bossDeath(Run run, Player player) {
        record(service -> bosses.computeIfPresent(run.id(), (id, fight) -> {
            var participant = fight.participants.get(player.getUuid());
            if (participant != null && fight.started != null) participant.deaths++;
            return fight;
        }));
    }

    public static void mobHit(Player victim, String mobId, String mobName, double damage, boolean lethal) {
        try {
            var events = victim.getTag(EVENTS);
            if (events != null) {
                var local = events.telemetry;
                if (local != null && lethal && !local.inChallenge(victim)) {
                    local.recordPlayerDeathInCombat(victim, null);
                    local.recordPlayerDeath(victim, mobId, mobName, 0, false, null);
                }
                if (damage > 0) events.record(service -> {
                    var player = events.snapshot(victim);
                    if (player != null) service.recordMobDamage(mobId, mobName, player, damage, lethal, Instant.now());
                });
            }
        } catch (RuntimeException failure) {
            warn(failure);
        }
    }

    private ActivityPlayerSnapshot snapshot(Player player) {
        var selected = character.apply(player);
        return selected == null ? null : snapshot(player, selected.accountId(), selected.name());
    }

    private static ActivityPlayerSnapshot snapshot(Player player, UUID account, String name) {
        return new ActivityPlayerSnapshot(player.getUuid(), account, player.getUsername(), name);
    }

    private void record(Consumer<PlayerActivityHistoryService> action) {
        var service = history;
        if (service == null) return;
        try {
            action.accept(service);
        } catch (RuntimeException failure) {
            warn(failure);
        }
    }

    private static void warn(RuntimeException failure) {
        LOG.log(System.Logger.Level.WARNING, "活動履歴の記録に失敗しました", failure);
    }
}
