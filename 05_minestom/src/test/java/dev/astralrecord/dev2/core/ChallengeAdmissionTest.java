package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;

import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import org.junit.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public class ChallengeAdmissionTest {
    @Test
    public void individualConsentReservationAndInvalidation() {
        var process = MinecraftServer.updateProcess();
        try {
            var leader = player("Leader");
            var member = player("Member");
            var roster =
                    new ChallengeAdmission.PartySnapshot(
                            UUID.randomUUID(), leader.getUuid(), List.of(leader, member));
            var clock = new AtomicLong();
            var hooks = new State(roster);
            var admission = new ChallengeAdmission(hooks, clock::get, Duration.ofSeconds(5));
            var dungeon = definition(ChallengeType.DUNGEON, "ruins");
            var boss = definition(ChallengeType.BOSS, "warden");
            admission.confirmed(member, dungeon, roster);
            assertEquals("challenge_admission_leader", hooks.last(member));
            assertFalse(admission.pending(leader));

            admission.confirmed(leader, dungeon, roster);
            assertEquals("challenge_admission_invite", hooks.last(member));
            assertTrue(admission.pending(member));
            admission.confirmed(leader, dungeon, roster);
            assertEquals(0, hooks.starts);
            admission.confirmed(member, boss, roster);
            assertEquals("challenge_admission_busy", hooks.last(member));
            assertFalse(admission.leave(leader, ChallengeType.BOSS));
            admission.confirmed(member, dungeon, roster);
            assertEquals(1, hooks.starts);
            assertSame(leader, hooks.initiator);
            assertEquals(List.of(leader, member), hooks.lastParty);
            assertFalse(admission.pending(member));

            admission.confirmed(member, boss, roster);
            assertTrue(admission.leave(leader, ChallengeType.BOSS));
            assertEquals("challenge_admission_owner", hooks.last(leader));
            assertTrue(admission.pending(leader));
            admission.confirmed(leader, boss, roster);
            assertSame(member, hooks.initiator);
            assertEquals(2, hooks.starts);

            admission.confirmed(member, boss, roster);
            assertTrue(admission.leave(member, ChallengeType.BOSS));
            assertFalse(admission.pending(leader));
            admission.confirmed(leader, dungeon, roster);
            hooks.revision++;
            admission.tick();
            assertEquals("challenge_admission_changed", hooks.last(leader));
            assertFalse(admission.pending(member));

            admission.confirmed(leader, dungeon, roster);
            hooks.accounts.put(member, UUID.randomUUID());
            admission.confirmed(member, dungeon, roster);
            assertFalse(admission.pending(member));
            assertEquals(2, hooks.starts);
            admission.confirmed(leader, dungeon, roster);
            hooks.busy.add(member);
            admission.tick();
            assertFalse(admission.pending(leader));
            admission.confirmed(leader, dungeon, roster);
            assertEquals("challenge_admission_busy", hooks.last(leader));
            hooks.busy.clear();
            admission.confirmed(leader, dungeon, roster);
            hooks.party =
                    new ChallengeAdmission.PartySnapshot(
                            roster.partyId(), member.getUuid(), roster.players());
            admission.tick();
            assertFalse(admission.pending(leader));
            hooks.party = roster;
            admission.confirmed(leader, dungeon, roster);
            clock.addAndGet(Duration.ofSeconds(5).toNanos());
            admission.tick();
            assertEquals("challenge_admission_expired", hooks.last(member));
            admission.confirmed(leader, dungeon, roster);
            admission.disconnected(member);
            assertFalse(admission.pending(leader));

            hooks.party =
                    new ChallengeAdmission.PartySnapshot(null, member.getUuid(), List.of(member));
            admission.confirmed(member, boss, hooks.party);
            assertEquals(3, hooks.starts);
            assertEquals(List.of(member), hooks.lastParty);
            hooks.party = roster;
            admission.confirmed(leader, dungeon, roster);
            admission.close();
            assertFalse(admission.pending(member));
            admission.confirmed(member, boss, roster);
            assertEquals("challenge_admission_closed", hooks.last(member));
            assertEquals(3, hooks.starts);

            admission.reopen();
            assertFalse(admission.pending(leader));
            assertFalse(admission.pending(member));
            admission.confirmed(leader, dungeon, roster);
            assertEquals("challenge_admission_invite", hooks.last(member));
            admission.confirmed(member, dungeon, roster);
            assertEquals(4, hooks.starts);
        } finally {
            process.stop();
        }
    }

    @Test
    public void rosterChangesKeepConsentForSamePlayersButRequireConsentFromNewPlayers() {
        var process = MinecraftServer.updateProcess();
        try {
            var leader = player("Leader");
            var member = player("Member");
            var added = player("Added");
            UUID partyId = UUID.randomUUID();
            var original = new ChallengeAdmission.PartySnapshot(partyId, leader.getUuid(), List.of(leader, member));
            var enlarged = new ChallengeAdmission.PartySnapshot(partyId, leader.getUuid(), List.of(leader, member, added));
            var hooks = new State(original);
            hooks.accounts.put(added, UUID.randomUUID());
            var admission = new ChallengeAdmission(hooks);
            var dungeon = definition(ChallengeType.DUNGEON, "ruins");
            admission.confirmed(leader, dungeon, original);
            hooks.party = enlarged;
            admission.confirmed(member, dungeon, original);
            assertEquals(0, hooks.starts);
            assertTrue(admission.pending(leader));
            admission.tick();
            assertTrue(admission.pending(added));
            assertEquals("challenge_admission_invite", hooks.last(added));
            admission.confirmed(member, dungeon, enlarged);
            assertEquals(0, hooks.starts);
            admission.confirmed(added, dungeon, enlarged);
            assertEquals(1, hooks.starts);
            assertEquals(enlarged.players(), hooks.lastParty);

            admission.confirmed(leader, dungeon, enlarged);
            hooks.party = original;
            admission.tick();
            assertFalse(admission.pending(added));
            assertTrue(admission.pending(leader));
            admission.confirmed(member, dungeon, original);
            assertEquals(2, hooks.starts);
            assertEquals(original.players(), hooks.lastParty);

            admission.confirmed(leader, dungeon, original);
            hooks.accounts.put(leader, UUID.randomUUID());
            hooks.party = enlarged;
            admission.tick();
            assertFalse(admission.pending(leader));
            assertFalse(admission.pending(added));
            assertEquals(2, hooks.starts);
        } finally {
            process.stop();
        }
    }

    private static final class State implements ChallengeAdmission.Hooks {
        final Map<Player, UUID> accounts = new HashMap<>();
        final Set<Player> busy = new HashSet<>();
        final Map<Player, String> notifications = new HashMap<>();
        ChallengeAdmission.PartySnapshot party;
        int revision, starts;
        Player initiator;
        List<Player> lastParty;

        State(ChallengeAdmission.PartySnapshot party) {
            this.party = party;
            party.players().forEach(p -> accounts.put(p, UUID.randomUUID()));
        }

        public ChallengeAdmission.PartySnapshot party(Player p) {
            return party;
        }

        public UUID account(Player p) {
            return accounts.get(p);
        }

        public boolean available(Player p, Definition d) {
            return !busy.contains(p);
        }

        public Object revision() {
            return revision;
        }

        public void start(Definition d, List<Player> players, Player owner) {
            starts++;
            lastParty = players;
            initiator = owner;
        }

        public void message(Player p, String key, Object... args) {
            notifications.put(p, key);
        }

        String last(Player p) {
            return notifications.get(p);
        }
    }

    private static Definition definition(ChallengeType type, String id) {
        return new Definition(
                type, id, id, null, null, null, null, 1, 4, 90, 1, 5, 1, new JsonObject());
    }

    private static Player player(String name) {
        var connection =
                new PlayerConnection() {
                    public void sendPacket(SendablePacket p) {}

                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), name));
    }
}
