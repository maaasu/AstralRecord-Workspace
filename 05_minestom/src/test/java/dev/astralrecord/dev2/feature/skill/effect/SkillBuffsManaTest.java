package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import org.junit.Test;

public class SkillBuffsManaTest {
    @Test public void ordinaryIntAffectsManaBeforeFinalScalarsAndExpiresWithoutChangingTheBase() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var target = new LivingEntity(EntityType.ZOMBIE);
        try {
            world.loadChunk(0, 0).join();
            target.setInstance(world, new Pos(1, 64, 1)).join();
            var base = Map.of("INTELLIGENCE", 20d, "MAX_MANA", 100d, "MP_REGEN", 2d, "MAX_ENERGY", 150d);
            assertTrue(SkillBuffs.apply(target, "fixture_int", 20, List.of(
                    new SkillBuffs.Modifier("INTELLIGENCE", SkillBuffs.Operation.FLAT, 10)), false));
            var intelligence = SkillBuffs.values(target, base);
            assertEquals(30, intelligence.get("INTELLIGENCE"), 0);
            assertEquals(110, intelligence.get("MAX_MANA"), 0);
            assertEquals(3, intelligence.get("MP_REGEN"), 0);
            assertEquals(150, intelligence.get("MAX_ENERGY"), 0);
            assertFalse(SkillBuffs.values(target, Map.of("INTELLIGENCE", 20d)).containsKey("MAX_MANA"));

            assertTrue(SkillBuffs.apply(target, "fixture_final", 20, List.of(
                    new SkillBuffs.Modifier("INTELLIGENCE", SkillBuffs.Operation.FINAL_SCALAR, .5),
                    new SkillBuffs.Modifier("MAX_MANA", SkillBuffs.Operation.FLAT, 5),
                    new SkillBuffs.Modifier("MAX_MANA", SkillBuffs.Operation.FINAL_SCALAR, 1)), false));
            var combined = SkillBuffs.values(target, base);
            assertEquals(45, combined.get("INTELLIGENCE"), 0);
            assertEquals(230, combined.get("MAX_MANA"), 0);
            assertEquals(3, combined.get("MP_REGEN"), 0);
            assertTrue(SkillBuffs.remove(target, "fixture_int"));
            assertTrue(SkillBuffs.remove(target, "fixture_final"));
            assertEquals(base, SkillBuffs.values(target, base));
        } finally {
            target.remove();
            manager.unregisterInstance(world);
        }
    }
}
