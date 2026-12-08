package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.attribute.Attribute;
import org.junit.Test;

public class SkillBindingReleaseTest {
    @Test public void releasingBindOnlyKeepsIndependentSlowAndIsIdempotent() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var target = new EntityCreature(EntityType.PARROT);
        var origin = new Pos(8, 70, 8);
        try {
            world.loadChunk(origin).join();
            target.setInstance(world, origin).join();
            target.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.2);
            SkillConditions.slow(target, 50, 100);
            assertEquals(.1, target.getAttributeValue(Attribute.MOVEMENT_SPEED), .0001);
            assertTrue(SkillConditions.bind(target, 300));
            assertTrue(SkillConditions.movementBlocked(target));
            assertEquals(0, target.getAttributeValue(Attribute.MOVEMENT_SPEED), .0001);
            assertTrue(SkillConditions.releaseBinding(target));
            assertFalse(SkillConditions.bound(target));
            assertFalse(SkillConditions.movementBlocked(target));
            assertEquals(.1, target.getAttributeValue(Attribute.MOVEMENT_SPEED), .0001);
            assertFalse(SkillConditions.releaseBinding(target));
        } finally {
            SkillConditions.clear(target);
            target.remove();
            manager.unregisterInstance(world);
        }
    }
}
