package dev.astralrecord.server.feature.quest.guide;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Paper と同じ章マスター、完了行、達成報酬メールを使う。進行の API 呼び出しは接続キュー上で行う。 */
public final class GuideService {
    private static final List<String> CHAPTER_IDS = List.of(
            "beginner_onboarding", "beginner_grassboar_hunt", "beginner_weapon_care",
            "beginner_skill_tree", "beginner_weapon_crafting", "beginner_class_change",
            "beginner_moss_tomb_ruins", "beginner_savanna_frontier", "beginner_sand_crypt");
    private static final Key GUIDE_OPENED = new Key(CHAPTER_IDS.getFirst(), "open_guide");
    private static final Key ASTRAL_EDGE_BOUND = new Key(CHAPTER_IDS.get(1), "bind_astral_edge");
    private static final List<TutorialRequirement> TUTORIAL_REQUIREMENTS = List.of(
            new TutorialRequirement("open_menu", "MAIN_MENU_OPENED"),
            new TutorialRequirement("receive_welcome_mail", "MAIL_RECEIVED", "welcome_mail"),
            new TutorialRequirement("open_initial_bundle", "BUNDLE_OPENED", "50a00001"),
            new TutorialRequirement("buy_starter_weapon", "SHOP_PURCHASED", "nox_weapon"),
            new TutorialRequirement("equip_starter_weapon", "ITEM_EQUIPPED", "20a00001"),
            new TutorialRequirement("defeat_grassboar", "MOB_DEFEATED", "midgard_grassboar", "arneria_nightbone"));
    private static final TutorialRequirement LEGACY_TUTORIAL_HUNT =
            new TutorialRequirement("defeat_grassboar", "MOB_DEFEATED", "midgard_grassboar");
    private static final Duration CACHE_TIME = Duration.ofMinutes(1);

    @FunctionalInterface
    public interface Requests {
        JsonElement request(String method, String path, JsonObject body) throws IOException;
    }

    public record Context(UUID playerId, UUID accountId, String language) {}

    public record Signal(String type, String targetId, Integer level) {
        public Signal(String type, String targetId) { this(type, targetId, null); }

        public Signal {
            type = Objects.requireNonNull(type).strip().toUpperCase(Locale.ROOT);
            targetId = targetId == null ? "" : targetId.strip().toLowerCase(Locale.ROOT);
        }
    }

    record Action(String type, String target, String description) {}
    record Step(String id, String text, List<String> details, Condition condition, Action action) {}
    record Condition(String type, Set<String> targets, Integer level) {
        boolean matches(Signal signal) {
            return type.equals(signal.type())
                    && (targets.isEmpty() || targets.contains(signal.targetId()))
                    && (level == null || level.equals(signal.level()));
        }
    }
    record Chapter(int number, String id, String title, String icon, String summary, List<Step> steps, Rewards rewards) {}
    record RewardItem(String id, String category, int amount) {}
    record Rewards(int gold, List<RewardItem> items) {
        boolean configured() { return gold > 0 || !items.isEmpty(); }

        JsonObject expected() {
            var result = new JsonObject();
            result.addProperty("gold", gold);
            var entries = new JsonArray();
            for (RewardItem reward : items) {
                var item = new JsonObject();
                item.addProperty("itemId", reward.id());
                item.addProperty("category", reward.category());
                item.addProperty("amount", reward.amount());
                entries.add(item);
            }
            result.add("items", entries);
            return result;
        }
    }

    record Key(String guideId, String stepId) {}
    private record TutorialRequirement(String id, Condition condition) {
        TutorialRequirement(String id, String type, String... targets) {
            this(id, new Condition(type, Set.of(targets), null));
        }

        boolean matches(Step step) {
            return id.equals(step.id()) && condition.equals(step.condition());
        }
    }
    record ChapterView(Chapter chapter, Set<String> completed, boolean rewardSent) {
        Step next() {
            return chapter.steps().stream().filter(step -> !completed.contains(step.id())).findFirst().orElse(null);
        }
    }
    record View(List<ChapterView> chapters) {
        ChapterView nextChapter() {
            for (ChapterView chapter : chapters) {
                if (chapter.next() != null) return chapter;
            }
            return null;
        }

        Step next() {
            ChapterView chapter = nextChapter();
            return chapter == null ? null : chapter.next();
        }
    }
    record Update(View view, List<Step> newlyCompleted, List<Chapter> rewardsSent, IOException rewardFailure,
                  Set<Key> completed) {
        boolean retryRewards() { return rewardFailure != null; }
    }
    record Reminder(boolean showLink, ChapterView nextChapter) {}
    private record Catalogue(List<Chapter> chapters, Instant expiresAt) {}

    static final class Progress {
        final UUID accountId;
        final Set<Key> completed = new HashSet<>();
        final Set<String> delivered = new HashSet<>();
        final List<Step> announcements = new ArrayList<>();
        final Set<Signal> learnedAndBound = new LinkedHashSet<>();
        boolean loaded;

        Progress(UUID accountId) { this.accountId = accountId; }
    }

    private final Requests requests;
    private final GuideReminderDefinitions publishedDefinitions;
    private volatile Catalogue cached;

    public GuideService(Requests requests) {
        this(requests, null);
    }

    public GuideService(Requests requests, GuideReminderDefinitions publishedDefinitions) {
        this.requests = Objects.requireNonNull(requests);
        this.publishedDefinitions = publishedDefinitions;
    }

    /** カタログ取得後は対象外のイベントを接続キューに入れない。 */
    boolean tracks(Signal signal) {
        var latest = publishedDefinitions == null ? null : publishedDefinitions.current();
        var legacy = cached;
        List<Chapter> chapters = publishedDefinitions != null
                ? latest == null ? null : latest.chapters()
                : legacy == null || !Instant.now().isBefore(legacy.expiresAt()) ? null : legacy.chapters();
        return switch (signal.type()) {
            case "PLAYER_LOGGED_IN", "GUIDE_OPENED", "SKILL_UNBOUND", "PASSIVE_SKILL_UNBOUND" -> true;
            default -> chapters == null || chapters.stream().flatMap(chapter -> chapter.steps().stream()).anyMatch(step ->
                            step.condition().matches(conditionSignal(signal)));
        };
    }

    Update update(Context context, Progress progress, List<Signal> signals, boolean refresh,
                  BooleanSupplier current) throws IOException {
        if (!progress.accountId.equals(context.accountId())) throw new IllegalArgumentException("GUIDE account changed");
        var revision = publishedDefinitions == null ? null : publishedDefinitions.current();
        if (publishedDefinitions != null && revision == null) throw definitionsPending();
        List<Chapter> chapters = revision == null ? catalogue() : revision.chapters();
        BooleanSupplier eligible = revision == null ? current
                : () -> current.getAsBoolean() && publishedDefinitions.current() == revision;
        if (refresh || !progress.loaded) loadProgress(context, progress);
        for (Key key : LegacyGuideProgress.remaining(progress.completed)) {
            if (!eligible.getAsBoolean()) break;
            persist(context, progress, key);
        }
        for (Signal signal : signals) {
            if (!eligible.getAsBoolean()) break;
            rememberSkill(progress, signal);
            if (signal.type().equals("SKILL_CAST")) applySkillState(context, chapters, progress, eligible);
            apply(context, chapters, progress, signal, eligible);
        }
        applySkillState(context, chapters, progress, eligible);
        var rewardsSent = new ArrayList<Chapter>();
        IOException rewardFailure = null;
        for (Chapter chapter : chapters) {
            if (!eligible.getAsBoolean()) break;
            if (!chapter.rewards().configured() || !completed(chapter, progress.completed)
                    || progress.delivered.contains(chapter.id())) continue;
            try {
                if (deliver(context, progress, chapter, eligible)) rewardsSent.add(chapter);
            } catch (IOException unavailable) {
                ServerExceptions.report("GuideService#update", unavailable);
                if (rewardFailure == null) rewardFailure = unavailable;
            }
        }
        if (revision != null && publishedDefinitions.current() != revision) throw definitionsPending();
        List<Step> completedNow = List.copyOf(progress.announcements);
        progress.announcements.clear();
        Set<Key> completedKeys = Set.copyOf(progress.completed);
        return new Update(view(chapters, completedKeys, progress.delivered), completedNow, List.copyOf(rewardsSent),
                rewardFailure, completedKeys);
    }

    private static IOException definitionsPending() {
        return new IOException("公開中のマスターに対応するガイド定義を確認中です。");
    }

    /** 公開中のマスターと読込済みの進行から定期通知を判定する。 */
    static Reminder reminder(List<Chapter> chapters, Set<Key> completedKeys, boolean opened) {
        boolean showLink = !opened && !completedKeys.contains(GUIDE_OPENED)
                && (hasIncompleteGuide(chapters, completedKeys) || tutorialCompleted(chapters, completedKeys));
        return new Reminder(showLink, view(chapters, completedKeys, Set.of()).nextChapter());
    }

    private static boolean hasIncompleteGuide(List<Chapter> chapters, Set<Key> completedKeys) {
        // Paper の導線通知では、第7章以降は解放されてから未完了ガイドに数える。
        return chapters.stream().anyMatch(chapter -> !completed(chapter, completedKeys)
                && (chapter.number() < 7 || unlocked(chapters, completedKeys, chapter.number())));
    }

    private static boolean tutorialCompleted(List<Chapter> chapters, Set<Key> completedKeys) {
        for (Chapter chapter : chapters) {
            if (chapter.number() != 1 || chapter.steps().size() != TUTORIAL_REQUIREMENTS.size()) continue;
            for (int index = 0; index < TUTORIAL_REQUIREMENTS.size(); index++) {
                Step step = chapter.steps().get(index);
                var requirement = TUTORIAL_REQUIREMENTS.get(index);
                if (!requirement.matches(step) && !(requirement.id().equals(LEGACY_TUTORIAL_HUNT.id())
                        && LEGACY_TUTORIAL_HUNT.matches(step))) return false;
            }
            return completed(chapter, completedKeys);
        }
        return false;
    }

    /** 章の解放後に、先に読み込んだ習得や設定の事実を再評価する。 */
    private void applySkillState(Context context, List<Chapter> chapters, Progress progress,
                                 BooleanSupplier current) throws IOException {
        for (Signal signal : progress.learnedAndBound) {
            if (!current.getAsBoolean()) return;
            apply(context, chapters, progress, signal, current);
        }
    }

    private static void rememberSkill(Progress progress, Signal signal) {
        switch (signal.type()) {
            case "SKILL_LEARNED", "SKILL_BOUND", "PASSIVE_SKILL_BOUND", "SKILLTREE_NODE_UNLOCKED",
                    "SKILLTREE_PP_NODE_UNLOCKED", "SKILLTREE_CP_NODE_UNLOCKED" -> progress.learnedAndBound.add(signal);
            case "SKILL_UNBOUND" -> progress.learnedAndBound.remove(new Signal("SKILL_BOUND", signal.targetId()));
            case "PASSIVE_SKILL_UNBOUND" ->
                    progress.learnedAndBound.remove(new Signal("PASSIVE_SKILL_BOUND", signal.targetId()));
            default -> { }
        }
    }

    private void apply(Context context, List<Chapter> chapters, Progress progress, Signal signal,
                       BooleanSupplier current) throws IOException {
        if (signal.type().equals("GUIDE_OPENED")
                && chapters.stream().anyMatch(chapter -> chapter.number() == 1)) {
            persist(context, progress, GUIDE_OPENED);
        }
        Signal observed = conditionSignal(signal);
        Signal accepted = signal.type().equals("QUEST_COMPLETED") ? new Signal("QUEST_ACCEPTED", signal.targetId()) : null;
        for (Chapter chapter : chapters) {
            if (!eligible(chapters, progress, chapter, signal)) continue;
            for (Step step : chapter.steps()) {
                if (!current.getAsBoolean()) return;
                if (!step.condition().matches(observed)
                        && (accepted == null || !step.condition().matches(accepted))) continue;
                if (persist(context, progress, new Key(chapter.id(), step.id()))) progress.announcements.add(step);
            }
        }
    }

    private static Signal conditionSignal(Signal signal) {
        return switch (signal.type()) {
            case "PASSIVE_SKILL_BOUND" -> new Signal("SKILL_BOUND", signal.targetId());
            case "WEAPON_CARE_ORB_USED" -> new Signal("ORB_USED", signal.targetId());
            default -> signal;
        };
    }

    private static boolean eligible(List<Chapter> chapters, Progress progress, Chapter chapter, Signal signal) {
        return switch (chapter.number()) {
            case 2 -> switch (signal.type()) {
                case "SKILL_CAST" -> completeChapter(chapters, progress.completed, 1)
                        && progress.completed.contains(ASTRAL_EDGE_BOUND);
                case "SKILL_LEARNED" -> completeChapter(chapters, progress.completed, 1);
                case "SKILL_BOUND" -> completeChapter(chapters, progress.completed, 1)
                        && progress.completed.contains(new Key(chapter.id(), "learn_astral_edge"));
                case "PASSIVE_SKILL_BOUND" -> false;
                default -> true;
            };
            case 3 -> !signal.type().equals("ORB_USED");
            case 4 -> unlocked(chapters, progress.completed, 4) && !signal.type().equals("SKILL_BOUND");
            case 5 -> unlocked(chapters, progress.completed, 5);
            case 8 -> unlocked(chapters, progress.completed, 8);
            case 9 -> unlocked(chapters, progress.completed, 9);
            default -> true;
        };
    }

    private static boolean unlocked(List<Chapter> chapters, Set<Key> completedKeys, int number) {
        int firstRequired = number > 2 ? 2 : 1;
        for (int previous = firstRequired; previous < number; previous++) {
            if (!completeChapter(chapters, completedKeys, previous)) return false;
        }
        return true;
    }

    private static boolean completeChapter(List<Chapter> chapters, Set<Key> completedKeys, int number) {
        return chapters.stream().anyMatch(chapter -> chapter.number() == number && completed(chapter, completedKeys));
    }

    private static boolean completed(Chapter chapter, Set<Key> completedKeys) {
        return chapter.steps().stream().allMatch(step -> completedKeys.contains(new Key(chapter.id(), step.id())));
    }

    private static View view(List<Chapter> chapters, Set<Key> completedKeys, Set<String> delivered) {
        var visible = new ArrayList<ChapterView>();
        for (Chapter chapter : chapters) {
            if (!unlocked(chapters, completedKeys, chapter.number())) continue;
            var done = new HashSet<String>();
            for (Step step : chapter.steps()) {
                if (completedKeys.contains(new Key(chapter.id(), step.id()))) done.add(step.id());
            }
            visible.add(new ChapterView(chapter, Set.copyOf(done), delivered.contains(chapter.id())));
        }
        return new View(List.copyOf(visible));
    }

    private List<Chapter> catalogue() throws IOException {
        Catalogue snapshot = cached;
        if (snapshot != null && Instant.now().isBefore(snapshot.expiresAt())) return snapshot.chapters();
        synchronized (this) {
            snapshot = cached;
            if (snapshot != null && Instant.now().isBefore(snapshot.expiresAt())) return snapshot.chapters();
            snapshot = new Catalogue(loadDefinitions(requests), Instant.now().plus(CACHE_TIME));
            cached = snapshot;
            return snapshot.chapters();
        }
    }

    /** 既存のガイド API から章定義を読み込む。 */
    static List<Chapter> loadDefinitions(Requests requests) throws IOException {
        JsonElement response = requests.request("GET", "guide", null);
        try {
            JsonArray data = response.getAsJsonArray();
            var chapters = new ArrayList<Chapter>();
            for (String id : CHAPTER_IDS) {
                for (JsonElement element : data) {
                    JsonObject row = element.getAsJsonObject();
                    if (id.equals(string(row, "id"))) chapters.add(parseChapter(row, chapters, id));
                }
            }
            return List.copyOf(chapters);
        } catch (RuntimeException invalid) {
            throw new IOException("ガイド定義の応答が不正です。", invalid);
        }
    }

    private static Chapter parseChapter(JsonObject row, List<Chapter> found, String id) {
        if (found.stream().anyMatch(chapter -> id.equals(chapter.id())) || row.get("schemaVersion").getAsInt() != 3) {
            throw new IllegalArgumentException("Invalid guide: " + id);
        }
        var stepIds = new HashSet<String>();
        var steps = new ArrayList<Step>();
        for (JsonElement element : row.getAsJsonArray("steps")) {
            JsonObject step = element.getAsJsonObject();
            String stepId = required(step, "id");
            if (!stepIds.add(stepId)) throw new IllegalArgumentException("Duplicate guide step: " + stepId);
            JsonObject rule = step.getAsJsonObject("condition");
            var targets = new HashSet<String>();
            String targetId = string(rule, "targetId");
            if (!targetId.isBlank()) targets.add(targetId.toLowerCase(Locale.ROOT));
            for (String target : strings(rule, "targetIds")) targets.add(target.toLowerCase(Locale.ROOT));
            Integer level = rule.has("level") && !rule.get("level").isJsonNull() ? rule.get("level").getAsInt() : null;
            var condition = new Condition(required(rule, "type").toUpperCase(Locale.ROOT), Set.copyOf(targets), level);
            Action action = null;
            if (step.has("action") && step.get("action").isJsonObject()) {
                JsonObject value = step.getAsJsonObject("action");
                String type = required(value, "type").toUpperCase(Locale.ROOT);
                String target = switch (type) {
                    case "NAVIGATE_NPC" -> required(value, "npcId");
                    case "OPEN_MENU" -> required(value, "menuId");
                    default -> throw new IllegalArgumentException("Invalid guide action: " + type);
                };
                action = new Action(type, target, string(value, "description"));
            }
            steps.add(new Step(stepId, required(step, "text"), strings(step, "details"), condition, action));
        }
        if (steps.isEmpty()) throw new IllegalArgumentException("Empty guide: " + id);
        return new Chapter(CHAPTER_IDS.indexOf(id) + 1, id, required(row, "title"), string(row, "iconMaterial"),
                string(row, "summary"), List.copyOf(steps), rewards(row));
    }

    private static Rewards rewards(JsonObject row) {
        if (!row.has("rewards") || row.get("rewards").isJsonNull()) return new Rewards(0, List.of());
        JsonObject reward = row.getAsJsonObject("rewards");
        int gold = reward.get("gold").getAsInt();
        var items = new ArrayList<RewardItem>();
        for (JsonElement element : reward.getAsJsonArray("items")) {
            JsonObject item = element.getAsJsonObject();
            String id = required(item, "itemId");
            int amount = item.get("amount").getAsInt();
            if (amount <= 0) throw new IllegalArgumentException("Invalid guide reward amount");
            items.add(new RewardItem(id.startsWith("item:") ? id.substring(5) : id, required(item, "category"), amount));
        }
        if (gold < 0) throw new IllegalArgumentException("Invalid guide reward gold");
        return new Rewards(gold, List.copyOf(items));
    }

    private void loadProgress(Context context, Progress progress) throws IOException {
        JsonObject response = object(requests.request("GET", path(context), null));
        checkOwner(context, response);
        try {
            var saved = new HashSet<Key>();
            for (JsonElement element : response.getAsJsonArray("completedSteps")) {
                JsonObject row = element.getAsJsonObject();
                checkOwner(context, row);
                saved.add(new Key(required(row, "guideId"), required(row, "stepId")));
            }
            // 完了行は追加専用。並行した旧サーバーによる追加と、既に確認済みの行を共に保持する。
            progress.completed.addAll(saved);
            progress.loaded = true;
        } catch (RuntimeException invalid) {
            throw new IOException("ガイド進行の応答が不正です。", invalid);
        }
    }

    private boolean persist(Context context, Progress progress, Key key) throws IOException {
        if (progress.completed.contains(key)) return false;
        var body = new JsonObject();
        body.addProperty("guideId", key.guideId());
        body.addProperty("stepId", key.stepId());
        body.addProperty("updatedBy", context.playerId().toString());
        try {
            JsonObject row = object(requests.request("POST", path(context) + "/steps/complete", body));
            checkOwner(context, row);
            if (!key.guideId().equals(string(row, "guideId")) || !key.stepId().equals(string(row, "stepId"))) {
                throw new IOException("ガイド進行の保存応答を確認できませんでした。");
            }
            progress.completed.add(key);
            return true;
        } catch (IOException uncertain) {
            loadProgress(context, progress);
            if (progress.completed.contains(key)) return true;
            throw uncertain;
        }
    }

    private boolean deliver(Context context, Progress progress, Chapter chapter,
                            BooleanSupplier current) throws IOException {
        String endpoint = path(context) + "/guides/" + chapter.id() + "/completion-reward";
        JsonObject status = rewardStatus(context, chapter, requests.request("GET", endpoint, null));
        if (status.get("claimed").getAsBoolean()) {
            progress.delivered.add(chapter.id());
            return false;
        }
        if (!status.get("canClaim").getAsBoolean() || !current.getAsBoolean()) return false;
        var body = new JsonObject();
        body.addProperty("updatedBy", context.playerId().toString());
        body.add("expectedRewards", chapter.rewards().expected());
        try {
            status = rewardStatus(context, chapter, requests.request("POST", endpoint + "/claim", body));
        } catch (IOException uncertain) {
            status = rewardStatus(context, chapter, requests.request("GET", endpoint, null));
            if (!status.get("claimed").getAsBoolean()) throw uncertain;
        }
        if (!status.get("claimed").getAsBoolean()) throw new IOException("ガイド報酬の確定を確認できませんでした。");
        progress.delivered.add(chapter.id());
        return true;
    }

    private static JsonObject rewardStatus(Context context, Chapter chapter, JsonElement result) throws IOException {
        JsonObject status = object(result);
        checkOwner(context, status);
        if (!chapter.id().equals(string(status, "guideId")) || !booleanField(status, "claimed")
                || !booleanField(status, "canClaim")) {
            throw new IOException("ガイド報酬の応答が不正です。");
        }
        return status;
    }

    private static boolean booleanField(JsonObject row, String key) {
        return row.has(key) && row.get(key).isJsonPrimitive() && row.getAsJsonPrimitive(key).isBoolean();
    }

    private static JsonObject object(JsonElement value) throws IOException {
        if (value == null || !value.isJsonObject()) throw new IOException("ガイド API の応答が不正です。");
        return value.getAsJsonObject();
    }

    private static void checkOwner(Context context, JsonObject row) throws IOException {
        if (!context.accountId().toString().equalsIgnoreCase(string(row, "accountId"))) {
            throw new IOException("ガイド API のアカウントが一致しません。");
        }
    }

    private static String path(Context context) { return "account-guide/" + context.accountId(); }

    private static String required(JsonObject object, String key) {
        String value = string(object, key);
        if (value.isBlank()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString().strip() : "";
    }

    private static List<String> strings(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull()) return List.of();
        var result = new ArrayList<String>();
        for (JsonElement element : value.getAsJsonArray()) {
            String text = element.getAsString().strip();
            if (!text.isBlank()) result.add(text);
        }
        return List.copyOf(result);
    }
}
