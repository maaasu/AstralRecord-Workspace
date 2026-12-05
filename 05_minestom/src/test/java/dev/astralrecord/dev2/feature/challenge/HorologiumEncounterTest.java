package dev.astralrecord.dev2.feature.challenge;

import java.util.List;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

import static org.junit.Assert.*;

public class HorologiumEncounterTest {
    @Test public void twelveMarksMatchGeneratedFloorIncludingCellCorners() throws Exception {
        try (var f = new BossChallengeFixture()) {
            var center = new Pos(.5, 64, .5);
            assertEquals(12, HorologiumGearMarks.ALL.size());
            assertEquals(List.of(0, 90, 180, 270, 0, 45, 90, 135, 180, 225, 270, 315),
                    HorologiumGearMarks.ALL.stream().map(HorologiumGearMarks::bearing).toList());
            for (var mark : HorologiumGearMarks.ALL) {
                double angle = Math.toRadians(mark.bearing());
                int radius = mark.inner() ? 8 : 16;
                assertEquals(radius * Math.sin(angle), mark.x(), 1e-12);
                assertEquals(-radius * Math.cos(angle), mark.z(), 1e-12);
                var at = center.add(mark.x(), 0, mark.z());
                assertSame(mark, HorologiumGearMarks.nearest(at, center));
                for (int x = at.blockX() - 3; x <= at.blockX() + 3; x++) {
                    for (int z = at.blockZ() - 3; z <= at.blockZ() + 3; z++) {
                        var point = new Pos(x + .999, 64, z + .001);
                        f.run.instance().loadChunk(point).join();
                        Block block = f.run.instance().getBlock(x, 63, z);
                        // 水平の軸線自体も銅ブロック。縁の両端は印の外でも同色になる。
                        boolean axialCopper = Math.abs(z) <= 1 && Math.abs(x) <= 17 && Math.abs(x) > 1;
                        boolean painted = mark.containsPaintedFloor(point, center);
                        if (painted) assertTrue(block == Block.SEA_LANTERN || block == Block.WAXED_COPPER_BLOCK);
                        if (!axialCopper && x * x + z * z < 324)
                            assertEquals(painted, block == Block.SEA_LANTERN || block == Block.WAXED_COPPER_BLOCK);
                        assertEquals(Math.pow(x - mark.x(), 2) + Math.pow(z - mark.z(), 2) <= 2.25, painted);
                    }
                }
            }
        }
    }

    @Test public void castLocksGearHitsWithFallbackPowerAndBoostsOnlyDuringRecovery() throws Exception {
        try (var f = new BossChallengeFixture()) {
            f.await(() -> !f.bars().isEmpty());
            assertEquals(BossBar.Overlay.NOTCHED_10, f.bars().iterator().next().overlay());
            assertTrue(display(f));
            assertNull(f.boss.getTarget());
            assertEquals(20, f.player.getHealth(), 0);
            f.await(() -> !display(f));
            // 同じ針の上を4m移動。衝突を受けるが足跡反響を避け、歯車誘導に成功。
            f.player.teleport(new Pos(.5, 64, -11.5)).join();
            f.await(() -> f.player.getHealth() < 20);
            assertEquals(15f, f.player.getHealth(), .01);
            f.await(() -> f.bars().stream().anyMatch(b -> b.color() == BossBar.Color.GREEN));
            assertEquals(15f, f.player.getHealth(), .01);
            float before = f.boss.currentHealth();
            assertTrue(f.boss.damage(Damage.fromPlayer(f.player, 1000)));
            assertEquals(1350, before - f.boss.currentHealth(), .05);
            f.await(() -> f.bars().stream().anyMatch(b -> b.color() == BossBar.Color.YELLOW));
            before = f.boss.currentHealth();
            assertTrue(f.boss.damage(Damage.fromPlayer(f.player, 1000)));
            assertEquals(1000, before - f.boss.currentHealth(), .05);
            f.boss.kill();
            assertTrue(f.bars().isEmpty());
            assertFalse(display(f));
        }
    }

    @Test public void arenaMembershipControlsDamageAndViewers() throws Exception {
        try (var f = new BossChallengeFixture()) {
            f.await(() -> !f.bars().isEmpty());
            var outsider = f.player("Viewer");
            outsider.setInstance(f.run.instance(), f.player.getPosition()).join();
            assertFalse(f.boss.damage(Damage.fromPlayer(outsider, 100)));
            outsider.remove();
            f.player.setGameMode(GameMode.CREATIVE);
            assertFalse(f.boss.damage(Damage.fromPlayer(f.player, 100)));
            f.await(() -> f.bars().isEmpty() && !display(f));
            f.player.setGameMode(GameMode.ADVENTURE);
            f.player.teleport(new Pos(25, 64, .5)).join();
            assertFalse(f.boss.damage(Damage.fromPlayer(f.player, 100)));
            f.player.teleport(new Pos(1, 64, 1)).join();
            f.current = false;
            assertFalse(f.boss.damage(Damage.fromPlayer(f.player, 100)));
            f.current = true;
            assertTrue(f.boss.damage(Damage.fromPlayer(f.player, 100)));
        }
    }

    @Test public void presentationFailureWarnsOnceAndMechanicFailureClosesRun() throws Exception {
        try (var f = new BossChallengeFixture()) {
            f.failBar = true;
            f.await(() -> f.messages.stream().anyMatch(c -> PlainTextComponentSerializer.plainText()
                    .serialize(c).equals("horologium_effect_warning")));
            f.failBar = false;
            f.await(() -> f.player.getHealth() < 20);
            assertTrue(f.bars().isEmpty());
            assertEquals(1, f.messages.stream().filter(c -> PlainTextComponentSerializer.plainText()
                    .serialize(c).equals("horologium_effect_warning")).count());
            f.failParticipants = true;
            f.await(() -> f.run.state() == ChallengeRuns.State.CLOSED);
            assertEquals(ChallengeRuns.Outcome.FAILED, f.outcome);
            assertTrue(f.boss.isRemoved());
        }
    }

    @Test public void replayNeverHitsTwiceAndReturningMemberIsProtectedForThisWave() throws Exception {
        try (var f = new BossChallengeFixture(true)) {
            f.boss.damage(Damage.fromPlayer(f.player, 70000));
            f.await(() -> announced(f, "horologium_rotate_phase"));
            f.await(() -> announced(f, "horologium_rewind_warning"));
            f.player.setHealth(20);
            f.ally.setHealth(20);
            var center = new Pos(.5, 64, .5);
            f.player.teleport(center).join();
            f.ally.teleport(new Pos(26, 64, .5)).join();
            long away = f.boss.getAliveTicks();
            f.await(() -> f.boss.getAliveTicks() > away + 5);
            f.ally.teleport(center).join();
            f.await(() -> announced(f, "horologium_wave_protection"));
            f.await(() -> announced(f, "horologium_replay_warning"));
            assertEquals(15, f.player.getHealth(), .01);
            f.await(() -> announced(f, "horologium_replayed"));
            assertEquals(15, f.player.getHealth(), .01);
            f.await(() -> f.bars().stream().anyMatch(b -> b.color() == BossBar.Color.GREEN));
            assertEquals(8.5, f.player.getHealth(), .01);
            assertEquals(20, f.ally.getHealth(), .01);
            f.runs.stop(f.run);
            assertTrue(f.bars().isEmpty());
        }
    }

    private static boolean announced(BossChallengeFixture f, String key) {
        return f.messages.stream().anyMatch(c -> PlainTextComponentSerializer.plainText().serialize(c).equals(key));
    }

    private static boolean display(BossChallengeFixture f) {
        return f.run.instance().getEntities().stream().anyMatch(entity -> entity.getEntityType() == EntityType.BLOCK_DISPLAY);
    }
}
