package dev.astralrecord.builder.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** ローカル作業ワールド（saves/astral-ticket-<shortId>/）に保存するチケット座標正本と帰還先サーバー情報。 */
public record TicketWorldMeta(
        String ticketId,
        String shortId,
        String title,
        String worldId,
        int minX, int minY, int minZ,
        int maxX, int maxY, int maxZ,
        int dataVersion,
        String returnServerAddress,
        String returnServerName) {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final String FILE_NAME = "astral-ticket.json";

    public TicketWorldMeta(
            String ticketId, String shortId, String title, String worldId,
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int dataVersion) {
        this(ticketId, shortId, title, worldId, minX, minY, minZ, maxX, maxY, maxZ, dataVersion, null, null);
    }

    public TicketWorldMeta withReturnServer(String address, String name) {
        return new TicketWorldMeta(ticketId, shortId, title, worldId,
                minX, minY, minZ, maxX, maxY, maxZ, dataVersion, address, name);
    }

    public int sizeX() { return maxX - minX + 1; }
    public int sizeY() { return maxY - minY + 1; }
    public int sizeZ() { return maxZ - minZ + 1; }

    public void save(Path worldDir) throws IOException {
        Files.createDirectories(worldDir);
        Files.writeString(worldDir.resolve(FILE_NAME), GSON.toJson(this), StandardCharsets.UTF_8);
    }

    public static TicketWorldMeta load(Path worldDir) throws IOException {
        Path file = worldDir.resolve(FILE_NAME);
        if (!Files.exists(file)) return null;
        return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), TicketWorldMeta.class);
    }
}
