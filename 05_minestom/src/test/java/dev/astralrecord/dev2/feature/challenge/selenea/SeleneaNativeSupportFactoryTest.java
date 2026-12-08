package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import org.junit.Test;

public class SeleneaNativeSupportFactoryTest {
    @Test public void supportHealthUsesBossRelativeScaleAndRemnantsCannotBeDamaged() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var anchor=new Pos(7.5,66,7.5);
            room.loadChunk(anchor).join();
            var staged=CombatMob.seleneaSupport(master("selenea_ward_page"),30,anchor,
                    p->true,p->CombatDefense.NONE,48_000,false);
            staged.setInstance(room,anchor).join();
            assertEquals(48_000,staged.maximumHealth(),.01);
            assertEquals(48_000,staged.currentHealth(),.01);
            assertFalse(staged.isAutoViewable());
            assertTrue(staged.hasNoGravity());
            staged.setHealth(staged.getHealth()/2);
            assertEquals(1440,staged.restoreCombatHealth(1440),.02);
            assertEquals(25_440,staged.currentHealth(),.02);
            assertEquals(22_560,staged.restoreCombatHealth(40_000),.02);
            staged.teleport(anchor.add(1,0,0)).join();
            staged.setVelocity(new Vec(1,0,0));
            staged.update(50);
            assertEquals(anchor,staged.getPosition());
            assertEquals(Vec.ZERO,staged.getVelocity());
            var remnant=CombatMob.seleneaSupport(master("selenea_mercy_page"),30,anchor,
                    p->true,p->CombatDefense.NONE,48_000,true);
            remnant.setInstance(room,anchor).join();
            assertEquals(.6,remnant.getAttributeValue(Attribute.SCALE),.001);
            assertEquals(staged.getBoundingBox().width()*.6,remnant.getBoundingBox().width(),.0001);
            assertFalse(remnant.damage(Damage.fromEntity(staged,400)));
            assertEquals(48_000,remnant.currentHealth(),.01);
            staged.remove();
            remnant.remove();
        } finally {process.stop();}
    }

    @Test public void sharedChallengeMasterScaleAlsoAdjustsServerGeometry() {
        var process=MinecraftServer.updateProcess();
        try {
            var anchor=new Pos(1,64,1);
            var regular=master("morgras");
            var variant=master("morgras");
            var visual=new JsonObject(); visual.addProperty("scale",1.8); variant.add("variant",visual);
            var normal=CombatMob.challenge(regular,30,anchor,p->true,p->CombatDefense.NONE,null,1,1,0,0);
            var larger=CombatMob.challenge(variant,30,anchor,p->true,p->CombatDefense.NONE,null,1,1,0,0);
            assertEquals(1.8,larger.getAttributeValue(Attribute.SCALE),.00001);
            assertEquals(normal.getBoundingBox().width()*1.8,larger.getBoundingBox().width(),.00001);
        } finally {process.stop();}
    }

    @Test public void factoryRejectsUnrelatedMasterAndInvalidScaling() {
        var at=new Pos(1,64,1);
        assertThrows(IllegalArgumentException.class,()->CombatMob.seleneaSupport(master("morgras"),30,at,
                p->true,p->CombatDefense.NONE,100,false));
        assertThrows(IllegalArgumentException.class,()->CombatMob.seleneaSupport(master("selenea_lunar_page"),30,at,
                p->true,p->CombatDefense.NONE,Double.NaN,false));
    }

    private static JsonObject master(String id) {
        var data=JsonParser.parseString("""
                {"category":"BOSS","entityType":"WITCH","name":"Page",
                 "baseStats":[{"status":"MAX_HEALTH","value":8000},{"status":"ATTACK","value":10}]}
                """).getAsJsonObject();
        data.addProperty("id",id);
        return data;
    }
}
