package dev.astralrecord.dev2.feature.trainingdummy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class TrainingDummyTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void retainsPaperPlacementsAndMeasuresNonLethalHits() throws IOException {
        Path file = temp.getRoot().toPath().resolve("training-dummies.yml");
        Files.writeString(file, """
                version: 1
                dummies:
                - id: field
                  world: starlit_nox
                  x: 2.5
                  y: 63
                  z: -3.5
                  yaw: 80
                  maxHealth: 2147483647
                  defense: 12
                  magicDefense: 4
                  shieldEnabled: true
                  shieldMax: 10
                  recoveryIntervalTicks: 40
                - world: starlit_nox
                - id: no_world
                """);
        var store = new TrainingDummyStore(file);
        var definitions = store.load();
        assertEquals(1, definitions.size());
        store.save(definitions.values());
        assertEquals(definitions, store.load());

        MinecraftServer.init();
        var definition = definitions.get("field");
        var target = new DummyTarget(definition, Component.text("標的"));
        assertEquals(12d, target.defense().general(), 0d);
        assertEquals(4d, target.defense().magic(), 0d);
        assertTrue(target.defense().damageMultiplier(16d, NormalAttack.Kind.MAGIC, 0d, 0d)
                < target.defense().damageMultiplier(16d, NormalAttack.Kind.MELEE, 0d, 0d));
        assertEquals(8f, target.hit(8), 0f);
        assertEquals(TrainingDummyStore.MAX_HEALTH, target.actualHealth(), 0d);
        assertEquals(7f, target.hit(7), 0f);
        assertEquals(TrainingDummyStore.MAX_HEALTH - 5, target.actualHealth(), 0d);
        target.hit(Double.MAX_VALUE);
        assertEquals(1d, target.actualHealth(), 0d);
        assertFalse(target.isDead());
    }
}
