package dev.astralrecord.server.feature.quest.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Function;

public final class QuestCatalog {
    public record Objective(String id, String type, String target, String label, int amount, Integer level) {}
    public record Item(String id, String name, int amount, boolean consume) {}
    public record Quest(String id, String name, List<String> description, String icon, String repeat, long cooldown,
                 String completion, String npc, List<Objective> objectives, List<Item> requirements,
                 long exp, long gold, List<Item> rewards) {
        public boolean hasRewards() { return exp > 0 || gold > 0 || !rewards.isEmpty(); }
    }
    public record Entry(String quest, int page, int slot) {}
    public record Board(String id, String name, List<Entry> entries) {}
    final Map<String,Quest> quests = new LinkedHashMap<>();
    final Map<String,Board> boards = new LinkedHashMap<>();
    private final BiPredicate<String,String> hasBoard;

    public Quest quest(String id) { return quests.get(id); }
    public Board board(String id) { return boards.get(id); }


    QuestCatalog(Map<String,JsonObject> questDefinitions, Map<String,JsonObject> boardDefinitions,
                 BiPredicate<String,String> hasBoard, Function<String,JsonObject> itemById) {
        this.hasBoard = hasBoard;
        questDefinitions.forEach((id, data) -> {
            List<Objective> objectives = new ArrayList<>();
            for (JsonElement element : array(data, "objectives")) {
                JsonObject row = element.getAsJsonObject();
                String type = text(row, "type", "").trim().toUpperCase(Locale.ROOT), target = ref(row.get("targetId"));
                if (!List.of("KILL_MOB","GATHERING").contains(type) || target.isBlank()) return;
                String objectiveId = text(row, "id", type.toLowerCase(java.util.Locale.ROOT) + "_" + target);
                Integer level = row.has("level") && !row.get("level").isJsonNull() ? row.get("level").getAsInt() : null;
                objectives.add(new Objective(objectiveId, type, target, text(row,"label",target),
                        Math.max(1, number(row,"amount",1)), level));
            }
            if (objectives.isEmpty()) return;
            JsonObject repeat = object(data, "repeat"), completion = object(data, "completion"), rewards = object(data, "rewards");
            List<String> description = new ArrayList<>();
            array(data,"description").forEach(v -> description.add(v.getAsString()));
            quests.put(id, new Quest(id, text(data,"name",id), List.copyOf(description), text(data,"icon","PAPER"),
                    repeatMode(repeat), Math.max(0,number(repeat,"cooldownSeconds",0)),
                    "AUTO".equalsIgnoreCase(text(completion,"mode","NPC")) ? "AUTO" : "NPC", ref(completion.get("turnInNpcId")), List.copyOf(objectives),
                    items(object(data,"acceptRequirements"),itemById), number(rewards,"exp",0),
                    rewards.has("gold") ? rewards.get("gold").getAsLong() : 0, items(rewards,itemById)));
        });
        boardDefinitions.forEach((id, data) -> {
            List<Entry> entries = new ArrayList<>();
            for (JsonElement element : array(data,"quests")) {
                JsonObject row = element.getAsJsonObject();
                String quest = ref(row.get("questId"));
                if (!quests.containsKey(quest)) continue;
                int slot = number(row,"slot",row.has("row") && row.has("column")
                        ? (number(row,"row",1)-1)*7+number(row,"column",1)-1 : -1);
                entries.add(new Entry(quest, Math.max(1,number(row,"page",1)), slot));
            }
            boards.put(id,new Board(id,text(data,"name",id),List.copyOf(entries)));
        });
    }

    private static String repeatMode(JsonObject repeat) {
        String mode = text(repeat,"mode","ONCE").trim().toUpperCase(Locale.ROOT);
        return "COOLDOWN".equals(mode) || "REPEATABLE".equals(mode) ? mode : "ONCE";
    }

    boolean offers(String npc, String board, String quest) {
        Board definition = boards.get(board);
        return definition != null && npc != null && hasBoard.test(npc,board)
                && definition.entries.stream().anyMatch(e -> e.quest.equals(quest));
    }
    private static List<Item> items(JsonObject data, Function<String,JsonObject> byId) {
        List<Item> result = new ArrayList<>();
        for (JsonElement element : array(data,"items")) {
            JsonObject row = element.getAsJsonObject();
            String id = ref(row.get("itemId"));
            if (id.isBlank()) throw new IllegalArgumentException("クエストのアイテムIDがありません。");
            JsonObject master = byId.apply(id);
            result.add(new Item(id, master == null ? id : text(master,"name",id), Math.max(1,number(row,"amount",1)),
                    row.has("consume") && row.get("consume").getAsBoolean()));
        }
        return List.copyOf(result);
    }
    static String ref(JsonElement value) {
        if (value == null || value.isJsonNull()) return "";
        if (value.isJsonObject()) return ref(value.getAsJsonObject().get("ref"));
        String s = value.getAsString().trim();
        return s.substring(s.indexOf(':') + 1).trim();
    }
    static String text(JsonObject obj, String key, String fallback) {
        JsonElement v = obj.get(key);
        return v == null || v.isJsonNull() ? fallback : v.getAsString();
    }
    private static int number(JsonObject obj, String key, int fallback) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsInt() : fallback;
    }
    private static JsonObject object(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonObject() ? obj.getAsJsonObject(key) : new JsonObject();
    }
    private static JsonArray array(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonArray() ? obj.getAsJsonArray(key) : new JsonArray();
    }
}
