package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * プレイヤーごと・訪問先ステラシードごとの地図表示状態（倍率・表示中心・選択中の星標）。
 * 物理的な測量卓や実際の開拓データとは独立して管理・保存する。
 */
final class StellaMapViewState {
    /** 固定 11×11 測量卓の天板内（黒曜石・青緑エナメル盤 9.12 ブロック四方）の有効表示幅。 */
    static final double EFFECTIVE_WIDTH = 8.64;

    /** 詳細度（LOD）の切り替え段階。 */
    enum Lod { HIGH, MEDIUM, OVERVIEW }

    /** 表示倍率プリセット。FIT_ALL は開拓範囲すべてを収める可変倍率（31×31 上限なし）。 */
    enum ZoomLevel {
        ULTRA_CLOSE(5, "超拡大", Lod.HIGH),
        STANDARD(9, "標準", Lod.HIGH),
        ZOOM_OUT(15, "縮小", Lod.MEDIUM),
        WIDE(21, "広域", Lod.MEDIUM),
        ULTRA_WIDE(31, "超広域", Lod.OVERVIEW),
        FIT_ALL(0, "全体表示", Lod.OVERVIEW);

        private final int nominalSpan;
        private final String label;
        private final Lod lod;

        ZoomLevel(int nominalSpan, String label, Lod lod) {
            this.nominalSpan = nominalSpan;
            this.label = label;
            this.lod = lod;
        }

        int nominalSpan() { return nominalSpan; }
        String label() { return label; }
        Lod lod() { return lod; }

        ZoomLevel zoomIn() {
            int idx = ordinal();
            return idx == 0 ? this : values()[idx - 1];
        }

        ZoomLevel zoomOut() {
            ZoomLevel[] all = values();
            int idx = ordinal();
            return idx == all.length - 1 ? this : all[idx + 1];
        }

        static ZoomLevel parse(String raw) {
            if (raw == null) return null;
            for (ZoomLevel z : values()) {
                if (z.name().equalsIgnoreCase(raw)) return z;
            }
            return null;
        }
    }

    /** 測量卓の外枠や GUI・手持ち地図から共通で呼べる表示操作。 */
    enum ControlAction {
        PAN_NORTH("北へ移動", "north"),
        PAN_SOUTH("南へ移動", "south"),
        PAN_EAST("東へ移動", "east"),
        PAN_WEST("西へ移動", "west"),
        ZOOM_IN("拡大", "zoom_in"),
        ZOOM_OUT("縮小", "zoom_out"),
        FIT_ALL("全体表示", "fit_all"),
        HOME("現在地に戻す", "home");

        private final String label;
        private final String id;

        ControlAction(String label, String id) {
            this.label = label;
            this.id = id;
        }

        String label() { return label; }
        String id() { return id; }
    }

    /** 開拓済み区画（原点を含む）の軸平行バウンディングボックス。 */
    record Bounds(int minX, int maxX, int minZ, int maxZ) {
        static final Bounds EMPTY = new Bounds(0, 0, 0, 0);

        static Bounds of(Collection<SectorCoord> sectors) {
            if (sectors == null || sectors.isEmpty()) return EMPTY;
            int minX = 0, maxX = 0, minZ = 0, maxZ = 0;
            for (SectorCoord s : sectors) {
                if (s == null) continue;
                if (s.x() < minX) minX = s.x();
                if (s.x() > maxX) maxX = s.x();
                if (s.z() < minZ) minZ = s.z();
                if (s.z() > maxZ) maxZ = s.z();
            }
            return new Bounds(minX, maxX, minZ, maxZ);
        }

        int width() { return Math.max(1, maxX - minX + 1); }
        int height() { return Math.max(1, maxZ - minZ + 1); }

        /** 未解放の最前線ピン分をわずかに見せるため、余白 2 区画を加えた奇数スパンを返す。 */
        int fitSpan() {
            int span = Math.max(width(), height()) + 2;
            if ((span & 1) == 0) span++;
            return Math.max(5, span);
        }

        double centerX() { return (minX + maxX) / 2.0; }
        double centerZ() { return (minZ + maxZ) / 2.0; }

        /** 初回訪問時に開拓範囲全体が自然に収まる最小の倍率を選ぶ。 */
        ZoomLevel recommendedZoom() {
            int needed = Math.max(width(), height()) + 2;
            for (ZoomLevel level : ZoomLevel.values()) {
                if (level == ZoomLevel.FIT_ALL) return level;
                if (level.nominalSpan >= needed) return level;
            }
            return ZoomLevel.FIT_ALL;
        }
    }

    /** 描画・照準判定・GUI が 1 回のフレームで共通参照する不変スナップショット。 */
    record ViewSnapshot(
            ZoomLevel zoom,
            double centerX,
            double centerZ,
            int effectiveSpan,
            Lod lod,
            double step,
            SectorCoord selected,
            long seq) {
        double halfSpan() { return effectiveSpan / 2.0; }
        double localX(double sectorX) { return (sectorX - centerX) * step; }
        double localZ(double sectorZ) { return (sectorZ - centerZ) * step; }
        double sectorX(double localX) { return centerX + localX / step; }
        double sectorZ(double localZ) { return centerZ + localZ / step; }

        /** 1 回の移動操作で表示幅の約 3 分の 1 を移動する。 */
        int panStep() { return Math.max(1, (int) Math.round(effectiveSpan / 3.0)); }

        String shortLabel() {
            return zoom.label() + " " + effectiveSpan + "×" + effectiveSpan;
        }

        boolean inBounds(int x, int z, double margin) {
            double half = halfSpan() + margin;
            return Math.abs(x - centerX) <= half && Math.abs(z - centerZ) <= half;
        }
    }

    private long seed;
    private ZoomLevel zoom;
    private double centerX;
    private double centerZ;
    private SectorCoord selected;
    private boolean dirty;
    private long seq;

    StellaMapViewState(long seed, ZoomLevel zoom, double centerX, double centerZ, SectorCoord selected) {
        this.seed = seed;
        this.zoom = zoom == null ? ZoomLevel.STANDARD : zoom;
        this.centerX = Double.isFinite(centerX) ? centerX : 0.0;
        this.centerZ = Double.isFinite(centerZ) ? centerZ : 0.0;
        this.selected = selected;
        this.seq = 1L;
    }

    static StellaMapViewState autoDefault(long seed, Bounds bounds) {
        ZoomLevel initial = bounds.recommendedZoom();
        double cx = initial == ZoomLevel.FIT_ALL || Math.max(bounds.width(), bounds.height()) > 9
                ? bounds.centerX() : 0.0;
        double cz = initial == ZoomLevel.FIT_ALL || Math.max(bounds.width(), bounds.height()) > 9
                ? bounds.centerZ() : 0.0;
        return new StellaMapViewState(seed, initial, cx, cz, null);
    }

    synchronized long seed() { return seed; }
    synchronized ZoomLevel zoom() { return zoom; }
    synchronized double centerX() { return centerX; }
    synchronized double centerZ() { return centerZ; }
    synchronized SectorCoord selected() { return selected; }
    synchronized boolean isDirty() { return dirty; }
    synchronized void clearDirty() { dirty = false; }
    synchronized void markDirtyFlag() { dirty = true; }
    synchronized boolean consumeDirty() {
        boolean was = dirty;
        dirty = false;
        return was;
    }

    synchronized ViewSnapshot snapshot(Bounds bounds) {
        int span = zoom == ZoomLevel.FIT_ALL ? bounds.fitSpan() : zoom.nominalSpan;
        double cx = zoom == ZoomLevel.FIT_ALL ? bounds.centerX() : centerX;
        double cz = zoom == ZoomLevel.FIT_ALL ? bounds.centerZ() : centerZ;
        double step = EFFECTIVE_WIDTH / span;
        Lod lod = zoom == ZoomLevel.FIT_ALL
                ? (span <= 9 ? Lod.HIGH : span <= 21 ? Lod.MEDIUM : Lod.OVERVIEW)
                : zoom.lod;
        return new ViewSnapshot(zoom, cx, cz, span, lod, step, selected, seq);
    }

    synchronized boolean zoomIn(Bounds bounds) {
        if (zoom == ZoomLevel.ULTRA_CLOSE) return false;
        ViewSnapshot before = snapshot(bounds);
        ZoomLevel next = zoom == ZoomLevel.FIT_ALL ? nearestSmallerPreset(before.effectiveSpan) : zoom.zoomIn();
        if (next == zoom) return false;
        anchorForZoomChange(before, bounds);
        zoom = next;
        markChanged();
        return true;
    }

    synchronized boolean zoomOut(Bounds bounds) {
        if (zoom == ZoomLevel.FIT_ALL) return false;
        ViewSnapshot before = snapshot(bounds);
        ZoomLevel next = zoom.zoomOut();
        // 既に全開拓範囲より大きいプリセットはスキップせず、明確に段階操作できるようそのまま進める。
        anchorForZoomChange(before, bounds);
        zoom = next;
        if (zoom == ZoomLevel.FIT_ALL) {
            centerX = bounds.centerX();
            centerZ = bounds.centerZ();
        }
        markChanged();
        return true;
    }

    /** 広域クラスタをクリックしたときに、その位置を中心にして段階的に拡大する。 */
    synchronized boolean zoomInto(double targetX, double targetZ, Bounds bounds) {
        ViewSnapshot before = snapshot(bounds);
        double nextX = clampCenter(targetX, bounds, true);
        double nextZ = clampCenter(targetZ, bounds, false);
        ZoomLevel next = zoom == ZoomLevel.FIT_ALL
                ? nearestSmallerPreset(before.effectiveSpan) : zoom.zoomIn();
        boolean moved = Math.abs(nextX - centerX) > 1e-6 || Math.abs(nextZ - centerZ) > 1e-6;
        if (next != zoom || moved) {
            centerX = nextX;
            centerZ = nextZ;
            zoom = next;
            markChanged();
            return true;
        }
        return false;
    }

    synchronized boolean fitAll(Bounds bounds) {
        zoom = ZoomLevel.FIT_ALL;
        centerX = bounds.centerX();
        centerZ = bounds.centerZ();
        markChanged();
        return true;
    }

    synchronized boolean pan(int dxSign, int dzSign, Bounds bounds) {
        if (dxSign == 0 && dzSign == 0) return false;
        ViewSnapshot snap = snapshot(bounds);
        int step = snap.panStep();
        if (zoom == ZoomLevel.FIT_ALL) {
            // 全体表示から手動パンするときは、同程度か一つ内側のプリセットへ切り替えて移動感を保つ。
            zoom = nearestSmallerPreset(snap.effectiveSpan + 1);
            centerX = snap.centerX;
            centerZ = snap.centerZ;
        }
        double nextX = clampCenter(centerX + dxSign * step, bounds, true);
        double nextZ = clampCenter(centerZ + dzSign * step, bounds, false);
        if (Math.abs(nextX - centerX) < 1e-6 && Math.abs(nextZ - centerZ) < 1e-6) return false;
        centerX = nextX;
        centerZ = nextZ;
        markChanged();
        return true;
    }

    synchronized void centerOn(SectorCoord target, Bounds bounds) {
        if (target == null) return;
        if (zoom == ZoomLevel.FIT_ALL) {
            zoom = bounds.recommendedZoom();
            if (zoom == ZoomLevel.FIT_ALL) zoom = ZoomLevel.ULTRA_WIDE;
        }
        centerX = clampCenter(target.x(), bounds, true);
        centerZ = clampCenter(target.z(), bounds, false);
        markChanged();
    }

    synchronized void centerOnHub(Bounds bounds) {
        centerOn(SectorCoord.ORIGIN, bounds);
    }

    synchronized void select(SectorCoord target, boolean recenter, Bounds bounds) {
        selected = target;
        if (recenter && target != null) {
            centerX = clampCenter(target.x(), bounds, true);
            centerZ = clampCenter(target.z(), bounds, false);
            if (zoom == ZoomLevel.FIT_ALL) zoom = ZoomLevel.STANDARD;
        }
        markChanged();
    }

    /** シード変更・削除・範囲外座標の破損データから安全に復旧する。 */
    synchronized boolean sanitize(long currentSeed, Set<SectorCoord> unlocked, Bounds bounds) {
        boolean changed = false;
        if (this.seed != currentSeed) {
            StellaMapViewState fresh = autoDefault(currentSeed, bounds);
            this.seed = currentSeed;
            this.zoom = fresh.zoom;
            this.centerX = fresh.centerX;
            this.centerZ = fresh.centerZ;
            this.selected = null;
            markChanged();
            return true;
        }
        if (zoom == null) { zoom = ZoomLevel.STANDARD; changed = true; }
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ)) {
            centerX = bounds.centerX();
            centerZ = bounds.centerZ();
            changed = true;
        }
        if (selected != null && !SectorCoord.ORIGIN.equals(selected) && !unlocked.contains(selected)) {
            selected = null;
            changed = true;
        }
        double cx = clampCenter(centerX, bounds, true);
        double cz = clampCenter(centerZ, bounds, false);
        if (Math.abs(cx - centerX) > 1e-6 || Math.abs(cz - centerZ) > 1e-6) {
            centerX = cx;
            centerZ = cz;
            changed = true;
        }
        if (changed) markChanged();
        return changed;
    }

    /** 拡大・縮小時、選択中の星標が表示範囲内にあればそれを中心に維持し、無ければ現在の表示中心を保つ。 */
    private void anchorForZoomChange(ViewSnapshot before, Bounds bounds) {
        if (selected != null && before.inBounds(selected.x(), selected.z(), 0.5)) {
            centerX = clampCenter(selected.x(), bounds, true);
            centerZ = clampCenter(selected.z(), bounds, false);
        } else {
            centerX = clampCenter(before.centerX, bounds, true);
            centerZ = clampCenter(before.centerZ, bounds, false);
        }
    }

    private static ZoomLevel nearestSmallerPreset(int span) {
        ZoomLevel best = ZoomLevel.ULTRA_CLOSE;
        for (ZoomLevel z : ZoomLevel.values()) {
            if (z == ZoomLevel.FIT_ALL) continue;
            if (z.nominalSpan < span) best = z;
        }
        return best;
    }

    private static double clampCenter(double value, Bounds bounds, boolean xAxis) {
        if (!Double.isFinite(value)) return xAxis ? bounds.centerX() : bounds.centerZ();
        int margin = 4;
        double min = (xAxis ? bounds.minX : bounds.minZ) - margin;
        double max = (xAxis ? bounds.maxX : bounds.maxZ) + margin;
        return Math.clamp(value, min, max);
    }

    private void markChanged() {
        dirty = true;
        seq++;
    }

    /** 訪問先ステラシード単位で各プレイヤーの表示状態を分離保存する（開拓データ本体は触らない）。 */
    static final class Store {
        private final Path directory;
        private final Map<UUID, Map<UUID, StellaMapViewState>> cache = new HashMap<>();

        Store(Path stellaSeedFolder) {
            this.directory = stellaSeedFolder.resolve("views");
        }

        private Path file(UUID ownerUserId) {
            return directory.resolve(ownerUserId + ".json");
        }

        /** ロード中（バックグラウンド）にビュー設定を先読みし、入場直後の tick でディスク I/O を起こさない。 */
        void preloadOwner(UUID ownerUserId, BooleanSupplier aborted) {
            synchronized (this) {
                if (cache.containsKey(ownerUserId)) return;
            }
            if (aborted.getAsBoolean()) return;
            Map<UUID, StellaMapViewState> loaded = loadOwner(ownerUserId);
            synchronized (this) {
                if (!aborted.getAsBoolean()) {
                    cache.putIfAbsent(ownerUserId, loaded);
                }
            }
        }

        synchronized StellaMapViewState getOrCreate(
                UUID ownerUserId, UUID viewerId, long currentSeed, Set<SectorCoord> unlocked, Bounds bounds) {
            var perOwner = cache.computeIfAbsent(ownerUserId, this::loadOwner);
            var existing = perOwner.get(viewerId);
            if (existing == null) {
                existing = autoDefault(currentSeed, bounds);
                perOwner.put(viewerId, existing);
                return existing;
            }
            existing.sanitize(currentSeed, unlocked, bounds);
            return existing;
        }

        private boolean anyDirty(Map<UUID, StellaMapViewState> perOwner) {
            for (var state : perOwner.values()) {
                if (state.isDirty()) return true;
            }
            return false;
        }

        private final Map<UUID, Object> writeLocks = new HashMap<>();

        synchronized void saveIfDirty(UUID ownerUserId) {
            var perOwner = cache.get(ownerUserId);
            if (perOwner == null || perOwner.isEmpty() || !anyDirty(perOwner)) return;
            // スナップショットを先に作成し、ディスク書き込みは仮想スレッドへ逃がす。
            JsonObject snapshot = buildSnapshot(perOwner);
            for (var state : perOwner.values()) state.clearDirty();
            Object lock = writeLocks.computeIfAbsent(ownerUserId, k -> new Object());
            Thread.ofVirtual().name("stella-view-save").start(() -> {
                synchronized (lock) {
                    if (!writeJson(ownerUserId, snapshot)) {
                        synchronized (Store.this) {
                            var live = cache.get(ownerUserId);
                            if (live != null) {
                                for (var st : live.values()) st.markDirtyFlag();
                            }
                        }
                    }
                }
            });
        }

        synchronized void flushAndDropOwner(UUID ownerUserId) {
            var perOwner = cache.remove(ownerUserId);
            if (perOwner == null || !anyDirty(perOwner)) return;
            JsonObject snapshot = buildSnapshot(perOwner);
            Object lock = writeLocks.computeIfAbsent(ownerUserId, k -> new Object());
            synchronized (lock) {
                if (writeJson(ownerUserId, snapshot)) {
                    for (var state : perOwner.values()) state.clearDirty();
                }
            }
        }

        synchronized void deleteOwner(UUID ownerUserId) {
            cache.remove(ownerUserId);
            writeLocks.remove(ownerUserId);
            try {
                Files.deleteIfExists(file(ownerUserId));
            } catch (IOException failure) {
                ServerExceptions.report("StellaMapViewStore#delete:" + ownerUserId, failure);
            }
        }

        private Map<UUID, StellaMapViewState> loadOwner(UUID ownerUserId) {
            Map<UUID, StellaMapViewState> map = new HashMap<>();
            Path path = file(ownerUserId);
            if (!Files.isRegularFile(path)) return map;
            try {
                String raw = Files.readString(path, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
                for (var entry : root.entrySet()) {
                    try {
                        UUID viewerId = UUID.fromString(entry.getKey());
                        JsonObject obj = entry.getValue().getAsJsonObject();
                        long seed = obj.has("seed") ? obj.get("seed").getAsLong() : 0L;
                        ZoomLevel zoom = obj.has("zoom") ? ZoomLevel.parse(obj.get("zoom").getAsString()) : ZoomLevel.STANDARD;
                        double cx = obj.has("cx") ? obj.get("cx").getAsDouble() : 0.0;
                        double cz = obj.has("cz") ? obj.get("cz").getAsDouble() : 0.0;
                        SectorCoord sel = null;
                        if (obj.has("sel") && obj.get("sel").isJsonPrimitive()) {
                            sel = SectorCoord.parse(obj.get("sel").getAsString());
                        }
                        map.put(viewerId, new StellaMapViewState(seed, zoom, cx, cz, sel));
                    } catch (RuntimeException badEntry) {
                        ServerExceptions.report("StellaMapViewStore#loadEntry:" + ownerUserId + ":" + entry.getKey(), badEntry);
                    }
                }
            } catch (IOException | RuntimeException failure) {
                ServerExceptions.report("StellaMapViewStore#load:" + ownerUserId, failure);
            }
            return map;
        }

        private JsonObject buildSnapshot(Map<UUID, StellaMapViewState> perOwner) {
            JsonObject root = new JsonObject();
            for (var entry : perOwner.entrySet()) {
                StellaMapViewState st = entry.getValue();
                JsonObject obj = new JsonObject();
                obj.addProperty("seed", st.seed());
                obj.addProperty("zoom", st.zoom().name());
                obj.addProperty("cx", st.centerX());
                obj.addProperty("cz", st.centerZ());
                SectorCoord sel = st.selected();
                if (sel != null) obj.addProperty("sel", sel.serialize());
                root.add(entry.getKey().toString(), obj);
            }
            return root;
        }

        private boolean writeJson(UUID ownerUserId, JsonObject root) {
            Path tmp = directory.resolve(ownerUserId + ".json.tmp");
            try {
                Files.createDirectories(directory);
                Path target = file(ownerUserId);
                Files.writeString(tmp, root.toString() + "\n", StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return true;
            } catch (IOException failure) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) { }
                ServerExceptions.report("StellaMapViewStore#save:" + ownerUserId, failure);
                return false;
            }
        }
    }
}
