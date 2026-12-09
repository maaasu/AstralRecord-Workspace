package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;

/** Request/receipt adapter for the isolated gathering test; not registered at runtime. */
final class PetGatheringTransport implements PetGatheringSettlement.Backend {
    private final AstralApi api;

    PetGatheringTransport(AstralApi api) { this.api = api; }

    @Override public PetGatheringSettlement.Receipt submit(PetGatheringExperience.Candidate frozen) throws IOException {
        return decode(frozen.operation(), api.petRequest("POST",
                path(frozen.account()) + "/" + frozen.pet() + "/progress", frozen.payload()));
    }

    @Override public PetGatheringSettlement.Receipt receipt(UUID account, UUID operation) throws IOException {
        try {
            // The response doesn't echo the operation. Bind it to this exact account-scoped receipt request.
            return decode(operation, api.petRequest("GET", path(account) + "/operations/" + operation, null));
        } catch (AstralApi.RequestRejected missing) {
            if (missing.status() == 404) return null;
            throw missing;
        }
    }

    private static String path(UUID account) { return "pet/accounts/" + account; }

    private static PetGatheringSettlement.Receipt decode(UUID operation, JsonObject reply) throws IOException {
        try {
            var instance = reply.getAsJsonObject("instance");
            var details = instance.getAsJsonObject("details");
            var version = instance.getAsJsonPrimitive("version");
            var health = details.getAsJsonPrimitive("healthRatio");
            var dead = details.getAsJsonPrimitive("isDead");
            if (!version.isNumber() || !health.isNumber() || !dead.isBoolean() || dead.getAsBoolean()
                    || !(health.getAsDouble() > 0d && health.getAsDouble() <= 1d))
                throw new IllegalArgumentException("Invalid pet EXP receipt fields");
            return new PetGatheringSettlement.Receipt(operation, UUID.fromString(instance.get("accountId").getAsString()),
                    UUID.fromString(instance.get("instanceId").getAsString()), version.getAsBigDecimal().longValueExact(),
                    health.getAsDouble());
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid pet EXP receipt", malformed);
        }
    }
}
