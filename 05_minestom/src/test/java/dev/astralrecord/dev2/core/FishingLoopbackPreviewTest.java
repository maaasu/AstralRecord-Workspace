package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class FishingLoopbackPreviewTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void defaultOffAndWildcardBindCannotActivateThePreview() throws Exception {
        var api = new StorageTransportFixture().connect(temporary.getRoot().toPath());
        assertFalse(FishingLoopbackPreview.allowed(false, api, "127.0.0.1"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "0.0.0.0"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "::"));
        assertFalse(FishingLoopbackPreview.allowed(true, api, "localhost"));
        assertFalse(FishingLoopbackPreview.allowed(true, null, "127.0.0.1"));
        assertTrue(FishingLoopbackPreview.allowed(true, api, "127.0.0.1"));
        assertTrue(FishingLoopbackPreview.allowed(true, api, "::1"));
    }
}
