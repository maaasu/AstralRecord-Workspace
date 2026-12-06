package dev.astralrecord.dev2.feature.history;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.BossClearEvent;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.BossParticipant;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.DungeonClearEvent;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.DungeonParticipant;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.TradeItem;
import dev.astralrecord.dev2.feature.trade.TradeService.Offer;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minestom.server.entity.Player;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.tag.Tag;

/** ゲーム内の確定値を取得し、運営用履歴の失敗をゲーム側の処理から分離する。 */
public final class PlayerActivityEvents {
    private static final System.Logger LOG = System.getLogger(PlayerActivityEvents.class.getName());
    private static final Tag<PlayerActivityEvents> EVENTS = Tag.Transient("astralrecord.activity_events");
    private final Function<Player, CharacterState> character;
    private final ConcurrentHashMap<UUID, DungeonStart> dungeons = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, BossFight> bosses = new ConcurrentHashMap<>();
    private volatile PlayerActivityHistoryService history;

    private record DungeonStart(Instant at, List<DungeonParticipant> participants) {}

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
            var participants = players.stream().map(this::snapshot).filter(Objects::nonNull)
                    .map(player -> new DungeonParticipant(player, null, 0)).toList();
            if (!participants.isEmpty()) dungeons.put(id, new DungeonStart(null, participants));
        });
    }

    public void started(Run run) {
        record(service -> bosses.computeIfPresent(run.id(), (id, fight) -> {
            if (fight.started == null) fight.started = Instant.now();
            return fight;
        }));
        record(service -> dungeons.computeIfPresent(run.id(), (id, admitted) -> {
            if (admitted.at() != null) return admitted;
            var members = run.members().stream().map(Player::getUuid).collect(java.util.stream.Collectors.toSet());
            var entrants = admitted.participants().stream()
                    .filter(participant -> members.contains(participant.player().userUuid())).toList();
            return new DungeonStart(Instant.now(), entrants);
        }));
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
            var start = dungeons.remove(run.id());
            if (start != null && start.at() != null) service.recordDungeonClear(new DungeonClearEvent(run.id(), run.definition().id(),
                    run.definition().name(), start.at(), Instant.now(), start.participants()));
        });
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
            if (events != null && damage > 0) events.record(service -> {
                var player = events.snapshot(victim);
                if (player != null) service.recordMobDamage(mobId, mobName, player, damage, lethal, Instant.now());
            });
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
