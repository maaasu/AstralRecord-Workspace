package dev.astralrecord.server.feature.social.party;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** 現在のサーバープロセス内で、所属・招待・参加申請を同じロックで更新する。 */
final class PartyRoster {
    static final int MAX_MEMBERS = 6;
    static final String RECRUITMENT_MESSAGE_UPDATED = "P_5970";
    private static final int MAX_RECRUITMENT_LENGTH = 50;

    private final Map<UUID, Party> parties = new LinkedHashMap<>();
    private final Map<UUID, Party> memberships = new HashMap<>();
    private final Map<UUID, Map<UUID, Party>> invites = new HashMap<>();
    private final Set<UUID> partyChat = new HashSet<>();
    private Predicate<UUID> challengeGuard = ignored -> false;

    synchronized void challengePartyGuard(Predicate<UUID> guard) {
        challengeGuard = Objects.requireNonNull(guard);
    }

    synchronized View party(UUID member) {
        Party party = memberships.get(member);
        return party == null ? null : party.view();
    }

    synchronized List<View> parties() {
        return parties.values().stream().map(Party::view).toList();
    }

    synchronized List<View> recruitmentBoard() {
        return parties.values().stream().filter(Party::joinable).map(Party::view).toList();
    }

    synchronized View recruitment(UUID partyId) {
        Party party = parties.get(partyId);
        return party != null && party.joinable() ? party.view() : null;
    }

    synchronized List<UUID> invitations(UUID target) {
        return List.copyOf(invites.getOrDefault(target, Map.of()).keySet());
    }

    synchronized List<UUID> requests(UUID leader) {
        Party party = memberships.get(leader);
        return party != null && party.leader.equals(leader) ? List.copyOf(party.requests) : List.of();
    }

    synchronized Result updateFromMenu(UUID actor, UUID partyId, Supplier<Result> action) {
        Party party = memberships.get(actor);
        return party != null && party.id.equals(partyId) ? action.get() : Result.of("party_changed");
    }

    synchronized Result create(UUID actor) {
        if (memberships.containsKey(actor)) return Result.of("P_5901");
        createParty(actor);
        return Result.of("P_5900");
    }

    private Party createParty(UUID leader) {
        Party party = new Party(leader);
        parties.put(party.id, party);
        join(party, leader, new ArrayList<>());
        return party;
    }

    synchronized Result invite(UUID inviter, UUID target) {
        if (inviter.equals(target)) return Result.of("P_5904");
        if (blockedByChallenge(inviter, target)) return Result.of("P_7024");
        if (memberships.containsKey(target)) return Result.of("P_5906");
        Party party = memberships.get(inviter);
        if (party == null) party = createParty(inviter);
        if (!party.leader.equals(inviter)) return Result.of("P_5920");
        if (party.full()) return Result.of("P_5903", MAX_MEMBERS);

        invites.computeIfAbsent(target, ignored -> new LinkedHashMap<>()).put(inviter, party);
        return Result.of("P_5907", target).with(List.of(
                Notice.clickable(target, "accept", inviter, "P_5908", inviter)));
    }

    synchronized Result accept(UUID player, UUID inviter) {
        if (blockedByChallenge(player, inviter)) return Result.of("P_7024");
        Party party = invites.getOrDefault(player, Map.of()).get(inviter);
        if (party == null) return Result.of("P_5911", inviter);
        if (memberships.containsKey(player)) return Result.of("P_5901");
        if (party.full()) return Result.of("P_5903", MAX_MEMBERS);

        var notices = new ArrayList<Notice>();
        join(party, player, notices);
        return Result.of("P_5912", inviter).with(notices);
    }

    synchronized Result decline(UUID player, UUID inviter) {
        var sent = invites.get(player);
        if (sent == null || sent.remove(inviter) == null) return Result.of("P_5911", inviter);
        if (sent.isEmpty()) invites.remove(player);
        return Result.of("P_5914", inviter).with(List.of(Notice.of(inviter, "P_5915", player)));
    }

    synchronized Result leave(UUID player) {
        Party party = memberships.get(player);
        if (party == null) return Result.of("P_5902");
        return Result.of("P_5916").with(removeMember(party, player, player));
    }

    synchronized List<Notice> disconnect(UUID player, String name) {
        clearRequests(player);
        clearInvites(player);
        Party party = memberships.get(player);
        return party == null ? List.of() : removeMember(party, player, name);
    }

    synchronized Result disband(UUID actor) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        List<Notice> notices = notifyMembers(party, actor, "P_5918");
        for (UUID member : party.members) {
            memberships.remove(member);
            partyChat.remove(member);
            clearInvites(member);
        }
        parties.remove(party.id);
        return Result.of("P_5918").with(notices);
    }

    synchronized Result kick(UUID actor, UUID target) {
        if (actor.equals(target)) return Result.of("P_5925");
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        if (!party.members.contains(target)) return Result.of("P_5924");

        List<Notice> notices = removeMember(party, target, target);
        notices.removeIf(notice -> notice.recipient.equals(actor));
        notices.add(Notice.of(target, "P_5922"));
        return Result.of("P_5921", target).with(notices);
    }

    synchronized Result promote(UUID actor, UUID target) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        if (!party.members.contains(target)) return Result.of("P_5924");

        party.leader = target;
        party.requests.clear();
        return Result.of("P_5923", target).with(notifyMembers(party, actor, "P_5923", target));
    }

    synchronized Result toggleChat(UUID actor) {
        if (!memberships.containsKey(actor)) return Result.of("P_5902");
        if (partyChat.add(actor)) return Result.of("P_5926");
        partyChat.remove(actor);
        return Result.of("P_5927");
    }

    synchronized View chatParty(UUID actor) {
        return partyChat.contains(actor) ? party(actor) : null;
    }

    synchronized Result setRecruitmentMessage(UUID actor, String rawMessage) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        String message = rawMessage.replaceAll("\\p{Cc}", "").strip();
        if (message.isBlank()) return Result.of("P_5971");
        if (message.codePointCount(0, message.length()) > MAX_RECRUITMENT_LENGTH) {
            return Result.of("P_5972", MAX_RECRUITMENT_LENGTH);
        }
        party.recruitmentMessage = message;
        return Result.of(RECRUITMENT_MESSAGE_UPDATED);
    }

    synchronized Result setRecruitmentApproval(UUID actor, boolean approvalRequired) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        party.approvalRequired = approvalRequired;
        return Result.of(party.approvalRequired ? "P_5975" : "P_5976");
    }

    synchronized Result setRecruitmentPublished(UUID actor, boolean published) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        if (!published) {
            party.published = false;
            party.requests.clear();
            return Result.of("P_5974");
        }
        if (party.recruitmentMessage.isBlank()) return Result.of("P_5971");
        if (party.full()) return Result.of("P_5903", MAX_MEMBERS);
        party.published = true;
        return Result.of("P_5973");
    }

    synchronized Result request(UUID requester, UUID partyId, UUID expectedLeader) {
        if (memberships.containsKey(requester)) return Result.of("P_5901");
        Party party = parties.get(partyId);
        if (party == null || !party.leader.equals(expectedLeader) || !party.joinable()) return Result.of("P_5977");
        if (blockedByChallenge(requester, party.leader)) return Result.of("P_7024");
        PartyName name = new PartyName(party.leader);
        if (party.approvalRequired) {
            if (!party.requests.add(requester)) return Result.of("P_5983");
            return Result.of("P_5978", name).with(List.of(
                    Notice.clickable(party.leader, "approve", requester, "P_5979", requester)));
        }
        var notices = new ArrayList<Notice>();
        join(party, requester, notices);
        return Result.of("P_5982", name).with(notices);
    }

    synchronized Result approve(UUID actor, UUID requester) {
        Party party = memberships.get(actor);
        Result failure = leaderFailure(party, actor);
        if (failure != null) return failure;
        if (blockedByChallenge(actor, requester)) return Result.of("P_7024");
        if (!party.requests.contains(requester)) return Result.of("P_5980", requester);
        if (!party.joinable()) return Result.of("P_5977");
        if (memberships.containsKey(requester)) return Result.of("P_5906");

        var notices = new ArrayList<Notice>();
        join(party, requester, notices);
        notices.add(Notice.of(requester, "P_5982", new PartyName(actor)));
        return Result.of("P_5981", requester).with(notices);
    }

    private void join(Party party, UUID player, List<Notice> notices) {
        party.members.add(player);
        memberships.put(player, party);
        clearInvites(player);
        clearRequests(player);
        if (party.full() && party.published) {
            party.published = false;
            party.requests.clear();
            notices.add(Notice.of(party.leader, "P_5985"));
        }
        notices.addAll(notifyMembers(party, player, "P_5913", player));
    }

    private List<Notice> removeMember(Party party, UUID member, Object name) {
        party.members.remove(member);
        memberships.remove(member);
        partyChat.remove(member);
        clearInvites(member);
        var notices = new ArrayList<Notice>();
        if (party.members.isEmpty()) {
            parties.remove(party.id);
            return notices;
        }
        if (party.leader.equals(member)) {
            party.leader = party.members.getFirst();
            party.requests.clear();
            notices.addAll(notifyMembers(party, member, "P_5923", party.leader));
        }
        notices.addAll(notifyMembers(party, member, "P_5917", name));
        return notices;
    }

    private void clearInvites(UUID player) {
        invites.remove(player);
        for (var targets : invites.values()) targets.remove(player);
        invites.values().removeIf(Map::isEmpty);
    }

    private void clearRequests(UUID requester) {
        for (Party party : parties.values()) party.requests.remove(requester);
    }

    private boolean blockedByChallenge(UUID first, UUID second) {
        return challengeGuard.test(first) || challengeGuard.test(second);
    }

    private static Result leaderFailure(Party party, UUID player) {
        if (party == null) return Result.of("P_5902");
        return party.leader.equals(player) ? null : Result.of("P_5920");
    }

    private static List<Notice> notifyMembers(Party party, UUID excluded, String key, Object... args) {
        return party.members.stream().filter(member -> !excluded.equals(member))
                .map(member -> Notice.of(member, key, args)).toList();
    }

    private static final class Party {
        private final UUID id = UUID.randomUUID();
        private final List<UUID> members = new ArrayList<>();
        private final Set<UUID> requests = new LinkedHashSet<>();
        private UUID leader;
        private String recruitmentMessage = "";
        private boolean approvalRequired = true;
        private boolean published;

        private Party(UUID leader) {
            this.leader = leader;
        }

        private boolean full() {
            return members.size() >= MAX_MEMBERS;
        }

        private boolean joinable() {
            return published && !recruitmentMessage.isBlank() && !full();
        }

        private View view() {
            return new View(id, leader, List.copyOf(members), recruitmentMessage, approvalRequired, published);
        }
    }

    record View(UUID id, UUID leader, List<UUID> members, String recruitmentMessage,
                boolean approvalRequired, boolean published) {
        boolean isLeader(UUID player) {
            return leader.equals(player);
        }
    }

    record PartyName(UUID leader) {}

    record Result(String key, List<Notice> notices, Object... args) {
        static Result of(String key, Object... args) {
            return new Result(key, List.of(), args);
        }

        Result with(List<Notice> notices) {
            return new Result(key, List.copyOf(notices), args);
        }
    }

    record Notice(UUID recipient, String action, UUID target, String key, Object... args) {
        static Notice of(UUID recipient, String key, Object... args) {
            return new Notice(recipient, null, null, key, args);
        }

        static Notice clickable(UUID recipient, String action, UUID target, String key, Object... args) {
            return new Notice(recipient, action, target, key, args);
        }
    }
}
