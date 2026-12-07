package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import com.google.gson.JsonParser;
import org.junit.Test;

public class MorgrasSlamBindingTest {
    @Test public void respectsSlamMasterBindingWithoutExpandingItsFixedHitArea() {
        var master = master("{\"id\":\"mob_skeleton_bow_shot\"},{\"id\":\"mob_moss_zombie_moss_slam\",\"activationRange\":14,\"cooldownTicks\":135}");
        var binding = MorgrasSlamBinding.from(master);
        assertEquals(14, binding.activationRange(), .0001);
        assertEquals(135, binding.cooldownTicks());
        assertEquals(3.5, MorgrasSlamGeometry.RADIUS, .0001);
    }

    @Test public void invalidBindingsDoNotActivateTheMove() {
        assertNull(MorgrasSlamBinding.from(master("{\"id\":\"other\"}")));
        assertNull(MorgrasSlamBinding.from(master("{\"id\":\"mob_moss_zombie_moss_slam\",\"params\":{\"damageRatio\":9}}")));
        assertNull(MorgrasSlamBinding.from(master("{\"id\":\"mob_moss_zombie_moss_slam\",\"castTimeTicks\":1}")));
        assertNull(MorgrasSlamBinding.from(master("{\"id\":\"mob_moss_zombie_moss_slam\",\"cooldownTicks\":12.5}")));
    }

    private static com.google.gson.JsonObject master(String entries) {
        return JsonParser.parseString("{\"ai\":{\"combat\":{\"skills\":[" + entries + "]}}}").getAsJsonObject();
    }
}
