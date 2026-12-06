package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import org.junit.Test;

public class SeleneaPackManifestTest {
    @Test public void onlyExactManagedArchiveAndStringVersionEnableSelenea() {
        var info=new JsonObject();
        info.addProperty("sha1","fixture-a");
        assertFalse(ServerResourcePack.features("fixture-a",info).seleneaPresentation());
        info.addProperty("seleneaPresentation",1);
        assertFalse(ServerResourcePack.features("fixture-a",info).seleneaPresentation());
        info.addProperty("seleneaPresentation","1");
        assertFalse(ServerResourcePack.features("fixture-b",info).seleneaPresentation());
        assertTrue(ServerResourcePack.features("fixture-a",info).seleneaPresentation());
    }
}
