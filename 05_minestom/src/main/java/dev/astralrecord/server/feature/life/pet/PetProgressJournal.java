package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import java.util.Objects;
import java.util.UUID;

/** An isolated surrenderable write intent. One snapshot keeps the same operation ID while unconfirmed. */
final class PetProgressJournal {
    record Pending(UUID account, UUID pet, UUID operation, long version, double health, boolean dead) {
        JsonObject payload() {
            var body = new JsonObject();
            body.addProperty("operationId", operation.toString());
            body.addProperty("updatedBy", account.toString());
            body.addProperty("expectedVersion", version);
            body.addProperty("experience", 0);
            body.addProperty("healthRatio", health);
            body.addProperty("isDead", dead);
            return body;
        }
    }

    private final UUID account;
    private final UUID pet;
    private long version;
    private double confirmedHealth;
    private boolean confirmedDead;
    private double targetHealth;
    private boolean targetDead;
    private Pending pending;

    PetProgressJournal(UUID account, UUID pet, long version, double health, boolean dead) {
        this.account = Objects.requireNonNull(account);
        this.pet = Objects.requireNonNull(pet);
        if (version < 0 || !Double.isFinite(health) || health < 0 || health > 1)
            throw new IllegalArgumentException("Invalid initial pet progression");
        this.version = version;
        targetDead = confirmedDead = dead || health == 0;
        targetHealth = confirmedHealth = targetDead ? 0 : health;
    }

    void damage(double health, boolean dead) {
        if (!Double.isFinite(health) || health < 0 || health > 1
                || targetDead || health > targetHealth) return;
        targetDead = dead || health == 0;
        targetHealth = targetDead ? 0 : health;
    }

    Pending snapshot(UUID operation) {
        if (pending != null) return pending;
        if (targetHealth == confirmedHealth && targetDead == confirmedDead) return null;
        return pending = new Pending(account, pet, Objects.requireNonNull(operation), version, targetHealth, targetDead);
    }

    boolean accept(UUID operation, JsonObject receipt) {
        if (receipt == null) return false;
        var row = PetData.object(receipt, "instance");
        var details = PetData.object(row, "details");
        var hp = details.get("healthRatio");
        var dead = details.get("isDead");
        var version = row.get("version");
        if (hp == null || !hp.isJsonPrimitive() || !hp.getAsJsonPrimitive().isNumber()
                || dead == null || !dead.isJsonPrimitive() || !dead.getAsJsonPrimitive().isBoolean()
                || version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()) return false;
        try {
            return accept(operation, UUID.fromString(PetData.text(row, "accountId", "")),
                    UUID.fromString(PetData.text(row, "instanceId", "")), version.getAsBigDecimal().longValueExact(),
                    hp.getAsDouble(), dead.getAsBoolean());
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            return false;
        }
    }

    boolean accept(UUID operation, UUID account, UUID pet, long nextVersion, double health, boolean dead) {
        if (pending == null || !pending.operation().equals(operation) || !this.account.equals(account)
                || !this.pet.equals(pet) || nextVersion <= version || pending.health() != health || pending.dead() != dead)
            return false;
        version = nextVersion;
        confirmedHealth = health;
        confirmedDead = dead;
        pending = null;
        return true;
    }
}
