package dev.astralrecord.dev2.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class FieldDefeatRewards {
    private static final double PARTY_RANGE_SQUARED = 60 * 60;

    record Candidate(UUID instance, double x, double y, double z, boolean online, boolean dead, boolean gameplay) {
        boolean near(Candidate other) {
            if (instance == null || !instance.equals(other.instance)) return false;
            double dx = x - other.x;
            double dy = y - other.y;
            double dz = z - other.z;
            return dx * dx + dy * dy + dz * dz <= PARTY_RANGE_SQUARED;
        }
    }

    private FieldDefeatRewards() {}

    static List<UUID> recipients(List<UUID> attackers, UUID killer, List<UUID> party, Map<UUID, Candidate> candidates) {
        var recipients = new LinkedHashSet<UUID>();
        for (UUID id : attackers) {
            if (eligible(candidates.get(id))) recipients.add(id);
        }
        Candidate origin = candidates.get(killer);
        if (party.isEmpty()) {
            if (eligible(origin)) recipients.add(killer);
        } else if (origin != null) {
            for (UUID id : party) {
                Candidate member = candidates.get(id);
                if (eligible(member) && origin.near(member)) recipients.add(id);
            }
        }
        return List.copyOf(recipients);
    }

    private static boolean eligible(Candidate candidate) {
        return candidate != null && candidate.online() && !candidate.dead() && candidate.gameplay();
    }

    static long experience(long base, int playerLevel, int mobLevel, double rate) {
        long gap = Math.abs((long) playerLevel - mobLevel);
        return base == 0 ? 0 : Math.max(1, Math.round(base * Math.max(.1, 1 - gap * .05) * rate));
    }
}
