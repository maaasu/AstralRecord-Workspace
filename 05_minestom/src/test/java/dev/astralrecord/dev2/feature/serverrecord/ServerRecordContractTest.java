package dev.astralrecord.dev2.feature.serverrecord;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.textdisplay.DisplayDataFile;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ServerRecordContractTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void requiresAFullValidGenerationFromTheRankingApi() {
        var response = new JsonObject();
        response.addProperty("generatedAt", "2026-12-05T01:02:03+00:00");
        var rankings = new JsonArray();
        response.add("rankings", rankings);
        for (var type : ServerRecords.Type.values()) {
            var ranking = new JsonObject();
            ranking.addProperty("type", type.id());
            ranking.addProperty("available", true);
            var entries = new JsonArray();
            var item = new JsonObject();
            item.addProperty("rank", 1);
            item.addProperty("playerName", "冒険者");
            item.addProperty("value", 4_000_000_000L);
            entries.add(item);
            ranking.add("entries", entries);
            rankings.add(ranking);
        }
        var valid = ServerRecords.decode(response, 10);
        assertEquals(Instant.parse("2026-12-05T01:02:03Z"), valid.generatedAt());
        assertEquals(new ServerRecords.Entry(1, "冒険者", 4_000_000_000L),
                valid.rankings().get(ServerRecords.Type.PLAY_TIME).getFirst());
        rankings.get(0).getAsJsonObject().addProperty("available", false);
        assertThrows(IllegalArgumentException.class, () -> ServerRecords.decode(response, 10));
        rankings.get(0).getAsJsonObject().addProperty("available", true);
        rankings.remove(0);
        assertThrows(IllegalArgumentException.class, () -> ServerRecords.decode(response, 10));
    }

    @Test
    public void importsLegacyReturnCoordinatesWithOrientationAndRejectsMalformedNumbers() throws Exception {
        var root = directory.getRoot().toPath();
        var previous = Files.createDirectory(root.resolve("legacy"));
        var id = UUID.randomUUID();
        var input = previous.resolve("server_record_returns.yml");
        String yaml = """
                returns:
                  %s:
                    world: plugins/AstralRecord/worlds/base/starlit_nox
                    x: 10.5
                    y: 70.25
                    z: -40.125
                    yaw: -135.0
                    pitch: 8.5
                """.formatted(id);
        Files.writeString(input, yaml);
        var file = new DisplayDataFile(root, previous, "server_record_returns.yml");
        var saved = file.read(RecordVisits::decode);
        assertEquals(new Pos(10.5, 70.25, -40.125, -135f, 8.5f), saved.get(id).position());
        assertEquals("plugins/AstralRecord/worlds/base/starlit_nox", saved.get(id).world());
        var copy = root.resolve("data/server_record_returns.yml");
        assertEquals(yaml, Files.readString(copy));

        Files.writeString(copy, yaml.replace("8.5", ".nan"));
        assertThrows(IOException.class, () -> file.read(RecordVisits::decode));
        assertEquals(yaml, Files.readString(input));
    }
}
