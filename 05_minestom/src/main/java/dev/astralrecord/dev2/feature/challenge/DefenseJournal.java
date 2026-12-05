package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;

final class DefenseJournal {
    record Delivery(UUID runId, String action, JsonObject body) {
        Delivery {
            if (!action.equals("report") && !action.equals("rewards")) throw new IllegalArgumentException("不正な防衛戦操作");
            body = body.deepCopy();
        }
    }

    private final Path path;
    private final String serverId;
    private final List<Delivery> pending = new ArrayList<>();
    private Delivery interrupted;

    DefenseJournal(Path path, String serverId) throws IOException {
        this.path = path;
        this.serverId = serverId;
        if (!Files.exists(path)) return;
        try {
            var stored = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            requireV1(stored);
            if (!serverId.equals(text(stored, "serverId"))) throw new IOException("防衛戦保存先のサーバーIDが異なります");
            for (var element : stored.getAsJsonArray("outbox")) pending.add(decode(element.getAsJsonObject()));
            if (value(stored, "interrupted") != null) {
                pending.add(decode(object(stored, "interrupted")));
                save(pending, null);
            }
        } catch (RuntimeException invalid) {
            throw new IOException("防衛戦の保存状態が不正です", invalid);
        }
    }

    List<Delivery> batch() {
        return List.copyOf(pending.subList(0, Math.min(16, pending.size())));
    }

    boolean pendingHeartbeat(UUID runId) {
        return pending.stream().anyMatch(delivery -> delivery.runId().equals(runId)
                && delivery.action().equals("report") && value(delivery.body(), "event") != null
                && "HEARTBEAT".equals(text(delivery.body(), "event")));
    }

    void update(List<Delivery> added, Delivery interrupted) throws IOException {
        List<Delivery> next = new ArrayList<>(pending);
        next.addAll(added);
        save(next, interrupted);
        pending.addAll(added);
        this.interrupted = interrupted;
    }

    void acknowledge(List<Delivery> delivered) throws IOException {
        if (delivered.isEmpty()) return;
        List<Delivery> next = new ArrayList<>(pending);
        next.removeAll(delivered);
        save(next, interrupted);
        pending.removeAll(delivered);
    }

    private static Delivery decode(JsonObject encoded) {
        var body = object(encoded, "body");
        UUID.fromString(text(body, "operationId"));
        UUID.fromString(text(body, "instanceId"));
        return new Delivery(UUID.fromString(text(encoded, "runId")), text(encoded, "action"), body);
    }

    private static JsonObject encode(Delivery delivery) {
        var encoded = new JsonObject();
        encoded.addProperty("runId", delivery.runId().toString());
        encoded.addProperty("action", delivery.action());
        encoded.add("body", delivery.body());
        return encoded;
    }

    private void save(List<Delivery> entries, Delivery interruption) throws IOException {
        var document = new JsonObject();
        document.addProperty("schemaVersion", 1);
        document.addProperty("serverId", serverId);
        JsonArray outbox = new JsonArray();
        entries.forEach(entry -> outbox.add(encode(entry)));
        document.add("outbox", outbox);
        if (interruption != null) document.add("interrupted", encode(interruption));
        Files.createDirectories(path.getParent());
        Path scratch = Files.createTempFile(path.getParent(), "defense", ".json");
        try {
            Files.writeString(scratch, document.toString());
            Files.move(scratch, path, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(scratch);
        }
    }
}
