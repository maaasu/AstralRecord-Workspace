package io.github.maaasu.astralRecord.feature.status.service;

import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.buff.model.BuffType;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class StatusRegenTaskTest {

    /**
     * HP/MP/ENG自然回復は対象本人のSUPPORT_POWERを共通回復処理で適用する。
     */
    @Test
    void naturalRecoveryUsesPlayerSupportPowerForEveryResource() {
        RegenFixture fixture = fixture(10.0D);
        new StatusRegenTask(new StatusService(), ignored -> {}).applyRegen(fixture.player());

        assertResources(fixture, 13.0D, 12.5D, 12.5D);
    }

    /**
     * 通常・魂の焚き火を重複適用せず、消火と三次元の範囲外への移動をその周期で反映する。
     */
    @Test
    void litCampfireBoostsHpAndEnergyOnceWithinSixBlocks() {
        RegenFixture fixture = fixture(10.0D);
        Chunk chunk = mock(Chunk.class);
        Block campfire = campfire(Material.CAMPFIRE, 8);
        Block soulCampfire = campfire(Material.SOUL_CAMPFIRE, 9);
        BlockState state = mock(BlockState.class);
        when(fixture.world().isChunkLoaded(1, 0)).thenReturn(true);
        when(fixture.world().getChunkAt(1, 0, false)).thenReturn(chunk);
        when(chunk.getTileEntities(any(), eq(false))).thenAnswer(invocation -> {
            Predicate<Block> filter = invocation.getArgument(0);
            return Stream.of(campfire, soulCampfire).filter(filter).map(block -> state).toList();
        });
        List<Player> effectRecipients = new ArrayList<>();
        StatusRegenTask task = new StatusRegenTask(new StatusService(), effectRecipients::add);

        task.applyRegen(fixture.player());
        assertResources(fixture, 25.0D, 12.5D, 22.5D);

        fixture.feet().setX(11.5D);
        task.applyRegen(fixture.player());
        assertResources(fixture, 40.0D, 15.0D, 35.0D);

        when(((Campfire) campfire.getBlockData()).isLit()).thenReturn(false);
        task.applyRegen(fixture.player());
        assertResources(fixture, 55.0D, 17.5D, 47.5D);

        when(((Campfire) soulCampfire.getBlockData()).isLit()).thenReturn(false);
        task.applyRegen(fixture.player());
        assertResources(fixture, 58.0D, 20.0D, 50.0D);

        when(((Campfire) campfire.getBlockData()).isLit()).thenReturn(true);
        fixture.feet().setX(10.5D);
        fixture.feet().setY(70.6D);
        task.applyRegen(fixture.player());
        assertResources(fixture, 61.0D, 22.5D, 52.5D);

        assertEquals(List.of(fixture.bukkitPlayer(), fixture.bukkitPlayer(), fixture.bukkitPlayer()), effectRecipients);
        verify(fixture.world(), times(5)).isChunkLoaded(0, 0);
        verify(fixture.world(), times(5)).isChunkLoaded(1, 0);
        verify(fixture.world(), times(5)).getChunkAt(1, 0, false);
        verifyNoMoreInteractions(fixture.world());
    }

    /**
     * 焚き火は加算バフと不死鳥の半減を反映したHP自然回復を、上限適用前に5倍にする。
     */
    @Test
    void campfireMultipliesHpRecoveryIncludingAdditiveBuff() {
        RegenFixture fixture = fixture(10.0D);
        StatusSnapshot initial = fixture.state().get();
        BuffType buffType = new BuffType("archer_heal_arrow_alpha", "BUFF", "追撃回復", 20, false, false, null, List.of());
        LocalDateTime now = LocalDateTime.now();
        ActiveBuff buff = new ActiveBuff(buffType, now, now.plusDays(1));
        when(fixture.player().getActiveBuffs()).thenReturn(new ArrayList<>(List.of(buff)));

        StatusService statusService = new StatusService();
        // 最大HP比例の加算で上限に達しないよう、不死鳥の回復半減も有効にする。
        statusService.setPhoenixPresentPredicate(ignored -> true);
        StatusRegenTask task = new StatusRegenTask(statusService, ignored -> {});
        task.applyRegen(fixture.player());
        double regularRecovery = fixture.state().get().getCurrentHp() - initial.getCurrentHp();

        fixture.state().set(initial);
        Chunk chunk = mock(Chunk.class);
        BlockState state = mock(BlockState.class);
        when(fixture.world().isChunkLoaded(1, 0)).thenReturn(true);
        when(fixture.world().getChunkAt(1, 0, false)).thenReturn(chunk);
        when(chunk.getTileEntities(any(), eq(false))).thenReturn(List.of(state));
        task.applyRegen(fixture.player());
        double campfireRecovery = fixture.state().get().getCurrentHp() - initial.getCurrentHp();

        assertEquals(13.5D, regularRecovery, 0.0001D);
        assertEquals(regularRecovery * 5.0D, campfireRecovery, 0.0001D);
    }

    /**
     * 上限直前の回復を上限で止め、HPとエネルギーが満タンなら焚き火を探さない。
     */
    @Test
    void campfireRecoveryCapsResourcesAndSkipsSearchWhenFull() {
        RegenFixture fixture = fixture(99.0D);
        Chunk chunk = mock(Chunk.class);
        when(fixture.world().isChunkLoaded(0, 0)).thenReturn(true);
        when(fixture.world().getChunkAt(0, 0, false)).thenReturn(chunk);
        BlockState state = mock(BlockState.class);
        when(chunk.getTileEntities(any(), eq(false))).thenReturn(List.of(state));
        List<Player> effectRecipients = new ArrayList<>();
        StatusRegenTask task = new StatusRegenTask(new StatusService(), effectRecipients::add);

        task.applyRegen(fixture.player());
        task.applyRegen(fixture.player());

        assertResources(fixture, 100.0D, 15.0D, 100.0D);
        assertEquals(List.of(fixture.bukkitPlayer()), effectRecipients);
        verify(fixture.bukkitPlayer()).getLocation();
    }

    /**
     * 回復禁止中はHPとエネルギーが不足していても焚き火を探さない。
     */
    @Test
    void healingBlockSkipsCampfireSearch() {
        RegenFixture fixture = fixture(10.0D);
        ConditionService conditionService = mock(ConditionService.class);
        when(conditionService.isHealingBlocked(any())).thenReturn(true);
        StatusService statusService = new StatusService();
        statusService.setConditionService(conditionService);

        new StatusRegenTask(statusService, ignored -> {}).applyRegen(fixture.player());

        verify(fixture.bukkitPlayer(), never()).getLocation();
    }

    /**
     * 指定された初期HPとエネルギーの回復対象を作ります。
     *
     * @param hpAndEnergy 初期HPとエネルギー
     * @return プレイヤー、座標、ステータスのテストデータ
     */
    private static RegenFixture fixture(double hpAndEnergy) {
        AstPlayer player = mock(AstPlayer.class);
        Player bukkitPlayer = mock(Player.class);
        when(bukkitPlayer.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000010"));
        when(player.getBukkit()).thenReturn(bukkitPlayer);
        AtomicReference<StatusSnapshot> state = new AtomicReference<>(DesignTestFixtures.statusSnapshot(Map.of(
            StatusType.MAX_HEALTH, 100.0D,
            StatusType.MAX_MANA, 100.0D,
            StatusType.MAX_ENERGY, 100.0D,
            StatusType.HP_REGEN, 10.0D,
            StatusType.MP_REGEN, 10.0D,
            StatusType.ENERGY_REGEN, 10.0D,
            StatusType.SUPPORT_POWER, 25.0D,
            StatusType.HEALING_INCREASE, 20.0D
        ), hpAndEnergy, 10.0D, hpAndEnergy));
        when(player.getStatusSnapshot()).thenAnswer(ignored -> state.get());
        doAnswer(invocation -> {
            state.set(invocation.getArgument(0));
            return null;
        }).when(player).setStatusSnapshot(any(StatusSnapshot.class));

        World world = mock(World.class);
        Location feet = new Location(world, 10.5D, 70.5D, 8.5D);
        when(bukkitPlayer.getLocation()).thenReturn(feet);
        return new RegenFixture(player, bukkitPlayer, world, feet, state);
    }

    /**
     * 隣接チャンクに点火中の焚き火を用意します。
     *
     * @param type 焚き火の種類
     * @param z 焚き火のZ座標
     * @return モックの焚き火ブロック
     */
    private static Block campfire(Material type, int z) {
        Block block = mock(Block.class);
        Campfire data = mock(Campfire.class);
        when(data.getMaterial()).thenReturn(type);
        when(data.isLit()).thenReturn(true);
        when(block.getBlockData()).thenReturn(data);
        when(block.getX()).thenReturn(16);
        when(block.getY()).thenReturn(70);
        when(block.getZ()).thenReturn(z);
        return block;
    }

    /**
     * 回復後の各リソースを検証します。
     *
     * @param fixture 対象プレイヤーとステータス
     * @param hp 現在HPの期待値
     * @param mp 現在MPの期待値
     * @param energy 現在エネルギーの期待値
     */
    private static void assertResources(RegenFixture fixture, double hp, double mp, double energy) {
        assertEquals(hp, fixture.state().get().getCurrentHp(), 0.0001D);
        assertEquals(mp, fixture.state().get().getCurrentMp(), 0.0001D);
        assertEquals(energy, fixture.state().get().getCurrentEnergy(), 0.0001D);
    }

    private record RegenFixture(
        AstPlayer player,
        Player bukkitPlayer,
        World world,
        Location feet,
        AtomicReference<StatusSnapshot> state
    ) {}
}
