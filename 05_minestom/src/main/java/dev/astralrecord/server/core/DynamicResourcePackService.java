package dev.astralrecord.server.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.feature.skill.input.ActionRingIcons;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/**
 * 外部の pack-manifest.json を監視し、サーバー再起動なしで
 * 1) 動的アセット台帳（スキル演出・アイテムモデル・GUI アイコン・サウンド）を更新し、
 * 2) Java Edition のオンラインプレイヤーへオーバーレイリソースパックを即時プッシュするサービス。
 */
public final class DynamicResourcePackService implements AutoCloseable {
    private static final Tag<String> APPLIED_OVERLAY_SHA1 =
            Tag.String("astralrecord:overlay_pack_sha1").defaultValue("");
    private static final Tag<String> APPLIED_OVERLAY_UUID =
            Tag.String("astralrecord:overlay_pack_uuid").defaultValue("");

    public record OverlayPack(UUID id, URI url, String sha1, long revision) {
        public OverlayPack {
            Objects.requireNonNull(id);
            Objects.requireNonNull(url);
            if (!isAllowedUri(url)) {
                throw new IllegalArgumentException("Unsupported overlay pack URI: " + url);
            }
            if (sha1 == null || !sha1.matches("[0-9a-fA-F]{40}")) {
                throw new IllegalArgumentException("Invalid overlay pack SHA-1");
            }
            sha1 = sha1.toLowerCase(Locale.ROOT);
        }

        private static boolean isAllowedUri(URI uri) {
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return false;
            if ("https".equalsIgnoreCase(scheme)) return true;
            return "http".equalsIgnoreCase(scheme)
                    && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host));
        }
    }

    public record DynamicRegistries(Set<String> skillEffects, Set<String> itemModels,
                                    Set<String> guiIcons, Set<String> sounds,
                                    Map<String, Integer> actionRingIcons) {
        public static final DynamicRegistries EMPTY = new DynamicRegistries(
                Set.of(), Set.of(), Set.of(), Set.of(), Map.of());

        public DynamicRegistries(Set<String> skillEffects, Set<String> itemModels,
                                 Set<String> guiIcons, Set<String> sounds) {
            this(skillEffects, itemModels, guiIcons, sounds, Map.of());
        }

        public DynamicRegistries {
            skillEffects = Set.copyOf(skillEffects);
            itemModels = Set.copyOf(itemModels);
            guiIcons = Set.copyOf(guiIcons);
            sounds = Set.copyOf(sounds);
            actionRingIcons = actionRingIcons == null ? Map.of() : Map.copyOf(actionRingIcons);
        }
    }

    public record Snapshot(OverlayPack overlay, DynamicRegistries registries) {
        public static final Snapshot EMPTY = new Snapshot(null, DynamicRegistries.EMPTY);
    }

    public record PushResult(OverlayPack overlay, int targetJavaPlayers, boolean manifestPresent) {}

    private final Path manifestFile;
    private final AtomicReference<Snapshot> current = new AtomicReference<>(Snapshot.EMPTY);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final WatchService watchService;
    private final Thread watcherThread;
    private final Consumer<Snapshot> onUpdated;
    private final Consumer<Exception> onError;

    public DynamicResourcePackService(Path manifestFile, Consumer<Snapshot> onUpdated, Consumer<Exception> onError)
            throws IOException {
        this.manifestFile = Objects.requireNonNull(manifestFile).toAbsolutePath().normalize();
        this.onUpdated = Objects.requireNonNull(onUpdated);
        this.onError = Objects.requireNonNull(onError);
        Path dir = this.manifestFile.getParent();
        if (dir == null) {
            throw new IOException("Resource pack manifest directory missing: " + this.manifestFile);
        }
        Files.createDirectories(dir);
        if (Files.isRegularFile(this.manifestFile)) {
            try {
                reloadFromDisk(false);
            } catch (Exception e) {
                onError.accept(e);
            }
        }
        this.watchService = dir.getFileSystem().newWatchService();
        dir.register(watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY);
        this.watcherThread = Thread.ofVirtual().name("dynamic-resourcepack-watch").start(this::watchLoop);
    }

    /** 監視なしで直接スナップショットを更新するテスト・埋め込み向けコンストラクタ。 */
    public DynamicResourcePackService(Consumer<Snapshot> onUpdated) {
        this.manifestFile = null;
        this.onUpdated = Objects.requireNonNull(onUpdated);
        this.onError = ignored -> {};
        this.watchService = null;
        this.watcherThread = null;
    }

    public static Optional<Path> resolveManifestPath(Path serverRoot) {
        String configured = System.getProperty("astral.resourcepack.manifest");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv("ASTRAL_RESOURCEPACK_MANIFEST");
        }
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured).toAbsolutePath().normalize();
            if (path.getParent() != null && Files.isDirectory(path.getParent())) return Optional.of(path);
        }
        Path local = serverRoot.resolve("resourcepack").resolve("pack-manifest.json").toAbsolutePath().normalize();
        if (Files.isRegularFile(local)) return Optional.of(local);
        return Optional.empty();
    }

    /** 起動時に pack-manifest.json が未配置でもディレクトリを準備し、稼働中の即時配信を受け付ける。 */
    public static Optional<DynamicResourcePackService> startOrCreate(
            Path serverRoot, Consumer<Snapshot> onUpdated, Consumer<Exception> onError) {
        Path path = resolveManifestPath(serverRoot)
                .orElseGet(() -> serverRoot.resolve("resourcepack").resolve("pack-manifest.json")
                        .toAbsolutePath().normalize());
        try {
            return Optional.of(new DynamicResourcePackService(path, onUpdated, onError));
        } catch (IOException e) {
            onError.accept(e);
            return Optional.empty();
        }
    }

    public static Optional<DynamicResourcePackService> startIfAvailable(
            Path serverRoot, Consumer<Snapshot> onUpdated, Consumer<Exception> onError) {
        var path = resolveManifestPath(serverRoot);
        if (path.isEmpty()) return Optional.empty();
        try {
            return Optional.of(new DynamicResourcePackService(path.get(), onUpdated, onError));
        } catch (IOException e) {
            onError.accept(e);
            return Optional.empty();
        }
    }

    public Path manifestFile() {
        return manifestFile;
    }

    public Snapshot snapshot() {
        return current.get();
    }

    public boolean hasSkillEffect(String id) {
        return id != null && current.get().registries().skillEffects().contains(id);
    }

    public boolean hasItemModel(String id) {
        return id != null && current.get().registries().itemModels().contains(id);
    }

    public boolean hasGuiIcon(String id) {
        return id != null && current.get().registries().guiIcons().contains(id);
    }

    public boolean hasSound(String id) {
        return id != null && current.get().registries().sounds().contains(id);
    }

    public boolean hasOverlayApplied(Player player) {
        OverlayPack overlay = current.get().overlay();
        return overlay != null && !BedrockInventoryBridge.isBedrock(player)
                && overlay.sha1().equalsIgnoreCase(player.getTag(APPLIED_OVERLAY_SHA1));
    }

    public synchronized void applyJsonManifest(String json, boolean pushToOnlinePlayers) throws IOException {
        if (closed.get()) return;
        applyJsonManifest(json, pushToOnlinePlayers, false, false, null);
    }

    /**
     * ディスク上の pack-manifest.json を即座に再読込し、オンラインの Java 版プレイヤー全員へ配信する。
     * 開発環境向けリロードでは required=true による強制配信を行う。
     */
    public synchronized PushResult reloadAndPush(
            boolean required, boolean forceResend,
            java.util.function.BiConsumer<Player, ResourcePackStatus> perPlayerCallback) throws IOException {
        if (closed.get() || manifestFile == null || !Files.isRegularFile(manifestFile)) {
            return new PushResult(null, 0, false);
        }
        String content = Files.readString(manifestFile, StandardCharsets.UTF_8);
        return applyJsonManifest(content, true, required, forceResend, perPlayerCallback);
    }

    private PushResult applyJsonManifest(
            String json, boolean pushToOnlinePlayers, boolean required, boolean forceResend,
            java.util.function.BiConsumer<Player, ResourcePackStatus> perPlayerCallback) throws IOException {
        if (closed.get()) return new PushResult(null, 0, false);
        Snapshot parsed = parseManifest(json);
        Snapshot previous = current.getAndSet(parsed);
        if (!parsed.registries().actionRingIcons().isEmpty()) {
            ActionRingIcons.updateDynamic(parsed.registries().actionRingIcons());
        }
        boolean overlayChanged = parsed.overlay() != null
                && (previous.overlay() == null || !parsed.overlay().sha1().equals(previous.overlay().sha1()));
        onUpdated.accept(parsed);
        int sent = 0;
        if (pushToOnlinePlayers && parsed.overlay() != null && (overlayChanged || forceResend)) {
            sent = pushOverlayToOnlinePlayers(parsed.overlay(), required, forceResend, perPlayerCallback);
        }
        return new PushResult(parsed.overlay(), sent, true);
    }

    public void applyToPlayer(Player player) {
        if (player == null || !player.isOnline() || BedrockInventoryBridge.isBedrock(player)) return;
        OverlayPack overlay = current.get().overlay();
        if (overlay == null) return;
        if (overlay.sha1().equalsIgnoreCase(player.getTag(APPLIED_OVERLAY_SHA1))) return;
        sendOverlay(player, overlay, false, null);
    }

    public void pushOverlayToOnlinePlayers(OverlayPack overlay) {
        pushOverlayToOnlinePlayers(overlay, false, false, null);
    }

    public int pushOverlayToOnlinePlayers(
            OverlayPack overlay, boolean required, boolean forceResend,
            java.util.function.BiConsumer<Player, ResourcePackStatus> perPlayerCallback) {
        if (overlay == null) return 0;
        var connectionManager = MinecraftServer.getConnectionManager();
        if (connectionManager == null) return 0;
        int count = 0;
        for (Player player : connectionManager.getOnlinePlayers()) {
            if (!player.isOnline() || BedrockInventoryBridge.isBedrock(player)) continue;
            if (!forceResend && overlay.sha1().equalsIgnoreCase(player.getTag(APPLIED_OVERLAY_SHA1))) continue;
            sendOverlay(player, overlay, required, perPlayerCallback);
            count++;
        }
        return count;
    }

    private void sendOverlay(
            Player player, OverlayPack overlay, boolean required,
            java.util.function.BiConsumer<Player, ResourcePackStatus> perPlayerCallback) {
        String previousUuidText = player.getTag(APPLIED_OVERLAY_UUID);
        if (previousUuidText != null && !previousUuidText.isBlank()) {
            try {
                UUID previousId = UUID.fromString(previousUuidText);
                if (!previousId.equals(overlay.id())) {
                    player.removeResourcePacks(previousId);
                }
            } catch (IllegalArgumentException ignored) {
                // タグに不正な UUID 文字列が入っている場合は削除をスキップする。
            }
        }
        var info = ResourcePackInfo.resourcePackInfo()
                .id(overlay.id())
                .uri(overlay.url())
                .hash(overlay.sha1())
                .build();
        var request = ResourcePackRequest.resourcePackRequest()
                .packs(info)
                .required(required)
                .replace(false)
                .callback((id, status, audience) -> {
                    if (!overlay.id().equals(id) || status.intermediate()) return;
                    if (status == ResourcePackStatus.SUCCESSFULLY_LOADED) {
                        player.setTag(APPLIED_OVERLAY_SHA1, overlay.sha1());
                        player.setTag(APPLIED_OVERLAY_UUID, overlay.id().toString());
                    }
                    if (perPlayerCallback != null) {
                        perPlayerCallback.accept(player, status);
                    }
                })
                .build();
        player.sendResourcePacks(request);
    }

    private void watchLoop() {
        Path fileName = manifestFile.getFileName();
        boolean pending = false;
        long dueNanos = 0L;
        try {
            while (!closed.get()) {
                WatchKey key = pending
                        ? watchService.poll(Math.max(0L, dueNanos - System.nanoTime()), TimeUnit.NANOSECONDS)
                        : watchService.take();
                if (key != null) {
                    boolean relevant = key.pollEvents().stream().anyMatch(ev ->
                            ev.kind() == StandardWatchEventKinds.OVERFLOW || fileName.equals(ev.context()));
                    if (!key.reset()) break;
                    if (relevant) {
                        pending = true;
                        dueNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
                    }
                    if (!pending || System.nanoTime() - dueNanos < 0L) continue;
                }
                pending = false;
                if (Files.isRegularFile(manifestFile)) {
                    try {
                        reloadFromDisk(true);
                    } catch (Exception e) {
                        if (!closed.get()) onError.accept(e);
                    }
                }
            }
        } catch (ClosedWatchServiceException | InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void reloadFromDisk(boolean pushToOnlinePlayers) throws IOException {
        if (closed.get() || manifestFile == null || !Files.isRegularFile(manifestFile)) return;
        String content = Files.readString(manifestFile, StandardCharsets.UTF_8);
        applyJsonManifest(content, pushToOnlinePlayers);
    }

    public static Snapshot parseManifest(String json) throws IOException {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            OverlayPack overlay = null;
            if (root.has("overlay") && root.get("overlay").isJsonObject()) {
                JsonObject ov = root.getAsJsonObject("overlay");
                UUID id = UUID.fromString(ov.get("id").getAsString());
                URI url = URI.create(ov.get("url").getAsString());
                String sha1 = ov.get("sha1").getAsString();
                long revision = ov.has("revision") ? ov.get("revision").getAsLong() : 1L;
                overlay = new OverlayPack(id, url, sha1, revision);
            }
            DynamicRegistries registries = DynamicRegistries.EMPTY;
            if (root.has("registries") && root.get("registries").isJsonObject()) {
                JsonObject reg = root.getAsJsonObject("registries");
                registries = new DynamicRegistries(
                        stringSet(reg.get("skillEffects")),
                        stringSet(reg.get("itemModels")),
                        stringSet(reg.get("guiIcons")),
                        stringSet(reg.get("sounds")),
                        intMap(reg.get("actionRingIcons"))
                );
            }
            return new Snapshot(overlay, registries);
        } catch (RuntimeException e) {
            throw new IOException("Invalid pack-manifest.json: " + e.getMessage(), e);
        }
    }

    private static Map<String, Integer> intMap(JsonElement element) {
        if (!(element instanceof JsonObject obj)) return Map.of();
        var map = new HashMap<String, Integer>();
        for (var entry : obj.entrySet()) {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                int v = entry.getValue().getAsInt();
                if (!entry.getKey().isBlank() && v > 0) map.put(entry.getKey(), v);
            }
        }
        return Map.copyOf(map);
    }

    private static Set<String> stringSet(JsonElement element) {
        if (!(element instanceof JsonArray arr)) return Set.of();
        var set = new HashSet<String>();
        for (JsonElement item : arr) {
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                String value = item.getAsString();
                if (!value.isBlank()) set.add(value);
            }
        }
        return Set.copyOf(set);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (watcherThread != null) watcherThread.interrupt();
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {
                // 終了時の WatchService クローズ失敗は無視する。
            }
        }
    }
}
