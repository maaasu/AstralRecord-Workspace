package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class ActivityTransportFixture {
    private ActivityTransportFixture() {}

    public static AstralApi connect(Path root, StorageTransportFixture storage, List<JsonObject> batches)
            throws IOException {
        return storage.connect(root, request -> {
            if (request.uri().getPath().endsWith("/history/activity/batch")) {
                batches.add(CharacterRuntimeFixtureTest.body(request));
                return new AstralApi.Reply(200, "{}");
            }
            return storage.send(request);
        });
    }
}
