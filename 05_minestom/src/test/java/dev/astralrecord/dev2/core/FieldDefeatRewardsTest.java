package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import dev.astralrecord.dev2.core.FieldDefeatRewards.Candidate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public final class FieldDefeatRewardsTest {
    private static final UUID FIELD = UUID.randomUUID();
    private static final UUID OTHER_FIELD = UUID.randomUUID();

    @Test
    public void includesEligibleAttackersRegardlessOfDistanceOrInstance() {
        UUID killer = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID nonGameplay = UUID.randomUUID();
        UUID disconnected = UUID.randomUUID();
        var candidates = Map.of(killer, new Candidate(FIELD, 0, 0, 0, true, false, false),
                first, at(FIELD, 100, 0, 0), second, at(OTHER_FIELD, 0, 0, 0),
                dead, new Candidate(FIELD, 0, 0, 0, true, true, true),
                offline, new Candidate(FIELD, 0, 0, 0, false, false, true),
                nonGameplay, new Candidate(FIELD, 0, 0, 0, true, false, false));
        assertEquals(List.of(first, second), FieldDefeatRewards.recipients(
                List.of(first, dead, second, offline, nonGameplay, disconnected, first), killer, List.of(), candidates));
    }

    @Test
    public void includesTheEligibleKillerWithoutAPartyOrRecordedAttackers() {
        UUID killer = UUID.randomUUID();
        assertEquals(List.of(killer), FieldDefeatRewards.recipients(
                List.of(), killer, List.of(), Map.of(killer, at(FIELD, 0, 0, 0))));
    }

    @Test
    public void appendsOnlyEligibleNearbyPartyMembersInOrderWithoutDuplicates() {
        UUID killer = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        UUID near = UUID.randomUUID();
        UUID inside = UUID.randomUUID();
        UUID far = UUID.randomUUID();
        UUID elsewhere = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID nonGameplay = UUID.randomUUID();
        var candidates = Map.of(killer, at(FIELD, 0, 0, 0), edge, at(FIELD, 36, 48, 0),
                near, at(FIELD, 3, 0, 1), inside, at(FIELD, 0, 0, 59), far, at(FIELD, 36, 48, .01),
                elsewhere, at(OTHER_FIELD, 1, 0, 0),
                offline, new Candidate(FIELD, 0, 0, 0, false, false, true),
                dead, new Candidate(FIELD, 0, 0, 0, true, true, true),
                nonGameplay, new Candidate(FIELD, 0, 0, 0, true, false, false));
        assertEquals(List.of(near, killer, edge, inside), FieldDefeatRewards.recipients(List.of(near, killer, near), killer,
                List.of(killer, far, edge, near, elsewhere, inside, offline, dead, nonGameplay, edge), candidates));
    }

    @Test
    public void scalesExperienceByAbsoluteLevelGapWithAFloor() {
        assertEquals(100, FieldDefeatRewards.experience(100, 10, 10, 1));
        assertEquals(95, FieldDefeatRewards.experience(100, 11, 10, 1));
        assertEquals(90, FieldDefeatRewards.experience(100, 8, 10, 1));
        assertEquals(15, FieldDefeatRewards.experience(100, 10, 27, 1));
        assertEquals(10, FieldDefeatRewards.experience(100, 10, 28, 1));
        assertEquals(15, FieldDefeatRewards.experience(100, 80, 10, 1.5));
        assertEquals(1, FieldDefeatRewards.experience(1, 80, 10, 1));
        assertEquals(0, FieldDefeatRewards.experience(0, 10, 10, 1.5));
    }

    private static Candidate at(UUID instance, double x, double y, double z) {
        return new Candidate(instance, x, y, z, true, false, true);
    }
}
