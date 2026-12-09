package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

final class SaveSessionStatus {
    private final Path file;
    private final Supplier<Instant> liveUntil;

    SaveSessionStatus(Path serverRoot, Supplier<Instant> liveUntil) {
        file = serverRoot.resolve(".minestom-save-session.json");
        this.liveUntil = liveUntil;
    }

    void write(UUID boot, String state) {
        var data = new JsonObject();
        data.addProperty("pid", ProcessHandle.current().pid());
        data.addProperty("serverSessionId", boot.toString());
        data.addProperty("state", state);
        data.addProperty("updatedAtUtc", Instant.now().toString());
        // LIVE は保存権限の失効予定時刻まで有効。期限がなければ読む側は LIVE と扱わない。
        Instant expires = "LIVE".equals(state) ? liveUntil.get() : null;
        data.addProperty("expiresAtUtc", expires == null ? null : expires.toString());
        try {
            Path temp = Files.createTempFile(file.getParent(), ".minestom-save-session-", ".tmp");
            try {
                Files.writeString(temp, data.toString());
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException | SecurityException failure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"Dev2の保存セッション状態を書き込めませんでした。");
        }
    }
}
