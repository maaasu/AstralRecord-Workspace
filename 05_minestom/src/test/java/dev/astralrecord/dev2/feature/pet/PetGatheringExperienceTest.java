package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonParser;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PetGatheringExperienceTest {
    @org.junit.Rule public final org.junit.rules.TemporaryFolder folder = new org.junit.rules.TemporaryFolder();
    @Test public void usesMasterGainAndRetainsCapturedPetVersionAndHealth() {
        var account = UUID.randomUUID();
        var harvest = UUID.randomUUID();
        var pet = pet(false, false, 1);
        var rules = PetExperienceRules.parse(JsonParser.parseString("""
                {"gatheringGain":{"base":35,"perLevel":11.5}}
                """).getAsJsonObject());
        var award = PetGatheringExperience.prepare(account, harvest, 3, true, false, true, pet, pet, rules);
        assertNotNull(award);
        assertEquals(69, award.experience());
        assertEquals(pet.id(), award.pet());
        assertEquals(9, award.payload().get("expectedVersion").getAsLong());
        assertEquals(1d, award.payload().get("healthRatio").getAsDouble(), 0d);
        assertEquals(account.toString(), award.payload().get("updatedBy").getAsString());
        assertFalse(award.payload().has("cooldowns"));
        assertNotEquals(harvest, award.operation());
        assertEquals(award, PetGatheringExperience.prepare(account, harvest, 3, true, false, true, pet, pet, rules));
    }

    @Test public void neverTargetsUnconfirmedAfkInactiveOrChangedPet() {
        var account = UUID.randomUUID();
        var harvest = UUID.randomUUID();
        var pet = pet(false, false, .7);
        var rules = PetExperienceRules.parse(new com.google.gson.JsonObject());
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, false, false, true, pet, pet, rules));
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, true, true, true, pet, pet, rules));
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, true, false, false, pet, pet, rules));
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, true, false, true, pet, pet(false, false, .7), rules));
        var dead = pet(false, true, 0);
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, true, false, true, dead, dead, rules));
        var egg = pet(true, false, 0);
        assertNull(PetGatheringExperience.prepare(account, harvest, 4, true, false, true, egg, egg, rules));
    }

    @Test public void lostPetExpResponseIsRecoveredWithoutAnotherMutationOrAnotherPet() throws Exception {
        var owner = UUID.randomUUID();
        var harvest = UUID.randomUUID();
        var pet = pet(false, false, 1);
        var rules = PetExperienceRules.parse(new com.google.gson.JsonObject());
        var candidate = PetGatheringExperience.prepare(owner, harvest, 4, true, false, true, pet, pet, rules);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var reply = new java.util.concurrent.atomic.AtomicReference<PetGatheringSettlement.Receipt>();
        var backend = new PetGatheringSettlement.Backend() {
            @Override public PetGatheringSettlement.Receipt submit(PetGatheringExperience.Candidate frozen)
                    throws java.io.IOException {
                assertEquals(60, frozen.experience());
                calls.incrementAndGet();
                throw new java.io.IOException("Lost mock receipt");
            }
            @Override public PetGatheringSettlement.Receipt receipt(UUID account, UUID operation) {
                assertEquals(owner, account);
                assertEquals(candidate.operation(), operation);
                return reply.get();
            }
        };
        var path = folder.newFolder().toPath();
        var settlement = new PetGatheringSettlement(path, backend);
        assertEquals(PetGatheringSettlement.Result.PENDING, settlement.begin(candidate, () -> true));
        var restarted = new PetGatheringSettlement(path, backend);
        var replacement = pet(false, false, 1);
        var changed = PetGatheringExperience.prepare(owner, harvest, 4, true, false, true, replacement, replacement, rules);
        assertThrows(java.io.IOException.class, () -> restarted.begin(changed, () -> true));
        assertEquals(PetGatheringSettlement.Result.INELIGIBLE, restarted.recover(UUID.randomUUID(), candidate.operation()));
        reply.set(new PetGatheringSettlement.Receipt(candidate.operation(), owner, replacement.id(), 10, 1d));
        assertEquals(PetGatheringSettlement.Result.PENDING, restarted.recover(owner, candidate.operation()));
        reply.set(new PetGatheringSettlement.Receipt(candidate.operation(), owner, pet.id(), 10, 1d));
        assertEquals(PetGatheringSettlement.Result.CONFIRMED, restarted.recover(owner, candidate.operation()));
        assertEquals(PetGatheringSettlement.Result.CONFIRMED, restarted.begin(candidate, () -> true));
        assertEquals(1, calls.get());
    }

    @Test public void apiTransportSendsFullHealthPetExpOnceAfterDroppedResponse() throws Exception {
        var api = new dev.astralrecord.dev2.infrastructure.api.PetProgressTransportFixture();
        var transport = new PetGatheringTransport(api.connect(folder.newFolder().toPath()));
        var defaultRules = PetExperienceRules.parse(new com.google.gson.JsonObject());
        var equipped = new PetData.Pet(api.pet(), "wolf", "80a00001", false, 17, "wolf", "male",
                1, 1d, 1d, false, "", "", 0d);
        var candidate = PetGatheringExperience.prepare(api.owner(), UUID.randomUUID(), 4, true, false, true,
                equipped, equipped, defaultRules);
        api.expectExperience(60);
        assertNull(transport.receipt(api.owner(), candidate.operation()));
        var ledger = folder.newFolder().toPath();
        var service = new PetGatheringSettlement(ledger, transport);
        assertEquals(PetGatheringSettlement.Result.CONFIRMED, service.begin(candidate, () -> true));
        var restarted = new PetGatheringSettlement(ledger, transport);
        assertEquals(PetGatheringSettlement.Result.CONFIRMED, restarted.recover(api.owner(), candidate.operation()));
        assertEquals(PetGatheringSettlement.Result.CONFIRMED, restarted.begin(candidate, () -> true));
        assertEquals(1, api.writes());
        assertEquals(60, api.grantedExperience());
        assertEquals(1d, transport.receipt(api.owner(), candidate.operation()).health(), 0d);
    }

    private static PetData.Pet pet(boolean egg, boolean dead, double health) {
        return new PetData.Pet(UUID.randomUUID(), "wolf", "90a00001", egg, 9, "wolf", "male",
                1, 1d, health, dead, "", "", 0d);
    }
}
