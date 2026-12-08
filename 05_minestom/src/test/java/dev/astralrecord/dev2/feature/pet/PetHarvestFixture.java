package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.PetProgressTransportFixture;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

/** Test-only connector between native gathering inputs and the fake pet API. */
public final class PetHarvestFixture {
    private final PetProgressTransportFixture api = new PetProgressTransportFixture();
    private final PetGatheringTransport transport;
    private final PetData.Pet equipped;
    private final Path ledger;

    public PetHarvestFixture(Path apiRoot, Path ledger) throws IOException {
        this.ledger = ledger;
        transport = new PetGatheringTransport(api.connect(apiRoot));
        equipped = new PetData.Pet(api.pet(), "wolf", "80a00001", false, 17, "wolf", "male",
                1, 1d, 1d, false, "", "", 0d);
    }
    public UUID account() { return api.owner(); }
    public int writes() { return api.writes(); }
    public long experience() { return api.grantedExperience(); }
    public void expectExperience(long amount) { api.expectExperience(amount); }

    public boolean settle(UUID harvest, int level, boolean receiptConfirmed) throws IOException {
        var candidate = PetGatheringExperience.prepare(api.owner(), harvest, level, receiptConfirmed, false, true,
                equipped, equipped, PetExperienceRules.parse(new JsonObject()));
        return new PetGatheringSettlement(ledger, transport).begin(candidate, () -> true)
                == PetGatheringSettlement.Result.CONFIRMED;
    }
}
