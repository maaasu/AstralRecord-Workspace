package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.mob.model.MobBaseStat;
import io.github.maaasu.astralRecord.feature.mob.model.MobCategory;
import io.github.maaasu.astralRecord.feature.mob.model.MobEquipmentConfig;
import io.github.maaasu.astralRecord.feature.mob.model.MobIdleConfig;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobInteractionsConfig;
import io.github.maaasu.astralRecord.feature.mob.model.MobShieldConfig;
import io.github.maaasu.astralRecord.feature.mob.model.MobTemplate;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.support.DesignTestFixtures;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MorgrasSporeRitualTest {
    @Test
    void playersMustCrossTheBoundaryBetweenConsecutiveWaves() {
        assertTrue(MorgrasSporeRitual.safe(0, 0, -4.75));
        assertFalse(MorgrasSporeRitual.safe(0, 0, -4.74));
        assertFalse(MorgrasSporeRitual.safe(1, 0, -4.75));
        assertTrue(MorgrasSporeRitual.safe(1, 3, 0));
        assertFalse(MorgrasSporeRitual.safe(2, 3, 0));
        assertTrue(MorgrasSporeRitual.safe(2, -4, 4));
    }

    @Test
    void lastWaveReleasesTheHealthFloorEvenIfAllParticipantsLeft() {
        MobService mobs = mock(MobService.class);
        MorgrasSporeRitual ritual = new MorgrasSporeRitual(mobs, mock(ParticleDisplayService.class),
            ignored -> List.of(), (mob, player) -> fail("参加者がいないため判定は発生しません"));
        assertEquals(0, ritual.healthFloor(DesignTestFixtures.mobInstance(3200, 0, 0)));
        MobTemplate template = new MobTemplate(1, "morgras", MobCategory.BOSS, "モルグラス", null, 5,
            EntityType.ZOMBIE, true, null, List.of(), List.of(), null, MobEquipmentConfig.EMPTY,
            List.of(new MobBaseStat("MAX_HEALTH", 3200.0D)), MobShieldConfig.EMPTY, MobIdleConfig.defaults(),
            false, MobInteractionsConfig.EMPTY, null, null, null);
        MobInstance boss = new MobInstance(UUID.randomUUID(), template, new Location(null, 0, 64, 0));
        assertEquals(960.0D, ritual.healthFloor(boss));
        assertFalse(ritual.protectedNow(boss));
        boss.currentHealth(960.0D);
        assertTrue(ritual.protectedNow(boss));

        BossBar bar = mock(BossBar.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBossBar("", BarColor.GREEN, BarStyle.SOLID)).thenReturn(bar);
            // 被弾イベントは周期の間にも発生する。次の5tick更新を待たずに両方の攻撃経路を止める。
            ritual.tick(boss, 2);
            assertTrue(boss.scriptedAction());
            verify(mobs).setDamageImmune(boss, true);
            for (int tick = 5; tick < 185; tick += 5) ritual.tick(boss, tick);
            verify(mobs, never()).setDamageImmune(boss, false);
            ritual.tick(boss, 185);
            verify(mobs).setDamageImmune(boss, false);
            assertFalse(boss.scriptedAction());
            verify(bar).removeAll();
            assertEquals(0, ritual.healthFloor(boss));
            boss.currentHealth(1.0D);
            ritual.tick(boss, 190);
            assertFalse(ritual.protectedNow(boss));
            verify(mobs, times(1)).setDamageImmune(boss, true);
        }
    }
}
