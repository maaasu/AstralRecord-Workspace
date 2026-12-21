package dev.astralrecord.server.feature.world.textdisplay;

import dev.astralrecord.server.ServerExceptions;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import net.minestom.server.coordinate.Pos;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;

public final class DisplayPlacements implements AutoCloseable {
    public record Placement(String id, DisplayLocation location, String value) {}
    public record Diagnostics(int placements, Map<String, Integer> unresolvedWorlds) {}

    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{1,64}");
    private static final Pattern UNSAFE_INPUT = Pattern.compile("[\\p{javaWhitespace}\\p{Cntrl}\\u00A0§]+");
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();

    private final Function<String, Instance> resolveInstance;
    private Map<String, String> placementIds = Map.of();
    private final boolean ranking;
    private final Predicate<String> validValue;
    private final Function<Placement, Component> text;
    private record Visible(Entity display, Chunk chunk, CompletableFuture<Void> attachment) {}

    private final Map<String, Visible> visible = new LinkedHashMap<>();
    private final Map<Long, Map<String, List<Placement>>> byChunk = new HashMap<>();
    private Map<String, Placement> saved = new LinkedHashMap<>();
    private boolean initialized;
    private boolean closed;

    public DisplayPlacements(
            Function<String, Instance> resolveInstance, boolean ranking, Predicate<String> validValue,
            Function<Placement, Component> text) {
        this.resolveInstance = resolveInstance;
        this.ranking = ranking;
        this.validValue = validValue;
        this.text = text;
    }

    public Runnable prepareReload(JsonObject snapshot) throws IOException {
        var next = new LinkedHashMap<String, Placement>();
        var ids = new LinkedHashMap<String, String>();
        for (var entry : snapshot.getAsJsonArray("placements")) {
            var row = entry.getAsJsonObject();
            if (!kind().equals(row.get("kind").getAsString())) continue;
            var display = row.getAsJsonObject("display");
            String id = display.get("id").getAsString();
            String value = display.get("value").getAsString();
            if (ids.putIfAbsent(id, row.get("placementId").getAsString()) != null || !validValue.test(value))
                throw new IOException("表示 ID が重複しているか、表示の種類が不正です。");
            if (!row.get("enabled").getAsBoolean()) continue;
            var point = new Pos(row.get("x").getAsDouble(), row.get("y").getAsDouble(), row.get("z").getAsDouble(),
                    row.get("yaw").getAsFloat(), row.get("pitch").getAsFloat());
            next.put(id, new Placement(id, new DisplayLocation(row.get("worldName").getAsString(), point), value));
        }
        return () -> install(next, ids);
    }

    private synchronized void install(Map<String, Placement> next, Map<String, String> ids) {
        if (closed) return;
        for (String id : List.copyOf(visible.keySet())) {
            if (!Objects.equals(saved.get(id), next.get(id))) despawn(id);
        }
        placementIds = ids;
        replaceSaved(next);
        initialized = true;
        showLoaded();
    }

    public String kind() { return ranking ? "server_record" : "text_display"; }

    public synchronized String placementId(String name) { return placementIds.get(name); }

    public synchronized String newName(String requested, String prefix) throws IOException {
        ensureWritable();
        if (requested != null && placementIds.containsKey(requested) && !saved.containsKey(requested))
            throw new IOException("同じ ID の無効な配置が存在します。");
        return requested == null ? allocateId(prefix) : requested;
    }

    public synchronized List<Placement> list() {
        return List.copyOf(saved.values());
    }

    /** 未読込チャンクと、配置自体を結び付けられないワールドを区別する。 */
    public synchronized Diagnostics diagnostics() {
        var unresolved = new LinkedHashMap<String, Integer>();
        for (Placement entry : saved.values()) {
            String world = entry.location().world();
            if (resolveInstance.apply(world) == null) unresolved.merge(world, 1, Integer::sum);
        }
        return new Diagnostics(saved.size(), Map.copyOf(unresolved));
    }

    public synchronized void showLoaded() {
        if (closed) return;
        for (Placement entry : saved.values()) show(entry);
    }

    public synchronized void chunkLoaded(Chunk chunk) {
        if (closed || !chunk.isLoaded()) return;
        for (var group : candidates(chunk).entrySet()) {
            var instance = resolveInstance.apply(group.getKey());
            if (instance != chunk.getInstance()) continue;
            for (Placement entry : group.getValue()) show(entry, instance);
        }
    }

    public synchronized void chunkUnloaded(Chunk chunk) {
        if (closed) return;
        // 別名の解決先が変わっても、解放された個体に属する表示だけを外す。
        for (var group : candidates(chunk).values()) {
            for (Placement entry : group) {
                var current = visible.get(entry.id());
                if (current != null && current.chunk() == chunk) despawn(entry.id());
            }
        }
    }

    public synchronized void refreshText() {
        for (var entry : visible.entrySet()) {
            var meta = (TextDisplayMeta) entry.getValue().display().getEntityMeta();
            meta.setText(text.apply(saved.get(entry.getKey())));
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (String id : List.copyOf(visible.keySet())) despawn(id);
    }

    public static boolean validId(String id) {
        return ID.matcher(id).matches();
    }

    public static Component colored(String text) {
        return COLORS.deserialize(text.replace('§', '&'));
    }

    public static Component displayText(Placement placement) {
        return colored(placement.value().isBlank() ? placement.id() : placement.value());
    }

    public static String removalTarget(Placement placement) {
        String plain = PlainTextComponentSerializer.plainText().serialize(displayText(placement));
        String preview = UNSAFE_INPUT.matcher(plain).replaceAll(" ").strip();
        String id = URLEncoder.encode(placement.id(), StandardCharsets.UTF_8);
        if (id.length() > 64) {
            id = "@" + UUID.nameUUIDFromBytes(placement.id().getBytes(StandardCharsets.UTF_8));
        }
        String suffix = " [" + id + "]";
        int max = 220 - suffix.length();
        if (preview.length() > max) {
            int end = Character.isHighSurrogate(preview.charAt(max - 2)) ? max - 2 : max - 1;
            preview = preview.substring(0, end).stripTrailing() + "…";
        }
        return (preview.isEmpty() ? "…" : preview) + suffix;
    }

    private String allocateId(String prefix) {
        int number = 1;
        String candidate;
        do {
            candidate = prefix + "-" + number++;
        } while (placementIds.containsKey(candidate));
        return candidate;
    }

    // ワールドの追加や別名の変更を反映できるよう、登録名から実体への解決は読込時に行う。
    private void replaceSaved(Map<String, Placement> next) {
        saved = next;
        byChunk.clear();
        for (Placement entry : next.values()) {
            var pos = entry.location().position();
            long key = CoordConversion.chunkIndex(pos.chunkX(), pos.chunkZ());
            byChunk.computeIfAbsent(key, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(entry.location().world(), ignored -> new ArrayList<>()).add(entry);
        }
    }

    private Map<String, List<Placement>> candidates(Chunk chunk) {
        long key = CoordConversion.chunkIndex(chunk.getChunkX(), chunk.getChunkZ());
        return byChunk.getOrDefault(key, Map.of());
    }

    private void show(Placement entry) {
        show(entry, resolveInstance.apply(entry.location().world()));
    }

    private void show(Placement entry, Instance instance) {
        var location = entry.location();
        var current = visible.get(entry.id());
        var chunk = instance == null ? null : instance.getChunkAt(location.position());
        if (chunk == null || !chunk.isLoaded()) {
            if (current != null) despawn(entry.id());
            return;
        }
        if (current != null && current.chunk() == chunk && !current.display().isRemoved()) return;
        if (current != null) despawn(entry.id());

        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.setNoGravity(true);
        display.setHasPhysics(false);
        var meta = (TextDisplayMeta) display.getEntityMeta();
        meta.setText(text.apply(entry));
        meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
        meta.setLineWidth(ranking ? 420 : 320);
        meta.setViewRange(ranking ? 48.0f : 96.0f);
        meta.setShadow(true);
        meta.setUseDefaultBackground(false);
        meta.setBackgroundColor(ranking ? 0xcd0c1020 : 0);
        if (ranking) meta.setBrightness(15, 15);
        var attachment = display.setInstance(instance, location.position());
        if (attachment == null) {
            display.remove();
            return;
        }
        var spawned = new Visible(display, chunk, attachment);
        visible.put(entry.id(), spawned);
        attachment.exceptionally(failure -> {
            Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
            if (!(cause instanceof CancellationException)) {
                ServerExceptions.report("DisplayPlacements#show", cause);
            }
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> removeFailed(entry.id(), spawned));
            return null;
        });
    }


    private synchronized void removeFailed(String id, Visible failed) {
        if (visible.remove(id, failed)) failed.display().remove();
    }

    private void despawn(String id) {
        var current = visible.remove(id);
        // 失敗ログは show 側の exceptionally で出力済み。
        if (current != null) current.attachment().whenComplete((ignored, failure) -> current.display().remove());
    }

    private void ensureOpen() throws IOException {
        if (closed) throw new IOException("表示サービスは停止しています。");
    }

    private void ensureWritable() throws IOException {
        ensureOpen();
        if (!initialized) throw new IOException("配置データの読み込みが完了していません。");
    }
}
