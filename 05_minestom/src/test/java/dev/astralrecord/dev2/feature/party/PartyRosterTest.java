package dev.astralrecord.dev2.feature.party;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.Test;

public class PartyRosterTest {
    private final PartyRoster roster = new PartyRoster();
    private final UUID leader = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();

    @Test
    public void invitesCreatePartyAndJoiningClearsOtherInvitations() {
        UUID otherLeader = UUID.randomUUID();
        assertEquals("P_5907", roster.invite(leader, member).key());
        assertEquals("P_5907", roster.invite(otherLeader, member).key());
        assertEquals(List.of(leader, otherLeader), roster.invitations(member));

        assertEquals("P_5912", roster.accept(member, leader).key());
        assertEquals(List.of(leader, member), roster.party(leader).members());
        assertEquals(List.of(otherLeader), roster.party(otherLeader).members());
        assertTrue(roster.invitations(member).isEmpty());
        assertEquals("P_5911", roster.accept(member, otherLeader).key());
        assertEquals("P_5920", roster.disband(member).key());
    }

    @Test
    public void recruitmentApprovalStopsAtSixAndClearsPendingRequests() {
        roster.invite(leader, member);
        roster.accept(member, leader);
        UUID partyId = roster.party(leader).id();
        assertEquals("P_5971", roster.setRecruitmentPublished(leader, true).key());
        assertEquals("P_5972", roster.setRecruitmentMessage(leader, "𠮷".repeat(51)).key());
        assertEquals("P_5970", roster.setRecruitmentMessage(leader, "𠮷".repeat(50)).key());
        assertEquals("P_5973", roster.setRecruitmentPublished(leader, true).key());

        UUID pending = UUID.randomUUID();
        assertEquals("P_5978", roster.request(pending, partyId, leader).key());
        assertEquals("P_5983", roster.request(pending, partyId, leader).key());
        assertEquals("P_5920", roster.approve(member, pending).key());
        for (int index = 0; index < 4; index++) {
            UUID requester = UUID.randomUUID();
            assertEquals("P_5978", roster.request(requester, partyId, leader).key());
            assertEquals("P_5981", roster.approve(leader, requester).key());
        }
        assertEquals(PartyRoster.MAX_MEMBERS, roster.party(leader).members().size());
        assertFalse(roster.party(leader).published());
        assertTrue(roster.recruitmentBoard().isEmpty());
        assertTrue(roster.requests(leader).isEmpty());
        assertEquals("P_5980", roster.approve(leader, pending).key());
    }

    @Test
    public void departingLeaderTransfersOwnershipAndChatAndRequestsDoNotSurvive() {
        roster.invite(leader, member);
        roster.accept(member, leader);
        UUID pendingInvite = UUID.randomUUID();
        UUID pendingRequest = UUID.randomUUID();
        roster.invite(leader, pendingInvite);
        assertEquals("P_5926", roster.toggleChat(leader).key());
        UUID partyId = roster.party(leader).id();
        roster.setRecruitmentMessage(leader, "探索");
        roster.setRecruitmentPublished(leader, true);
        roster.request(pendingRequest, partyId, leader);

        roster.disconnect(leader, "leader");
        assertNull(roster.party(leader));
        assertNull(roster.chatParty(leader));
        assertEquals(member, roster.party(member).leader());
        assertTrue(roster.invitations(pendingInvite).isEmpty());
        assertTrue(roster.requests(member).isEmpty());
        assertEquals("P_5977", roster.request(pendingRequest, partyId, leader).key());

        assertEquals("P_5976", roster.setRecruitmentApproval(member, false).key());
        assertEquals("P_5982", roster.request(pendingRequest, partyId, member).key());
        assertEquals(List.of(member, pendingRequest), roster.party(member).members());
    }

    @Test public void activeChallengeBlocksNewInvitesAndAcceptanceWithoutConsumingTheInvite() {
        var enrolled = new java.util.HashSet<UUID>();
        roster.challengePartyGuard(enrolled::contains);
        enrolled.add(member);
        assertEquals("P_7024", roster.invite(leader, member).key());
        assertNull(roster.party(leader));
        assertTrue(roster.invitations(member).isEmpty());

        enrolled.clear();
        assertEquals("P_5907", roster.invite(leader, member).key());
        enrolled.add(leader);
        assertEquals("P_7024", roster.accept(member, leader).key());
        assertEquals(List.of(leader), roster.invitations(member));
        assertNull(roster.party(member));

        enrolled.clear();
        assertEquals("P_5912", roster.accept(member, leader).key());
        assertEquals(List.of(leader, member), roster.party(member).members());
    }

    @Test public void activeChallengeBlocksRecruitmentAndApprovalForEitherParticipant() {
        var enrolled = new java.util.HashSet<UUID>();
        roster.challengePartyGuard(enrolled::contains);
        roster.create(leader);
        var party = roster.party(leader).id();
        roster.setRecruitmentMessage(leader, "探索");
        roster.setRecruitmentPublished(leader, true);
        enrolled.add(leader);
        assertEquals("P_7024", roster.request(member, party, leader).key());
        assertTrue(roster.requests(leader).isEmpty());

        enrolled.clear();
        assertEquals("P_5978", roster.request(member, party, leader).key());
        enrolled.add(member);
        assertEquals("P_7024", roster.approve(leader, member).key());
        assertEquals(List.of(member), roster.requests(leader));
        assertNull(roster.party(member));

        enrolled.clear();
        assertEquals("P_5981", roster.approve(leader, member).key());
        assertEquals(List.of(leader, member), roster.party(member).members());
    }

    @Test
    public void staleMenuCannotDisbandNewParty() {
        roster.create(leader);
        UUID previous = roster.party(leader).id();
        roster.disband(leader);
        roster.invite(leader, member);
        assertEquals("party_changed", roster.updateFromMenu(leader, previous, () -> roster.disband(leader)).key());
        assertEquals(List.of(leader), roster.party(leader).members());
        assertEquals(List.of(leader), roster.invitations(member));
    }
}
