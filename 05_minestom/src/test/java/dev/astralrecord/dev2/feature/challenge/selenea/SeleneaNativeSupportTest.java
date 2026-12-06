package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import org.junit.Test;

public class SeleneaNativeSupportTest {
    @Test public void nativePagesHealTheirOwnBossAndRetireToNoncombatRemnants() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var arena=process.instance().createInstanceContainer();
            var at=new Pos(8.5,64,8.5);
            arena.loadChunk(at).join();
            for(var role:SeleneaSupportWaves.Role.values()) {
                arena.loadChunk(role.anchor(at.asVec(),77,3)).join();
                arena.loadChunk(role.anchor(at.asVec(),26,0)).join();
            }
            var boss=CombatMob.challenge(master("selenea_eclipse_witch"),30,at,
                    p->true,p->CombatDefense.NONE,null,1,1,0,0);
            boss.setInstance(arena,at).join();
            boss.setHealth(boss.getHealth()*.40f);
            var support=new SeleneaNativeSupport(arena,at.asVec(),boss,SeleneaNativeSupportTest::master,
                    p->true,p->CombatDefense.NONE);
            var opening=support.tick(0);
            assertEquals(1,opening.waves());
            assertEquals(4,opening.alive());
            assertEquals(new SeleneaSupportOrbs.Traits(3,2),opening.traits());
            assertTrue(support.living().values().stream().allMatch(Entity::isAutoViewable));
            double before=boss.currentHealth();
            support.tick(60);
            var heal=support.tick(100);
            assertEquals(1,heal.heals().size());
            assertEquals(boss.getUuid(),heal.heals().getFirst().target());
            assertEquals(boss.maximumHealth()*.03,boss.currentHealth()-before,.01);
            var originals=support.living();
            assertEquals(4,support.tick(3600).blasts().size());
            assertEquals(4,support.remnants().size());
            assertTrue(originals.values().stream().allMatch(Entity::isRemoved));
            assertTrue(support.tick(3601).blasts().isEmpty());
            var remnant=support.remnants();
            support.close();
            assertTrue(remnant.values().stream().allMatch(Entity::isRemoved));
            assertFalse(boss.isRemoved());
            boss.remove();
        } finally {process.stop();}
    }

    private static JsonObject master(String id) {
        var data=JsonParser.parseString("""
                {"category":"BOSS","entityType":"WITCH","name":"Support",
                 "baseStats":[{"status":"MAX_HEALTH","value":1200},{"status":"ATTACK","value":10}]}
                """).getAsJsonObject();
        data.addProperty("id",id);
        return data;
    }
}
