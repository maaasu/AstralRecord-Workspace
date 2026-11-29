package io.github.maaasu.astralrecordgeyser;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static io.github.maaasu.astralrecordgeyser.RequiredPackAdmission.ALLOWED;
import static io.github.maaasu.astralrecordgeyser.RequiredPackAdmission.FORCE_DISABLED;
import static io.github.maaasu.astralrecordgeyser.RequiredPackAdmission.INCOMPATIBLE;
import static io.github.maaasu.astralrecordgeyser.RequiredPackAdmission.UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequiredPackAdmissionTest {
    @Test
    void requiresAnExactPackWithTheBundledHudRevision() throws IOException {
        String revision = RequiredPackAdmission.readHudRevision();
        assertTrue(revision.matches("[0-9a-f]{64}"));
        assertEquals(ALLOWED, RequiredPackAdmission.check(true, true, revision, revision));
        assertEquals(FORCE_DISABLED, RequiredPackAdmission.check(false, true, revision, revision));
        assertEquals(UNAVAILABLE, RequiredPackAdmission.check(true, false, revision, revision));
        assertEquals(UNAVAILABLE, RequiredPackAdmission.check(true, true, null, revision));
        assertEquals(INCOMPATIBLE, RequiredPackAdmission.check(true, true, revision, null));
        assertEquals(INCOMPATIBLE, RequiredPackAdmission.check(true, true, revision, "0".repeat(64)));
    }

    @Test
    void handlesOnlyGeysersSharedResourcePackFailureReason() {
        assertNotNull(RequiredPackAdmission.packFailureMessage("disconnectionScreen.resourcePack"));
        assertNull(RequiredPackAdmission.packFailureMessage("disconnectionScreen.disconnected"));
        assertNull(RequiredPackAdmission.packFailureMessage(null));
    }
}
