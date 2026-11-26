package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.model.DodgeCharges;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DodgeServiceResourcesTest {
    private final StatusService statusService = mock(StatusService.class);
    private final AstPlayer player = mock(AstPlayer.class);
    private final DodgeCharges charges = new DodgeCharges();
    private final DodgeService service = new DodgeService(
        mock(AstralRecord.class), statusService, mock(InventoryService.class), mock(PlayerHudService.class),
        mock(ParticleDisplayService.class), mock(ConditionService.class));

    @BeforeEach
    void setUp() {
        when(player.getDodgeCharges()).thenReturn(charges);
    }

    @Test
    void missingChargeLeavesEnergyAndTheFreeUseAvailable() {
        assertTrue(charges.tryConsume(100L));
        setEnergy(100.0D);
        service.setEnergyCostResolver(ignored -> fail("Cost resolver was invoked without a charge"));

        assertFalse(service.tryConsumeDodgeResources(player, 200L));
        verify(statusService, never()).consumeEnergy(eq(player), anyDouble());
    }

    @Test
    void insufficientEnergyLeavesTheChargeAvailable() {
        setEnergy(DodgeService.DEFAULT_ENERGY_COST - 1.0D);

        assertFalse(service.tryConsumeDodgeResources(player, 100L));
        assertEquals(new DodgeCharges.Snapshot(1, 1, 0L), charges.snapshot(100L));
        verify(statusService, never()).consumeEnergy(eq(player), anyDouble());
    }

    @Test
    void freeDodgeStillConsumesACharge() {
        setEnergy(0.0D);
        service.setEnergyCostResolver(ignored -> 0.0D);

        assertTrue(service.tryConsumeDodgeResources(player, 100L));
        assertEquals(new DodgeCharges.Snapshot(0, 1, 2100L), charges.snapshot(100L));
        verify(statusService).consumeEnergy(player, 0.0D);
    }

    private void setEnergy(double energy) {
        when(statusService.getStatus(player)).thenReturn(
            new StatusSnapshot(Map.of(), 1.0D, 0.0D, energy, 0.0D, 0L, LocalDateTime.MIN));
    }
}
