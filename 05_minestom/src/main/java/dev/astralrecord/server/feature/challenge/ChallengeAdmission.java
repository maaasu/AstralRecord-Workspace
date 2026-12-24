package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.shared.text.MessageCatalog;

import net.minestom.server.entity.Player;

import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** 通常の受付操作を本人の同意として扱い、全員の予約を会場側へ一括で引き渡す。 */
public final class ChallengeAdmission implements AutoCloseable {
    public record PartySnapshot(UUID partyId, UUID leader, List<Player> players) {
        public PartySnapshot {
            Objects.requireNonNull(leader);
            players = List.copyOf(players);
        }
    }

    public interface Hooks {
        PartySnapshot party(Player player);

        UUID account(Player player);

        boolean available(Player player, Definition definition);

        Object revision();

        /** 戻る前に ChallengeRuns.start に参加予約を引き渡す。準備完了は別途非同期。 */
        void start(Definition definition, List<Player> players, Player initiator);

        void message(Player player, String key, Object... args);
    }

    private record Participant(Player player, UUID account) {}

    private record Booking(
            Definition definition,
            Object revision,
            UUID party,
            UUID leader,
            Player owner,
            Map<UUID, Participant> members,
            Set<UUID> confirmed,
            long deadline) {}

    private final Map<UUID, Booking> byPlayer = new HashMap<>();
    private final Map<UUID, Booking> byParty = new HashMap<>();
    private final Hooks hooks;
    private final LongSupplier clock;
    private final long lifetime;
    private boolean closed;

    public ChallengeAdmission(Hooks hooks) {
        this(hooks, System::nanoTime, Duration.ofMinutes(2));
    }

    public ChallengeAdmission(Hooks hooks, LongSupplier clock, Duration lifetime) {
        this.hooks = Objects.requireNonNull(hooks);
        this.clock = clock;
        this.lifetime = lifetime.toNanos();
        if (this.lifetime <= 0) throw new IllegalArgumentException("受付期限は正の値にしてください。");
    }

    public synchronized boolean pending(Player player) {
        return byPlayer.containsKey(player.getUuid());
    }

    /** 現在の接続とキャラクターに属する受付だけを表示する。 */
    public synchronized ChallengeHud.Snapshot hud(Player player, Function<Player, String> memberName) {
        var booking = byPlayer.get(player.getUuid());
        if (booking == null || clock.getAsLong() - booking.deadline() >= 0
                || !Objects.equals(booking.revision(), hooks.revision())) return null;
        var viewer = booking.members().get(player.getUuid());
        if (viewer.player() != player || !viewer.account().equals(hooks.account(player))) return null;
        var members = new ArrayList<ChallengeHud.Participant>();
        for (var entry : booking.members().entrySet()) {
            var member = entry.getValue();
            if (!member.account().equals(hooks.account(member.player()))) return null;
            members.add(new ChallengeHud.Participant(memberName.apply(member.player()),
                    !booking.confirmed().contains(entry.getKey())));
        }
        return new ChallengeHud.Snapshot(booking.definition(), ChallengeHud.Phase.CONFIRMING,
                0, 0, 0, 0, 0, members);
    }

    /** 呼出元で通常の入口・推奨レベル確認を通したプレイヤーの意思だけを受け取る。 */
    public synchronized void confirmed(Player player, Definition definition, PartySnapshot party) {
        if (closed) {
            send(player, "closed");
            return;
        }
        UUID id = player.getUuid();
        PartySnapshot current = hooks.party(player);
        if (!sameRoster(party, current)) {
            send(player, "changed");
            return;
        }
        Booking booking = byPlayer.get(id);
        if (booking == null && current.partyId() != null) booking = byParty.get(current.partyId());
        if (booking != null) {
            Participant reserved = booking.members().get(id);
            if (reserved != null && reserved.player() != player) {
                send(player, "changed");
                return;
            }
            booking = refresh(booking);
            if (booking == null) return;
            if (booking.definition().type() != definition.type()
                    || !booking.definition().id().equals(definition.id())) {
                send(player, "busy");
                return;
            }
            if (!matches(booking, current)) {
                send(player, "changed");
                return;
            }
        } else {
            if (!validRoster(party, player)) {
                send(player, "changed");
                return;
            }
            if (party.players().size() < definition.minimumPlayers()
                    || party.players().size() > definition.maximumPlayers()) {
                send(player, "size", definition.minimumPlayers(), definition.maximumPlayers());
                return;
            }
            if (definition.type() == ChallengeType.DUNGEON && !id.equals(party.leader())) {
                send(player, "leader");
                return;
            }
            if (party.partyId() != null && byParty.containsKey(party.partyId())) {
                send(player, "busy");
                return;
            }
            var members = new LinkedHashMap<UUID, Participant>();
            for (Player member : party.players()) {
                UUID account = hooks.account(member);
                if (account == null
                        || !member.isOnline()
                        || byPlayer.containsKey(member.getUuid())
                        || !hooks.available(member, definition)) {
                    send(player, "busy");
                    return;
                }
                members.put(member.getUuid(), new Participant(member, account));
            }
            booking =
                    new Booking(
                            definition,
                            hooks.revision(),
                            party.partyId(),
                            party.leader(),
                            player,
                            Collections.unmodifiableMap(members),
                            new HashSet<>(),
                            clock.getAsLong() + lifetime);
            if (invalid(booking) != null) {
                send(player, "changed");
                return;
            }
            for (UUID member : members.keySet()) byPlayer.put(member, booking);
            if (party.partyId() != null) byParty.put(party.partyId(), booking);
            for (Participant participant : members.values())
                if (participant.player() != player)
                    send(participant.player(), "invite", MessageCatalog.legacy(definition.name()));
        }
        booking.confirmed().add(id);
        if (booking.confirmed().size() < booking.members().size()) {
            send(
                    player,
                    "waiting",
                    MessageCatalog.legacy(definition.name()),
                    booking.confirmed().size(),
                    booking.members().size());
            return;
        }
        // 採用版・アカウント・開始資格・全員の現パーティーが揃った時だけ転送に着手する。
        String invalid = invalid(booking);
        if (invalid != null) {
            cancel(booking, invalid);
            return;
        }
        try {
            hooks.start(
                    booking.definition(),
                    booking.members().values().stream().map(Participant::player).toList(),
                    booking.owner());
        } finally {
            release(booking);
        }
    }

    /** 対応する受付がある場合は、取消権限の結果も含めてこの操作を消費する。 */
    public synchronized boolean leave(Player player, ChallengeType type) {
        Booking booking = byPlayer.get(player.getUuid());
        if (booking == null || booking.definition().type() != type
                || booking.members().get(player.getUuid()).player() != player) return false;
        if (type == ChallengeType.BOSS && booking.owner() != player) {
            send(player, "owner");
            return true;
        }
        cancel(booking, "cancelled");
        return true;
    }

    public synchronized void disconnected(Player player) {
        Booking booking = byPlayer.get(player.getUuid());
        if (booking != null && booking.members().get(player.getUuid()).player() == player)
            cancel(booking, "changed");
    }

    public synchronized void tick() {
        for (Booking booking : new LinkedHashSet<>(byPlayer.values())) refresh(booking);
    }

    private Booking refresh(Booking booking) {
        String reason = invalid(booking);
        if (reason == null) return booking;
        // A membership-only change may retain individual consent; never carry it across
        // a leader, account, connection, catalogue or challenge change.
        if (!reason.equals("expired") && Objects.equals(booking.revision(), hooks.revision())) {
            PartySnapshot current = hooks.party(booking.owner());
            if (booking.party() != null && current != null && !matches(booking, current)
                    && booking.party().equals(current.partyId()) && booking.leader().equals(current.leader())
                    && validRoster(current, booking.owner())
                    && current.players().size() >= booking.definition().minimumPlayers()
                    && current.players().size() <= booking.definition().maximumPlayers()) {
                var members = new LinkedHashMap<UUID, Participant>();
                for (Player player : current.players()) {
                    UUID id = player.getUuid();
                    UUID account = hooks.account(player);
                    Participant previous = booking.members().get(id);
                    Booking other = byPlayer.get(id);
                    if (account == null || !player.isOnline() || !hooks.available(player, booking.definition())
                            || other != null && other != booking
                            || previous != null && (previous.player() != player || !previous.account().equals(account))
                            || !sameRoster(current, hooks.party(player))) {
                        cancel(booking, "changed");
                        return null;
                    }
                    members.put(id, new Participant(player, account));
                }
                var confirmed = new HashSet<>(booking.confirmed());
                confirmed.retainAll(members.keySet());
                var updated = new Booking(booking.definition(), booking.revision(), booking.party(), booking.leader(),
                        booking.owner(), Collections.unmodifiableMap(members), confirmed, booking.deadline());
                release(booking);
                for (UUID id : members.keySet()) byPlayer.put(id, updated);
                byParty.put(booking.party(), updated);
                for (var previous : booking.members().entrySet())
                    if (!members.containsKey(previous.getKey()) && previous.getValue().player().isOnline())
                        send(previous.getValue().player(), "changed");
                for (var member : members.entrySet())
                    if (!booking.members().containsKey(member.getKey()))
                        send(member.getValue().player(), "invite", MessageCatalog.legacy(booking.definition().name()));
                return updated;
            }
        }
        cancel(booking, reason);
        return null;
    }

    private static boolean sameRoster(PartySnapshot a, PartySnapshot b) {
        return a != null && b != null && Objects.equals(a.partyId(), b.partyId())
                && a.leader().equals(b.leader()) && a.players().size() == b.players().size()
                && a.players().stream().allMatch(player -> b.players().stream().anyMatch(other -> other == player));
    }

    private String invalid(Booking booking) {
        if (clock.getAsLong() - booking.deadline() >= 0) return "expired";
        if (!Objects.equals(booking.revision(), hooks.revision())) return "changed";
        for (Participant m : booking.members().values()) {
            Player player = m.player();
            if (!player.isOnline()
                    || !m.account().equals(hooks.account(player))
                    || !hooks.available(player, booking.definition())
                    || !matches(booking, hooks.party(player))) return "changed";
        }
        return null;
    }

    private static boolean validRoster(PartySnapshot party, Player actor) {
        if (party == null
                || party.players().stream().noneMatch(player -> player == actor)
                || party.partyId() == null && party.players().size() != 1) return false;
        Set<UUID> ids = new HashSet<>();
        for (Player player : party.players()) if (!ids.add(player.getUuid())) return false;
        return ids.contains(party.leader());
    }

    private static boolean matches(Booking booking, PartySnapshot party) {
        if (party == null
                || !Objects.equals(booking.party(), party.partyId())
                || !booking.leader().equals(party.leader())
                || booking.members().size() != party.players().size()) return false;
        var seen = new HashSet<UUID>();
        for (Player player : party.players()) {
            Participant member = booking.members().get(player.getUuid());
            if (member == null || member.player() != player || !seen.add(player.getUuid()))
                return false;
        }
        return true;
    }

    private void cancel(Booking booking, String reason) {
        release(booking);
        for (Participant member : booking.members().values())
            if (member.player().isOnline()) send(member.player(), reason);
    }

    private void release(Booking booking) {
        for (UUID member : booking.members().keySet()) byPlayer.remove(member, booking);
        if (booking.party() != null) byParty.remove(booking.party(), booking);
    }

    private void send(Player p, String key, Object... args) {
        hooks.message(p, "challenge_admission_" + key, args);
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (Booking booking : new LinkedHashSet<>(byPlayer.values())) cancel(booking, "closed");
    }

    public synchronized void reopen() {
        closed = false;
    }
}
