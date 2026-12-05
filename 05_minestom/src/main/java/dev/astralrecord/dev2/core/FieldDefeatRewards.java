package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.status.CharacterCombat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;
import net.minestom.server.entity.Player;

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

    record Rates(double luck, double expPercent, DoubleSupplier dropPercent) {}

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

    static Rates rates(Player recipient, CharacterCombat combat, ChannelBoosts.Rates boosts, RandomGenerator random) {
        int heldSlot = recipient.getHeldSlot();
        var values = SkillBuffs.values(recipient, combat.rollExperienceAndLuck(heldSlot, random::nextDouble));
        DoubleSupplier dropPercent = () -> {
            double base = combat.rollDropRate(heldSlot, random::nextDouble);
            return SkillBuffs.values(recipient, Map.of("DROP_RATE_INCREASE", base)).get("DROP_RATE_INCREASE")
                    * boosts.drop();
        };
        return new Rates(Math.max(0d, values.get("LUCK")), values.get("EXPERIENCE_GAIN_RATE") * boosts.exp(), dropPercent);
    }

    static long experience(long base, int playerLevel, int mobLevel, double ratePercent) {
        if (base <= 0) return 0;
        long gap = Math.abs((long) playerLevel - mobLevel);
        long scaled = Math.max(1, Math.round(base * Math.max(.1, 1 - gap * .05)));
        return Math.round(scaled * ratePercent / 100d);
    }
}
