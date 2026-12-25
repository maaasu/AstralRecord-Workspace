package dev.astralrecord.server.infrastructure.master;

import dev.astralrecord.server.feature.account.ProgressionPreset;
import dev.astralrecord.server.feature.account.ProgressionPresetRepository;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 成功した Seeder の版に対応するゲーム定義をまとめて公開する。HTTP は呼び出し元の非同期スレッドで行う。 */
public final class MasterData {
    @FunctionalInterface
    public interface Source {
        JsonElement get(String path) throws IOException;
    }

    /** 起動時に作成し、準備側と読取側で同じインスタンスを共有する。 */
    public static final class AttachmentKey<T> {
        private final Class<T> type;

        public AttachmentKey(Class<T> type) {
            this.type = Objects.requireNonNull(type);
        }
    }

    /** 起動時に作成し、スナップショット世代ごとの派生キャッシュの識別に使う。 */
    public static final class CacheKey<T> {
        private final Class<T> type;

        public CacheKey(Class<T> type) {
            this.type = Objects.requireNonNull(type);
        }
    }

    /**
     * 内部の {@link JsonObject} をコピーせずに参照するための読み取り専用ビュー。
     * 生の {@link JsonObject}・{@link JsonArray}・{@link JsonElement} は外部へ公開しない。
     */
    public static final class ReadOnlyJsonObject {
        private final JsonObject delegate;
        private volatile Set<String> keys;

        private ReadOnlyJsonObject(JsonObject delegate) {
            this.delegate = Objects.requireNonNull(delegate);
        }

        private JsonElement get(String key) { return key == null ? null : delegate.get(key); }

        public int size() { return delegate.size(); }
        public boolean isEmpty() { return delegate.size() == 0; }
        public boolean has(String key) { return key != null && delegate.has(key); }

        public boolean isNull(String key) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull();
        }

        public boolean isObject(String key) { return get(key) instanceof JsonObject; }
        public boolean isArray(String key) { return get(key) instanceof JsonArray; }
        public boolean isPrimitive(String key) { return get(key) instanceof JsonPrimitive; }

        public boolean isString(String key) {
            return get(key) instanceof JsonPrimitive primitive && primitive.isString();
        }

        public Set<String> keys() {
            Set<String> view = keys;
            if (view == null) {
                view = Collections.unmodifiableSet(delegate.keySet());
                keys = view;
            }
            return view;
        }

        public String string(String key, String fallback) {
            return get(key) instanceof JsonPrimitive primitive ? primitive.getAsString() : fallback;
        }

        public String optionalString(String key) {
            return get(key) instanceof JsonPrimitive primitive ? primitive.getAsString() : null;
        }

        public int getInt(String key, int fallback) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull() ? fallback : element.getAsInt();
        }

        public Integer optionalInt(String key) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull() ? null : element.getAsInt();
        }

        public long getLong(String key, long fallback) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull() ? fallback : element.getAsLong();
        }

        public double getDouble(String key, double fallback) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull() ? fallback : element.getAsDouble();
        }

        public boolean getBoolean(String key, boolean fallback) {
            JsonElement element = get(key);
            return element == null || element.isJsonNull() ? fallback : element.getAsBoolean();
        }

        public ReadOnlyJsonObject object(String key) {
            return get(key) instanceof JsonObject child ? new ReadOnlyJsonObject(child) : null;
        }

        public ReadOnlyJsonArray array(String key) {
            return get(key) instanceof JsonArray child ? new ReadOnlyJsonArray(child) : null;
        }

        public ReadOnlyJsonArray arrayOrEmpty(String key) {
            return get(key) instanceof JsonArray child ? new ReadOnlyJsonArray(child) : ReadOnlyJsonArray.EMPTY;
        }

        public JsonObject copy() { return delegate.deepCopy(); }

        @Override
        public String toString() { return delegate.toString(); }
    }

    /**
     * 内部の {@link JsonArray} をコピーせずに参照するための読み取り専用ビュー。
     * 生の {@link JsonObject}・{@link JsonArray}・{@link JsonElement} は外部へ公開しない。
     */
    public static final class ReadOnlyJsonArray {
        public static final ReadOnlyJsonArray EMPTY = new ReadOnlyJsonArray(new JsonArray());
        private final JsonArray delegate;

        private ReadOnlyJsonArray(JsonArray delegate) {
            this.delegate = Objects.requireNonNull(delegate);
        }

        public int size() { return delegate.size(); }
        public boolean isEmpty() { return delegate.isEmpty(); }
        public boolean isNull(int index) { return delegate.get(index).isJsonNull(); }
        public boolean isObject(int index) { return delegate.get(index) instanceof JsonObject; }
        public boolean isArray(int index) { return delegate.get(index) instanceof JsonArray; }
        public boolean isPrimitive(int index) { return delegate.get(index) instanceof JsonPrimitive; }

        public boolean isString(int index) {
            return delegate.get(index) instanceof JsonPrimitive primitive && primitive.isString();
        }

        public String string(int index, String fallback) {
            return delegate.get(index) instanceof JsonPrimitive primitive ? primitive.getAsString() : fallback;
        }

        public String optionalString(int index) {
            return delegate.get(index) instanceof JsonPrimitive primitive ? primitive.getAsString() : null;
        }

        public int getInt(int index, int fallback) {
            JsonElement element = delegate.get(index);
            return element.isJsonNull() ? fallback : element.getAsInt();
        }

        public long getLong(int index, long fallback) {
            JsonElement element = delegate.get(index);
            return element.isJsonNull() ? fallback : element.getAsLong();
        }

        public double getDouble(int index, double fallback) {
            JsonElement element = delegate.get(index);
            return element.isJsonNull() ? fallback : element.getAsDouble();
        }

        public boolean getBoolean(int index, boolean fallback) {
            JsonElement element = delegate.get(index);
            return element.isJsonNull() ? fallback : element.getAsBoolean();
        }

        public ReadOnlyJsonObject object(int index) {
            return delegate.get(index) instanceof JsonObject child ? new ReadOnlyJsonObject(child) : null;
        }

        public ReadOnlyJsonArray array(int index) {
            return delegate.get(index) instanceof JsonArray child ? new ReadOnlyJsonArray(child) : null;
        }

        public JsonArray copy() { return delegate.deepCopy(); }

        @Override
        public String toString() { return delegate.toString(); }
    }

    /** 検証済みの候補から不変値を準備する。準備中の候補を公開・登録せず、その場で外部の状態を変更しない。 */
    @FunctionalInterface
    public interface AttachmentPreparation<T> {
        T prepare(Snapshot candidate) throws IOException;
    }

    /**
     * REST の最終世代照合後、公開直前に準備済みの不変値を再検証する。
     * 短い承認確認に限り、値・外部状態の変更や再読込を行わない。例外時は候補を公開しない。
     */
    @FunctionalInterface
    public interface AttachmentValidation<T> {
        void validate(Snapshot candidate, T prepared) throws IOException;
    }

    /** 実際の公開が成功した後だけ呼ばれる短時間の観測点。公開を取り消したり再読込したりしない。 */
    @FunctionalInterface
    public interface AttachmentObserver<T> {
        void afterPublication(Snapshot published, T attached) throws IOException;
    }

    private record Attachment<T>(AttachmentKey<T> key, T value) {}
    private record PreparedAttachment<T>(Attachment<T> attachment, AttachmentValidation<? super T> validation,
                                         AttachmentObserver<? super T> observer) {
        void validate(Snapshot candidate) throws IOException {
            validation.validate(candidate, attachment.value());
        }

        void observe(Snapshot published) throws IOException {
            observer.afterPublication(published, attachment.value());
        }
    }

    public static String seedRevision(Source source) throws IOException {
        try {
            JsonObject health = source.get("master-data/health").getAsJsonObject();
            var status = health.get("lastSeedRunStatus");
            if (status == null || !status.isJsonPrimitive() || !"SUCCEEDED".equals(status.getAsString())
                    || !health.has("lastSucceededAt") || health.get("lastSucceededAt").isJsonNull()) {
                throw new IOException("成功済みマスター版を確認できません");
            }
            return UUID.fromString(health.getAsJsonPrimitive("lastSeedRunId").getAsString()).toString();
        } catch (RuntimeException invalid) {
            throw new IOException("マスター監視の応答が不正です", invalid);
        }
    }

    /** 読み込みの完了割合は、処理を終えた工程数に基づく。 */
    public enum LoadStage {
        STARTED("公開版を確認中"),
        REVISION_CHECKED("公開版を確認"),
        CLASSES_LOADED("職業を読み込み済み"),
        ITEMS_LOADED("アイテムを読み込み済み"),
        SKILLS_LOADED("スキルを読み込み済み"),
        ENCHANTS_LOADED("オーブ用エンチャントを読み込み済み"),
        FILEBASE_LOADED("クエスト・ショップ・採集などの定義を読み込み済み"),
        PUBLISHED("定義を検証し、新しいスナップショットを公開");

        private static final int TOTAL_STAGES = values().length - 1;
        private final String description;

        LoadStage(String description) {
            this.description = description;
        }

        public int percent() {
            return ordinal() * 100 / TOTAL_STAGES;
        }

        public String description() {
            return description;
        }
    }

    private static final Consumer<LoadStage> IGNORE_PROGRESS = stage -> {};
    private static final Gson GSON = new Gson();
    private final Source source;
    private final AttachmentPreparation<PreparedAttachment<?>> prepareAttachment;
    private volatile Snapshot current;
    // refresh のモニターで保護される。添付コールバックからの再帰的な版更新を拒否する。
    private boolean inAttachmentCallback;

    public MasterData(Source source) {
        this.source = Objects.requireNonNull(source);
        this.prepareAttachment = null;
    }

    /** 全ての版に必要な追加データがある場合の起動入口。処理は既存の非同期読込側で行う。 */
    public <T> MasterData(Source source, AttachmentKey<T> key, AttachmentPreparation<? extends T> preparation) {
        this(source, key, preparation, (candidate, value) -> {});
    }

    public <T> MasterData(Source source, AttachmentKey<T> key, AttachmentPreparation<? extends T> preparation,
                          AttachmentValidation<? super T> validation) {
        this(source, key, preparation, validation, (published, value) -> {});
    }

    public <T> MasterData(Source source, AttachmentKey<T> key, AttachmentPreparation<? extends T> preparation,
                          AttachmentValidation<? super T> validation, AttachmentObserver<? super T> observer) {
        this.source = Objects.requireNonNull(source);
        Objects.requireNonNull(key);
        Objects.requireNonNull(preparation);
        Objects.requireNonNull(validation);
        Objects.requireNonNull(observer);
        this.prepareAttachment = snapshot -> {
            T value = key.type.cast(preparation.prepare(snapshot));
            if (value == null) throw new IOException("マスターの追加データを準備できません");
            return new PreparedAttachment<>(new Attachment<>(key, value), validation, observer);
        };
    }

    public Snapshot snapshot() {
        Snapshot snapshot = current;
        if (snapshot == null) throw new IllegalStateException("マスターの初回取得が完了していません");
        return snapshot;
    }

    public Snapshot refresh() throws IOException {
        return refresh(IGNORE_PROGRESS);
    }

    /** 工程の進捗を呼び出し元のスレッドで通知しながら、成功済みの版を読み込む。 */
    public synchronized Snapshot refresh(Consumer<LoadStage> progress) throws IOException {
        checkAttachmentReentry();
        progress.accept(LoadStage.STARTED);
        String revision = successfulSeed();
        if (revision == null) throw new IOException("成功済みのマスター版を確認できません");
        progress.accept(LoadStage.REVISION_CHECKED);
        Snapshot ready = publish(revision, progress);
        progress.accept(LoadStage.PUBLISHED);
        return ready;
    }

    public synchronized boolean refreshIfChanged() throws IOException {
        checkAttachmentReentry();
        String revision = successfulSeed();
        if (revision == null || (current != null && revision.equals(current.revision()))) return false;
        publish(revision, IGNORE_PROGRESS);
        return true;
    }

    /** 別途取得した定義を関連付ける前に、公開版と共有側の成功版を照合する。 */
    public boolean matchesLatestSeed(Snapshot snapshot) throws IOException {
        return current == snapshot && snapshot.revision().equals(successfulSeed()) && current == snapshot;
    }

    private String successfulSeed() throws IOException {
        try {
            JsonObject health = source.get("master-data/health").getAsJsonObject();
            if (!"SUCCEEDED".equals(optionalText(health.get("lastSeedRunStatus")))) return null;
            if (optionalText(health.get("lastSucceededAt")) == null) return null;
            String id = optionalText(health.get("lastSeedRunId"));
            return id == null ? null : UUID.fromString(id).toString();
        } catch (RuntimeException failure) {
            throw new IOException("マスター監視の応答が不正です", failure);
        }
    }

    private void checkAttachmentReentry() throws IOException {
        if (inAttachmentCallback) throw new IOException("マスターの追加データ準備中に再読込できません");
    }

    private PreparedAttachment<?> prepareCandidate(Snapshot candidate) throws IOException {
        if (prepareAttachment == null) return null;
        inAttachmentCallback = true;
        try {
            return prepareAttachment.prepare(candidate);
        } finally {
            inAttachmentCallback = false;
        }
    }

    private void validateCandidate(Snapshot candidate, PreparedAttachment<?> prepared) throws IOException {
        inAttachmentCallback = true;
        try {
            prepared.validate(candidate);
        } finally {
            inAttachmentCallback = false;
        }
    }

    private void observePublication(Snapshot published, PreparedAttachment<?> prepared) {
        inAttachmentCallback = true;
        try {
            prepared.observe(published);
        } catch (IOException | RuntimeException failure) {
            // 公開は成立済み。観測側のメッセージ/パスは出さず、refresh の成否にも反映しない。
            try {
                System.err.println("公開済みマスターの観測に失敗しました。公開結果は維持します: "
                        + failure.getClass().getSimpleName());
            } catch (RuntimeException ignored) {
                // ログ出力先の問題でも、公開済みの処理を失敗にしない。
            }
        } finally {
            inAttachmentCallback = false;
        }
    }

    private Snapshot publish(String revision, Consumer<LoadStage> progress) throws IOException {
        try {
            DetailPage classes = details("Class", null);
            progress.accept(LoadStage.CLASSES_LOADED);
            String generation = classes.generation();

            Map<String, JsonObject> quests = new LinkedHashMap<>(), boards = new LinkedHashMap<>();
            Map<String, JsonObject> shops = new LinkedHashMap<>(), recipes = new LinkedHashMap<>();
            Map<String, JsonObject> gathering = new LinkedHashMap<>(), gatheringSpawners = new LinkedHashMap<>();
            Map<String, ProgressionPreset> progressionPresets = new LinkedHashMap<>();

            // 独立した API 取得（Item / Skill / runtime-filebase）を仮想スレッドで並列実行してリロード時間を短縮する。
            DetailPage items;
            DetailPage skills;
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<DetailPage> itemsFuture = pool.submit(() -> details("Item", generation));
                Future<DetailPage> skillsFuture = pool.submit(() -> details("Skill", generation));
                Future<Void> filebaseFuture = pool.submit(() -> {
                    loadFilebase(progressionPresets, Map.of(
                            RuntimeFilebaseCategory.QUEST.directory(), new FilebaseCategory("QUEST", quests),
                            RuntimeFilebaseCategory.QUEST_BOARD.directory(), new FilebaseCategory("QUEST_BOARD", boards),
                            RuntimeFilebaseCategory.SHOP.directory(), new FilebaseCategory("SHOP", shops),
                            RuntimeFilebaseCategory.RECIPE.directory(), new FilebaseCategory("RECIPE", recipes),
                            RuntimeFilebaseCategory.GATHERING.directory() + "/harvesting", new FilebaseCategory("GATHERING", gathering),
                            RuntimeFilebaseCategory.GATHERING.directory() + "/mining", new FilebaseCategory("GATHERING", gathering),
                            RuntimeFilebaseCategory.GATHERING_SPAWNER.directory(), new FilebaseCategory("GATHERING_SPAWNER", gatheringSpawners)));
                    return null;
                });
                try {
                    items = awaitFetch(itemsFuture);
                    progress.accept(LoadStage.ITEMS_LOADED);
                    skills = awaitFetch(skillsFuture);
                    progress.accept(LoadStage.SKILLS_LOADED);
                    awaitFetch(filebaseFuture);
                } catch (IOException | RuntimeException failed) {
                    itemsFuture.cancel(true);
                    skillsFuture.cancel(true);
                    filebaseFuture.cancel(true);
                    throw failed;
                }
            }

            Map<String, JsonObject> enchants;
            Map<String, JsonObject> sets;
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<Map<String, JsonObject>> enchantsFuture = pool.submit(() -> loadOrbEnchants(items.rows()));
                Future<Map<String, JsonObject>> setsFuture = pool.submit(() -> loadSets(items.rows()));
                try {
                    enchants = awaitFetch(enchantsFuture);
                    sets = awaitFetch(setsFuture);
                } catch (IOException | RuntimeException failed) {
                    enchantsFuture.cancel(true);
                    setsFuture.cancel(true);
                    throw failed;
                }
            }
            progress.accept(LoadStage.ENCHANTS_LOADED);
            for (var preset : progressionPresets.values())
                for (var checkpoint : preset.levels())
                    for (var equipment : checkpoint.equipment())
                        for (var effect : equipment.enchants())
                            loadEnchant(enchants, effect.enchantMasterId().substring("enchant:".length()));
            progress.accept(LoadStage.FILEBASE_LOADED);
            checkReferences(quests, boards, items.rows());
            NpcMenus menus = loadNpcMenus(boards, shops);
            Snapshot ready = new Snapshot(revision, generation, classes.rows(), items.rows(), skills.rows(),
                    quests, boards, enchants, shops, recipes, menus, gathering, gatheringSpawners, sets, progressionPresets);
            var attached = prepareCandidate(ready);
            // 追加データ準備中にも切り替わり得るため、最後に共有側の版を照合する。
            // Seeder と API 内の詳細キャッシュは別の版を持つ。両方が最後まで一定だった場合のみ公開する。
            JsonObject tail = source.get("Class/details?offset=0&limit=1&generation=" + encode(generation)).getAsJsonObject();
            if (!generation.equals(requiredText(tail, "generation")) || !revision.equals(successfulSeed())) {
                throw new IOException("読み込み中にマスターの版が変わりました");
            }
            if (attached != null) {
                validateCandidate(ready, attached);
                ready.install(attached.attachment());
            }
            // JSON と追加データを一度の volatile 書込で公開する。候補と公開版は同じオブジェクト。
            current = ready;
            if (attached != null) observePublication(ready, attached);
            return ready;
        } catch (RuntimeException failure) {
            throw new IOException("マスターの内容が不正です", failure);
        }
    }

    private static <T> T awaitFetch(Future<T> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("マスター読み込みが中断されました", interrupted);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IOException("マスター読み込みに失敗しました", cause);
        }
    }

    private record DetailPage(String generation, Map<String,JsonObject> rows) {}
    private record NpcClick(String template, String click) {}
    private record NpcMenus(Map<NpcClick, String> receptions, Map<NpcClick, EconomyNpc> economy,
                            Set<NpcClick> loginBonus, Set<NpcClick> skillForget,
                            Map<String, JsonObject> npcs) {}
    public enum EconomyNpcType { SELL, SHOP, MARKET }
    public record EconomyNpc(EconomyNpcType type, String shopId) {}

    private Map<String, JsonObject> loadOrbEnchants(Map<String, JsonObject> items) throws IOException {
        Map<String, JsonObject> result = new LinkedHashMap<>();
        for (var item : items.values()) {
            if (!(item.get("orb") instanceof JsonObject orb)
                    || !(orb.get("effect") instanceof JsonObject effect)) continue;
            String id = optionalReference(effect.get("enchantMasterId"));
            if (id != null) loadEnchant(result, id);
        }
        return result;
    }

    private void loadEnchant(Map<String, JsonObject> result, String id) throws IOException {
        id = id.toLowerCase(Locale.ROOT);
        if (result.containsKey(id)) return;
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IOException("エンチャントの参照IDが不正です");
        var master = source.get("enchant/" + id).getAsJsonObject();
        requireV1(master);
        if (!id.equals(requiredText(master, "id"))) throw new IOException("エンチャントの参照IDが一致しません");
        result.put(id, master);
    }

    private DetailPage details(String type, String generation) throws IOException {
        Map<String,JsonObject> rows = new LinkedHashMap<>();
        int total = -1, offset = 0;
        do {
            String path = type + "/details?offset=" + offset + "&limit=100";
            if (generation != null) path += "&generation=" + encode(generation);
            JsonObject page = source.get(path).getAsJsonObject();
            String actual = requiredText(page, "generation");
            if (generation != null && !generation.equals(actual)) throw new IOException(type + " の版が不一致です");
            generation = actual;
            int reported = page.get("total").getAsInt();
            if (reported < 0 || (total >= 0 && total != reported)) throw new IOException(type + " の件数が不一致です");
            total = reported;
            JsonArray entries = page.getAsJsonArray("items");
            if (entries.size() > 100 || offset + entries.size() > total || (entries.isEmpty() && offset < total))
                throw new IOException(type + " のページ件数が不正です");
            for (JsonElement entry : entries) {
                JsonObject master = entry.getAsJsonObject().getAsJsonObject("master");
                requireV1(master);
                putById(rows, master, type);
            }
            offset += entries.size();
        } while (offset < total);
        return new DetailPage(generation, rows);
    }

    private Map<String, JsonObject> loadSets(Map<String, JsonObject> items) throws IOException {
        var wanted = new java.util.TreeSet<String>();
        for (var item : items.values()) {
            if (!(item.get("equipment") instanceof JsonObject equipment)) continue;
            String id = optionalText(equipment.get("setId"));
            if (id != null) wanted.add(id);
        }
        Map<String, JsonObject> sets = new LinkedHashMap<>();
        if (wanted.isEmpty()) return sets;
        for (var id : wanted) {
            JsonObject definition = source.get("seteffect/" + encode(id)).getAsJsonObject();
            if (!id.equals(requiredText(definition, "id"))) {
                throw new IOException("セット効果の識別子が不一致です: " + id);
            }
            // 不完全な応答で、稼働中の世代に公開済みのセット効果を消さない。
            for (var piece : definition.getAsJsonArray("pieces")) {
                var threshold = piece.getAsJsonObject();
                threshold.get("count").getAsInt();
                for (var stat : threshold.getAsJsonArray("stats")) {
                    var value = stat.getAsJsonObject();
                    requiredText(value, "status");
                    requiredText(value, "type");
                    requiredText(value, "value");
                }
            }
            sets.put(id, definition);
        }
        return sets;
    }

    private record FilebaseCategory(String type, Map<String, JsonObject> rows) {}

    private void loadFilebase(Map<String, ProgressionPreset> presets, Map<String, FilebaseCategory> categories) throws IOException {
        JsonObject runtime = source.get("master-data/runtime-filebase").getAsJsonObject();
        requireV1(runtime);
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Yaml yaml = new Yaml(new SafeConstructor(options));
        for (JsonElement entry : runtime.getAsJsonArray("files")) {
            JsonObject file = entry.getAsJsonObject();
            String path = requiredText(file, "path");
            int slash = path.lastIndexOf('/');
            if (slash < 0 || !path.endsWith(".yml")) continue;
            if (path.substring(0, slash).equals(RuntimeFilebaseCategory.PROGRESSION_PRESET.directory())) {
                if (!(runtime.get("categories") instanceof JsonArray published)
                        || !published.contains(new JsonPrimitive(RuntimeFilebaseCategory.PROGRESSION_PRESET.directory()))) continue;
                var raw = yaml.load(requiredText(file, "content"));
                if (!(raw instanceof Map<?, ?> fields)) throw new IOException("進行プリセットの定義が不正です: " + path);
                var preset = ProgressionPresetRepository.parse(fields);
                if (!path.substring(slash + 1).equals("v1." + preset.id() + ".yml")
                        || presets.values().stream().anyMatch(old -> old.classId().equals(preset.classId()) && old.buildId().equals(preset.buildId()))
                        || presets.putIfAbsent(preset.id(), preset) != null)
                    throw new IOException("進行プリセットのファイル名・ID・ビルドが不正です: " + path);
                continue;
            }
            FilebaseCategory category = categories.get(path.substring(0, slash));
            if (category == null) continue;
            JsonObject doc;
            try {
                Object parsed = yaml.load(requiredText(file, "content"));
                doc = GSON.toJsonTree(parsed).getAsJsonObject();
            } catch (RuntimeException invalid) {
                throw new IOException("マスター YAML を読めません: " + path, invalid);
            }
            requireV1(doc);
            if (!category.type().equals(requiredText(doc, "type"))) throw new IOException("定義種別が異なります: " + path);
            if ("RECIPE".equals(category.type()) && !"SHOP".equalsIgnoreCase(optionalText(doc.get("category")))) continue;
            putById(category.rows(), doc, path);
        }
    }

    private static void checkReferences(Map<String,JsonObject> quests, Map<String,JsonObject> boards,
                                        Map<String,JsonObject> items) throws IOException {
        for (JsonObject board : boards.values()) {
            for (JsonElement entry : board.getAsJsonArray("quests")) {
                String quest = reference(entry.getAsJsonObject().get("questId"));
                if (!quests.containsKey(quest)) throw new IOException("受付板に未定義のクエストがあります: " + quest);
            }
        }
        for (JsonObject quest : quests.values()) {
            JsonArray objectives = quest.getAsJsonArray("objectives");
            if (objectives == null || objectives.isEmpty()) throw new IOException("クエストの目標がありません: " + requiredText(quest, "id"));
            for (JsonElement entry : objectives) {
                JsonObject objective = entry.getAsJsonObject();
                requiredText(objective, "type");
                reference(objective.get("targetId"));
            }
            checkItemReferences(quest.getAsJsonObject("rewards"), items);
            checkItemReferences(quest.getAsJsonObject("acceptRequirements"), items);
        }
    }

    private static void checkItemReferences(JsonObject group, Map<String,JsonObject> items) throws IOException {
        if (group == null || !group.has("items")) return;
        for (JsonElement entry : group.getAsJsonArray("items")) {
            String id = reference(entry.getAsJsonObject().get("itemId"));
            if (!items.containsKey(id)) throw new IOException("クエストで未定義のアイテムを参照しています: " + id);
        }
    }

    private NpcMenus loadNpcMenus(Map<String,JsonObject> boards, Map<String,JsonObject> shops) throws IOException {
        Map<NpcClick,String> receptions = new LinkedHashMap<>();
        Map<NpcClick,EconomyNpc> economy = new LinkedHashMap<>();
        Set<NpcClick> loginBonus = new LinkedHashSet<>();
        Set<NpcClick> skillForget = new LinkedHashSet<>();
        Map<String,JsonObject> npcs = new LinkedHashMap<>();
        if (boards.isEmpty() && shops.isEmpty())
            return new NpcMenus(receptions, economy, Set.copyOf(loginBonus), Set.copyOf(skillForget), Map.of());
        for (JsonElement entry : source.get("Mob?category=NPC").getAsJsonArray()) {
            String id = requiredText(entry.getAsJsonObject(), "id");
            JsonObject npc = source.get("Mob/" + encode(id)).getAsJsonObject();
            if (!id.equals(requiredText(npc, "id")) || !"NPC".equalsIgnoreCase(requiredText(npc, "category")))
                throw new IOException("受付 NPC の識別子が不一致です: " + id);
            npcs.put(id, npc);
            JsonElement interaction = npc.get("interactions");
            if (interaction == null || interaction.isJsonNull()) continue;
            for (String click : new String[]{"leftClick", "rightClick"}) {
                JsonArray actions = interaction.getAsJsonObject().getAsJsonArray(click);
                if (actions == null) continue;
                for (JsonElement value : actions) {
                    JsonObject action = value.getAsJsonObject();
                    if (!"gui".equalsIgnoreCase(optionalText(action.get("id")))) continue;
                    JsonObject params = action.getAsJsonObject("params");
                    if (params == null) continue;
                    String type = Objects.toString(optionalText(params.get("type")), "").toUpperCase(Locale.ROOT);
                    var key = new NpcClick(id, click);
                    if (type.equals("LOGIN_BONUS")) {
                        loginBonus.add(key);
                    } else if (type.equals("SKILL_FORGET")) {
                        skillForget.add(key);
                    } else if (type.equals("QUEST") && !boards.isEmpty()) {
                        String board = optionalReference(params.get("boardId"));
                        if (board == null) board = reference(params.get("questBoardId"));
                        if (!boards.containsKey(board)) throw new IOException("NPC の受付板が未定義です: " + board);
                        receptions.putIfAbsent(key, board);
                    } else if (type.equals("SHOP")) {
                        String shop = reference(params.get("shopId"));
                        if (!shops.isEmpty() && !shops.containsKey(shop))
                            throw new IOException("NPC のショップが未定義です: " + shop);
                        economy.putIfAbsent(key, new EconomyNpc(EconomyNpcType.SHOP, shop));
                    } else if (type.equals("SELL") || type.equals("MARKET")) {
                        economy.putIfAbsent(key, new EconomyNpc(EconomyNpcType.valueOf(type), null));
                    }
                }
            }
        }
        return new NpcMenus(receptions, economy, Set.copyOf(loginBonus), Set.copyOf(skillForget),
                Collections.unmodifiableMap(npcs));
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String optionalText(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        String text = element.getAsString().trim();
        return text.isEmpty() ? null : text;
    }

    private static String requiredText(JsonObject object, String key) throws IOException {
        String value = optionalText(object.get(key));
        if (value == null) throw new IOException("必須のマスター項目がありません: " + key);
        return value;
    }

    private static String reference(JsonElement value) throws IOException {
        String id = optionalReference(value);
        if (id == null) throw new IOException("マスター参照が空です");
        return id;
    }

    private static String optionalReference(JsonElement value) {
        if (value != null && value.isJsonObject()) value = value.getAsJsonObject().get("ref");
        String text = optionalText(value);
        if (text == null) return null;
        String id = text.substring(text.indexOf(':') + 1).trim();
        return id.isEmpty() ? null : id;
    }

    private static void requireV1(JsonObject object) throws IOException {
        if (object == null || !object.has("schemaVersion") || object.get("schemaVersion").getAsInt() != 1)
            throw new IOException("未対応のマスタースキーマです");
    }

    private static void putById(Map<String,JsonObject> target, JsonObject row, String type) throws IOException {
        String id = requiredText(row, "id");
        if (target.putIfAbsent(id, row) != null) throw new IOException(type + " の ID が重複しています: " + id);
    }

    /**
     * 従来の JSON 取得は防御的コピーを返す。読み取り専用参照には `*ReadOnly` 系 API と世代キャッシュを使う。
     * 1回のゲーム処理では同じ Snapshot を使い続けられる。
     */
    public static final class Snapshot {
        private static final Object NULL_SENTINEL = new Object();
        private final String revision, generation;
        private final Map<String,JsonObject> classes, items, skills, quests, boards, enchants, shops, recipes, sets;
        private final Map<String,ReadOnlyJsonObject> classViews, itemViews, skillViews, questViews, boardViews,
                enchantViews, shopViews, recipeViews, setViews, gatheringViews, gatheringSpawnerViews, npcViews;
        private final Map<String, ProgressionPreset> progressionPresets;
        private final NpcMenus menus;
        private final Map<String, JsonObject> gathering, gatheringSpawners;
        private final ConcurrentHashMap<CacheKey<?>, Object> cache = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<CacheKey<?>, ConcurrentHashMap<String, Object>> idCache = new ConcurrentHashMap<>();
        // 候補の準備中は未設定。公開前にだけ書込でき、利用側は MasterData.snapshot() から取得する。
        private Attachment<?> attachment;

        private Snapshot(String revision, String generation, Map<String,JsonObject> classes, Map<String,JsonObject> items,
                         Map<String,JsonObject> skills, Map<String,JsonObject> quests, Map<String,JsonObject> boards,
                         Map<String,JsonObject> enchants, Map<String,JsonObject> shops,
                         Map<String,JsonObject> recipes, NpcMenus menus,
                         Map<String, JsonObject> gathering, Map<String, JsonObject> gatheringSpawners,
                         Map<String, JsonObject> sets, Map<String, ProgressionPreset> progressionPresets) {
            this.progressionPresets = Map.copyOf(progressionPresets);
            this.revision = revision;
            this.generation = generation;
            this.classes = classes;
            this.items = items;
            this.skills = skills;
            this.quests = quests;
            this.boards = boards;
            this.enchants = enchants;
            this.shops = shops;
            this.recipes = recipes;
            this.menus = menus;
            this.gathering = gathering;
            this.gatheringSpawners = gatheringSpawners;
            this.sets = sets;
            this.classViews = wrap(classes);
            this.itemViews = wrap(items);
            this.skillViews = wrap(skills);
            this.questViews = wrap(quests);
            this.boardViews = wrap(boards);
            this.enchantViews = wrap(enchants);
            this.shopViews = wrap(shops);
            this.recipeViews = wrap(recipes);
            this.setViews = wrap(sets);
            this.gatheringViews = wrap(gathering);
            this.gatheringSpawnerViews = wrap(gatheringSpawners);
            this.npcViews = menus == null ? Map.of() : wrap(menus.npcs());
        }

        private void install(Attachment<?> prepared) {
            if (attachment != null) throw new IllegalStateException("マスターの追加データは取替できません");
            attachment = Objects.requireNonNull(prepared);
        }

        public <T> Optional<T> attachment(AttachmentKey<T> key) {
            Objects.requireNonNull(key);
            var prepared = attachment;
            return prepared != null && prepared.key() == key
                    ? Optional.of(key.type.cast(prepared.value())) : Optional.empty();
        }

        /**
         * このスナップショット世代に紐付いた派生データをキャッシュする。
         * 計算関数は純粋関数（副作用なし・再入安全）で、戻り値は不変またはスレッドセーフであること。
         * {@code null} 結果もキャッシュされる。
         */
        public <T> T computeCached(CacheKey<T> key, Function<? super Snapshot, ? extends T> loader) {
            Objects.requireNonNull(key);
            Objects.requireNonNull(loader);
            Object cached = cache.get(key);
            if (cached != null) return cached == NULL_SENTINEL ? null : key.type.cast(cached);
            T computed = loader.apply(this);
            Object value = computed == null ? NULL_SENTINEL : key.type.cast(computed);
            Object previous = cache.putIfAbsent(key, value);
            if (previous != null) return previous == NULL_SENTINEL ? null : key.type.cast(previous);
            return computed;
        }

        /**
         * このスナップショット世代に紐付いた ID 単位の派生データをキャッシュする。
         * 計算関数は純粋関数（副作用なし・再入安全）で、戻り値は不変またはスレッドセーフであること。
         * {@code null} 結果もキャッシュされるため、未検証の任意 ID を渡す呼び出し元では先に存在確認を行うこと。
         */
        public <T> T computeCached(CacheKey<T> key, String id, BiFunction<? super Snapshot, String, ? extends T> loader) {
            Objects.requireNonNull(key);
            Objects.requireNonNull(id);
            Objects.requireNonNull(loader);
            ConcurrentHashMap<String, Object> byId = idCache.get(key);
            if (byId == null) {
                var created = new ConcurrentHashMap<String, Object>();
                var previous = idCache.putIfAbsent(key, created);
                byId = previous != null ? previous : created;
            }
            Object cached = byId.get(id);
            if (cached != null) return cached == NULL_SENTINEL ? null : key.type.cast(cached);
            T computed = loader.apply(this, id);
            Object value = computed == null ? NULL_SENTINEL : key.type.cast(computed);
            Object previous = byId.putIfAbsent(id, value);
            if (previous != null) return previous == NULL_SENTINEL ? null : key.type.cast(previous);
            return computed;
        }

        public String revision() { return revision; }
        public String generation() { return generation; }
        public Map<String, ProgressionPreset> progressionPresets() { return progressionPresets; }
        public int classCount() { return classes.size(); }
        public int itemCount() { return items.size(); }
        public int skillCount() { return skills.size(); }
        public int questCount() { return quests.size(); }
        public int boardCount() { return boards.size(); }
        public Map<String,JsonObject> classes() { return copies(classes); }
        public Map<String,JsonObject> items() { return copies(items); }
        public Map<String,JsonObject> skills() { return copies(skills); }
        public Map<String,JsonObject> quests() { return copies(quests); }
        public Map<String,JsonObject> questBoards() { return copies(boards); }
        public Map<String,JsonObject> shops() { return copies(shops); }
        public Map<String,JsonObject> shopRecipes() { return copies(recipes); }
        public Map<String, JsonObject> gathering() { return copies(gathering); }
        public Map<String, JsonObject> gatheringSpawners() { return copies(gatheringSpawners); }
        public Map<String,ReadOnlyJsonObject> classesReadOnly() { return classViews; }
        public Map<String,ReadOnlyJsonObject> itemsReadOnly() { return itemViews; }
        public Map<String,ReadOnlyJsonObject> skillsReadOnly() { return skillViews; }
        public Map<String,ReadOnlyJsonObject> questsReadOnly() { return questViews; }
        public Map<String,ReadOnlyJsonObject> questBoardsReadOnly() { return boardViews; }
        public Map<String,ReadOnlyJsonObject> shopsReadOnly() { return shopViews; }
        public Map<String,ReadOnlyJsonObject> shopRecipesReadOnly() { return recipeViews; }
        public Map<String,ReadOnlyJsonObject> gatheringReadOnly() { return gatheringViews; }
        public Map<String,ReadOnlyJsonObject> gatheringSpawnersReadOnly() { return gatheringSpawnerViews; }
        public Map<String,ReadOnlyJsonObject> equipmentSetsReadOnly() { return setViews; }
        public JsonObject characterClass(String id) { return copy(classes.get(id)); }
        public JsonObject item(String id) { return copy(items.get(id)); }
        public JsonObject equipmentSet(String id) { return copy(sets.get(id)); }
        public JsonObject skill(String id) { return copy(skills.get(id)); }
        public JsonObject quest(String id) { return copy(quests.get(id)); }
        public JsonObject questBoard(String id) { return copy(boards.get(id)); }
        public JsonObject npc(String id) { return id == null ? null : copy(menus.npcs().get(id)); }
        public JsonObject enchant(String id) { return id == null ? null : copy(enchants.get(id.toLowerCase(Locale.ROOT))); }
        public ReadOnlyJsonObject characterClassReadOnly(String id) { return id == null ? null : classViews.get(id); }
        public ReadOnlyJsonObject itemReadOnly(String id) { return id == null ? null : itemViews.get(id); }
        public ReadOnlyJsonObject equipmentSetReadOnly(String id) { return id == null ? null : setViews.get(id); }
        public ReadOnlyJsonObject skillReadOnly(String id) { return id == null ? null : skillViews.get(id); }
        public ReadOnlyJsonObject questReadOnly(String id) { return id == null ? null : questViews.get(id); }
        public ReadOnlyJsonObject questBoardReadOnly(String id) { return id == null ? null : boardViews.get(id); }
        public ReadOnlyJsonObject npcReadOnly(String id) { return id == null ? null : npcViews.get(id); }
        public ReadOnlyJsonObject enchantReadOnly(String id) {
            return id == null ? null : enchantViews.get(id.toLowerCase(Locale.ROOT));
        }

        public String boardForNpc(String template, String click) {
            return menus.receptions().get(new NpcClick(template, click));
        }

        public EconomyNpc economyForNpc(String template, String click) {
            return menus.economy().get(new NpcClick(template, click));
        }

        public boolean loginBonusForNpc(String template, String click) {
            return menus.loginBonus().contains(new NpcClick(template, click));
        }

        public boolean skillForgetForNpc(String template, String click) {
            return menus.skillForget().contains(new NpcClick(template, click));
        }

        public String boardForNpc(String template) {
            String right = boardForNpc(template, "rightClick");
            return right != null ? right : boardForNpc(template, "leftClick");
        }

        private static JsonObject copy(JsonObject value) {
            return value == null ? null : value.deepCopy();
        }

        private static Map<String,JsonObject> copies(Map<String,JsonObject> source) {
            Map<String,JsonObject> result = new LinkedHashMap<>();
            source.forEach((key, value) -> result.put(key, value.deepCopy()));
            return Collections.unmodifiableMap(result);
        }

        private static Map<String, ReadOnlyJsonObject> wrap(Map<String, JsonObject> source) {
            if (source == null || source.isEmpty()) return Map.of();
            Map<String, ReadOnlyJsonObject> result = new LinkedHashMap<>(Math.max(16, (int) (source.size() / 0.75f) + 1));
            source.forEach((key, value) -> {
                if (value != null) result.put(key, new ReadOnlyJsonObject(value));
            });
            return Collections.unmodifiableMap(result);
        }
    }
}
