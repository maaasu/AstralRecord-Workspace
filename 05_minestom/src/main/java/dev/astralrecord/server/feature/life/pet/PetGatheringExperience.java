package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Builds a frozen, isolated candidate for an already confirmed harvest. Does not submit it. */
final class PetGatheringExperience {
    record Candidate(UUID account, UUID harvest, UUID operation, UUID pet, long version, double health, long experience) {
        JsonObject payload() {
            var body = new JsonObject();
            body.addProperty("operationId", operation.toString());
            body.addProperty("updatedBy", account.toString());
            body.addProperty("expectedVersion", version);
            body.addProperty("experience", experience);
            body.addProperty("healthRatio", health);
            body.addProperty("isDead", false);
            return body;
        }
    }

    private PetGatheringExperience() {}

    static Candidate prepare(UUID account, UUID harvest, int level, boolean rewardConfirmed, boolean afk,
                             boolean active, PetData.Pet captured, PetData.Pet equipped, PetExperienceRules rules) {
        if (!rewardConfirmed || afk || !active || account == null || harvest == null || rules == null
                || captured == null || equipped == null || !captured.equals(equipped) || captured.egg() || captured.dead()
                || captured.id() == null || captured.version() < 0 || !(captured.health() > 0d && captured.health() <= 1d))
            return null;
        long experience = rules.gathering().experience(level);
        if (experience <= 0) return null;
        // Independent operation namespace; retries retain both this ID and the exact original payload.
        var operation = UUID.nameUUIDFromBytes(("astralrecord:pet-gathering:v1:" + account + ":" + harvest)
                .getBytes(StandardCharsets.UTF_8));
        return new Candidate(Objects.requireNonNull(account), harvest, operation, captured.id(), captured.version(),
                captured.health(), experience);
    }
}
