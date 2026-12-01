package io.github.maaasu.astralRecord.feature.status.service;

import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.model.DodgeCharges;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.status.model.HealthRecoveryContext;
import io.github.maaasu.astralRecord.feature.status.model.HealthRecoveryNotification;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import org.bukkit.entity.Player;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatusServiceConditionTest {

    /** 昇格時は更新後の上限を使い、条件による阻害・半減や通常の回復通知を適用しない。 */
    @Test
    void levelUpRestoresAllCombatResourcesToTheirUpdatedMaximum() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        DodgeCharges charges = new DodgeCharges();
        charges.tryConsume(100L);
        when(player.getDodgeCharges()).thenReturn(charges);
        when(player.getStatusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 120.0D,
            StatusType.MAX_MANA, 75.0D,
            StatusType.MAX_ENERGY, 40.0D,
            StatusType.MAX_SHIELD, 30.0D,
            StatusType.DODGE_COUNT, 2.0D
        ), 5.0D, 2.0D, 3.0D));
        PassiveSkillService passiveSkillService = mock(PassiveSkillService.class);
        when(passiveSkillService.isPassiveSkillActive(player, StatusService.SHIELD_ACTIVATE_SKILL_ID)).thenReturn(true);
        ConditionService conditionService = mock(ConditionService.class);
        when(conditionService.isHealingBlocked(any(AstEntity.class))).thenReturn(true);
        StatusService statusService = new StatusService();
        statusService.setPassiveSkillService(passiveSkillService);
        statusService.setConditionService(conditionService);
        statusService.setPhoenixPresentPredicate(ignored -> true);
        statusService.setHpRecoveryListener(notification -> fail("Level-up restoration counted as healing"));

        statusService.restoreAfterLevelUp(player);

        ArgumentCaptor<StatusSnapshot> captured = ArgumentCaptor.forClass(StatusSnapshot.class);
        verify(player).setStatusSnapshot(captured.capture());
        StatusSnapshot restored = captured.getValue();
        assertEquals(120.0D, restored.getCurrentHp());
        assertEquals(75.0D, restored.getCurrentMp());
        assertEquals(40.0D, restored.getCurrentEnergy());
        assertEquals(30.0D, restored.getCurrentShield());
        assertEquals(new DodgeCharges.Snapshot(3, 3, 0L), charges.snapshot(100L));
    }

    /** 共通シールド枠で有効な一時シールドの残量と表示基準を昇格で上書きしない。 */
    @Test
    void levelUpPreservesTemporaryShieldWithoutRefillingIt() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        when(player.getDodgeCharges()).thenReturn(new DodgeCharges());
        AtomicReference<StatusSnapshot> state = new AtomicReference<>(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 120.0D,
            StatusType.MAX_MANA, 75.0D,
            StatusType.MAX_ENERGY, 40.0D,
            StatusType.MAX_SHIELD, 30.0D
        ), 5.0D, 2.0D, 3.0D));
        when(player.getStatusSnapshot()).thenAnswer(invocation -> state.get());
        doAnswer(invocation -> {
            state.set(invocation.getArgument(0));
            return null;
        }).when(player).setStatusSnapshot(any(StatusSnapshot.class));
        StatusService statusService = new StatusService();
        statusService.grantTemporaryShield(player, 60.0D, 1200L);
        StatusSnapshot granted = state.get();
        long damagedAtMs = 100L;
        StatusSnapshot damaged = new StatusSnapshot(granted.getValues(), granted.getCurrentHp(),
            granted.getCurrentMp(), granted.getCurrentEnergy(), 12.0D, damagedAtMs, granted.getCalculatedAt());
        state.set(damaged);

        statusService.restoreAfterLevelUp(player);

        assertEquals(120.0D, state.get().getCurrentHp());
        assertEquals(12.0D, state.get().getCurrentShield());
        assertEquals(60.0D, statusService.getShieldDisplayCapacity(player));
        assertEquals(damagedAtMs, state.get().getShieldChangedAtMs());
    }

    /**
     * 回復阻害中は通常回復を拒否し、administrative restoreAllは例外的に全回復する。
     */
    @Test
    void healingInhibitionBlocksNormalRecoveryButRestoreAllRemainsAdministrativeException() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 50.0D,
            StatusType.MAX_ENERGY, 30.0D
        ), 5.0D, 2.0D, 3.0D);
        when(player.getStatusSnapshot()).thenReturn(snapshot);

        ConditionService conditionService = mock(ConditionService.class);
        when(conditionService.isHealingBlocked(any(AstEntity.class))).thenReturn(true);
        StatusService statusService = new StatusService();
        statusService.setConditionService(conditionService);
        double[] notifiedAmount = {-1.0D};
        statusService.setHpRecoveryListener(notification -> notifiedAmount[0] = notification.amount());

        assertEquals(5.0D, statusService.recoverHp(player, 10.0D).getCurrentHp(), 0.0001D);
        assertEquals(2.0D, statusService.recoverMp(player, 10.0D).getCurrentMp(), 0.0001D);
        assertEquals(3.0D, statusService.recoverEnergy(player, 10.0D).getCurrentEnergy(), 0.0001D);
        verify(player, never()).setStatusSnapshot(any(StatusSnapshot.class));

        StatusSnapshot restored = statusService.restoreAll(player);
        assertEquals(100.0D, restored.getCurrentHp(), 0.0001D);
        assertEquals(50.0D, restored.getCurrentMp(), 0.0001D);
        assertEquals(30.0D, restored.getCurrentEnergy(), 0.0001D);
        assertEquals(95.0D, notifiedAmount[0], 0.0001D);
        verify(player).setStatusSnapshot(restored);
    }

    /**
     * MP/ENGだけを最大値へ戻し、HP/Shieldを変更せず、明示的な全回復として回復阻害を受けない。
     */
    @Test
    void restoreMpAndEnergyChangesOnlyTheRequestedResources() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000002"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 50.0D,
            StatusType.MAX_ENERGY, 30.0D,
            StatusType.MAX_SHIELD, 40.0D
        ), 5.0D, 2.0D, 3.0D);
        when(player.getStatusSnapshot()).thenReturn(snapshot);

        ConditionService conditionService = mock(ConditionService.class);
        when(conditionService.isHealingBlocked(any(AstEntity.class))).thenReturn(true);
        StatusService statusService = new StatusService();
        statusService.setConditionService(conditionService);

        StatusSnapshot restored = statusService.restoreMpAndEnergy(player);

        assertEquals(5.0D, restored.getCurrentHp(), 0.0001D);
        assertEquals(50.0D, restored.getCurrentMp(), 0.0001D);
        assertEquals(30.0D, restored.getCurrentEnergy(), 0.0001D);
        assertEquals(0.0D, restored.getCurrentShield(), 0.0001D);
        verify(player).setStatusSnapshot(restored);
    }

    /**
     * HP回復通知は上限適用後に実際に増加した量だけを受け取る。
     */
    @Test
    void hpRecoveryListenerReceivesActualClampedAmount() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000003"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 50.0D,
            StatusType.MAX_ENERGY, 30.0D
        ), 95.0D, 2.0D, 3.0D);
        when(player.getStatusSnapshot()).thenReturn(snapshot);

        double[] notifiedAmount = {-1.0D};
        StatusService statusService = new StatusService();
        statusService.setHpRecoveryListener(notification -> notifiedAmount[0] = notification.amount());

        StatusSnapshot updated = statusService.recoverHp(player, 20.0D);

        assertEquals(100.0D, updated.getCurrentHp(), 0.0001D);
        assertEquals(5.0D, notifiedAmount[0], 0.0001D);
    }

    /**
     * 回復コンテキストがないHP自然回復は実回復しても通知しない。
     */
    @Test
    void naturalHpRecoveryDoesNotNotify() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000004"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D
        ), 50.0D, 0.0D, 0.0D);
        when(player.getStatusSnapshot()).thenReturn(snapshot);

        int[] notificationCount = {0};
        StatusService statusService = new StatusService();
        statusService.setHpRecoveryListener(notification -> notificationCount[0]++);

        statusService.recoverHp(player, 10.0D, null);

        assertEquals(0, notificationCount[0]);
    }

    /**
     * HP回復通知は実回復量と回復元プレイヤーと回復手段を保持する。
     */
    @Test
    void hpRecoveryNotificationKeepsHealerAndSource() {
        AstPlayer target = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000005"));
        when(target.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D
        ), 80.0D, 0.0D, 0.0D);
        when(target.getStatusSnapshot()).thenReturn(snapshot);
        AstPlayer healer = mock(AstPlayer.class);
        Player healerBukkitPlayer = mock(Player.class);
        when(healerBukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000006"));
        when(healer.getBukkit()).thenReturn(healerBukkitPlayer);
        when(healer.getStatusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.SUPPORT_POWER, 0.0D
        ), 0.0D, 0.0D, 0.0D));

        HealthRecoveryNotification[] notification = {null};
        StatusService statusService = new StatusService();
        statusService.setHpRecoveryListener(value -> notification[0] = value);

        statusService.recoverHp(
            target,
            10.0D,
            HealthRecoveryContext.by(healer, "ヒールオーラ")
        );

        assertEquals(target, notification[0].target());
        assertEquals(healer, notification[0].healer());
        assertEquals("ヒールオーラ", notification[0].sourceName());
        assertEquals(10.0D, notification[0].amount(), 0.0001D);
    }

    /**
     * 自己回復と自然回復が通る既定overloadは対象本人の支援力をHP/MP/ENGへ適用する。
     */
    @Test
    void selfRecoveryUsesTargetSupportPowerForEveryResource() {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000007"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        StatusSnapshot snapshot = DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 100.0D,
            StatusType.MAX_ENERGY, 100.0D,
            StatusType.SUPPORT_POWER, 25.0D,
            StatusType.HEALING_INCREASE, 20.0D
        ), 10.0D, 10.0D, 10.0D);
        when(player.getStatusSnapshot()).thenReturn(snapshot);

        StatusService statusService = new StatusService();

        assertEquals(25.0D, statusService.recoverHp(player, 10.0D).getCurrentHp(), 0.0001D);
        assertEquals(22.5D, statusService.recoverMp(player, 10.0D).getCurrentMp(), 0.0001D);
        assertEquals(22.5D, statusService.recoverEnergy(player, 10.0D).getCurrentEnergy(), 0.0001D);
    }

    /**
     * 味方回復は対象ではなく回復元プレイヤーの支援力をHP/MP/ENGへ適用する。
     */
    @Test
    void allyRecoveryUsesRecoverySourceSupportPowerForEveryResource() {
        AstPlayer target = mock(AstPlayer.class);
        Player targetBukkitPlayer = mock(Player.class);
        when(targetBukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000008"));
        when(target.getBukkit()).thenReturn(targetBukkitPlayer);
        when(target.getStatusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 100.0D,
            StatusType.MAX_ENERGY, 100.0D,
            StatusType.SUPPORT_POWER, 100.0D,
            StatusType.HEALING_INCREASE, 20.0D
        ), 10.0D, 10.0D, 10.0D));

        AstPlayer healer = mock(AstPlayer.class);
        Player healerBukkitPlayer = mock(Player.class);
        when(healerBukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000009"));
        when(healer.getBukkit()).thenReturn(healerBukkitPlayer);
        when(healer.getStatusSnapshot()).thenReturn(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.SUPPORT_POWER, 50.0D
        ), 0.0D, 0.0D, 0.0D));

        double[] notifiedAmount = {-1.0D};
        StatusService statusService = new StatusService();
        statusService.setHpRecoveryListener(notification -> notifiedAmount[0] = notification.amount());

        StatusSnapshot hp = statusService.recoverHp(
            target,
            10.0D,
            HealthRecoveryContext.by(healer, "ヒールスキル")
        );
        StatusSnapshot mp = statusService.recoverMp(target, 10.0D, healer);
        StatusSnapshot energy = statusService.recoverEnergy(target, 10.0D, healer);

        assertEquals(28.0D, hp.getCurrentHp(), 0.0001D);
        assertEquals(25.0D, mp.getCurrentMp(), 0.0001D);
        assertEquals(25.0D, energy.getCurrentEnergy(), 0.0001D);
        assertEquals(18.0D, notifiedAmount[0], 0.0001D);
    }
}
