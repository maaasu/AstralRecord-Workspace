package dev.astralrecord.server.infrastructure.api;

import static dev.astralrecord.server.feature.account.character.CharacterLoad.Status.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterLoad;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.player.status.CharacterCombat;
import dev.astralrecord.server.feature.player.status.CharacterHealth;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.*;

final class CharacterLoader {
    interface Reader { JsonElement read(String path, boolean allowMissing) throws IOException; }
    record Selection(CharacterLoad.Status status, JsonObject account) {}
    private final Reader api;
    private final MasterData.Snapshot masters;
    private final Map<String, JsonObject> items = new HashMap<>();
    private final Map<UUID, JsonObject> equipment = new HashMap<>();

    CharacterLoader(Reader api, MasterData.Snapshot masters) { this.api = api; this.masters = masters; }

    /** Paperは選択IDを優先し、消失していれば本人の最初のactiveスロットを使用する。 */
    Selection select(UUID userId) throws IOException {
        JsonElement raw = api.read("User/" + userId, true);
        if (raw == null) return new Selection(USER_NOT_FOUND, null);
        var user = raw.getAsJsonObject();
        if (!matches(user, "uuid", userId)) return new Selection(OWNER_MISMATCH, null);
        if (user.get("isDeleted").getAsBoolean()) return new Selection(USER_NOT_FOUND, null);
        String wanted = text(user, "accountId");
        JsonObject active = null, selected = null;
        for (var element : api.read("Account?user_id=" + userId, false).getAsJsonArray()) {
            var account = element.getAsJsonObject();
            if (!matches(account, "userId", userId)) return new Selection(OWNER_MISMATCH, null);
            if (account.get("isDeleted").getAsBoolean()) continue;
            if (account.get("uuid").getAsString().equalsIgnoreCase(wanted)) selected = account;
            if (account.get("isActive").getAsBoolean() &&
                    (active == null || account.get("slotIndex").getAsInt() < active.get("slotIndex").getAsInt())) active = account;
        }
        if (selected != null) return new Selection(READY, selected);
        if (active != null) return new Selection(READY, active);
        return new Selection(wanted == null ? NO_SELECTION : SELECTED_UNAVAILABLE, null);
    }

    CharacterLoad load(UUID playerId) throws IOException {
        Selection selection = select(playerId);
        var a = selection.account();
        if (a == null) return new CharacterLoad(selection.status(), null);
        UUID id = UUID.fromString(a.get("uuid").getAsString());
        String classId = text(a, "classId");
        int level = a.get("level").getAsInt();
        int classLevel = a.get("classLevel").getAsInt();
        int mode = a.get("mode").getAsInt();
        JsonObject clazz = masters.characterClass(classId);
        if (clazz == null || !clazz.get("id").equals(a.get("classId"))) throw new IOException("職業マスターが一致しません");
        Map<String, Double> bonuses = new HashMap<>();
        addStats(bonuses, clazz, "baseStats", 1);
        JsonElement maximumLevel = clazz.get("maxLevel");
        int maxClassLevel = maximumLevel == null || maximumLevel.isJsonNull() ? 100 : maximumLevel.getAsInt();
        int levelForGrowth = Math.clamp(classLevel, 1, Math.max(1, maxClassLevel));
        addStats(bonuses, clazz, "growthPerLevel", levelForGrowth - 1);

        var entries = new ArrayList<CharacterState.Entry>();
        var hotbar = new HashMap<Integer, CharacterState.Item>();
        var hotbarEquipment = new HashMap<Integer, JsonObject>();
        var worn = new ArrayList<CharacterState.Equipped>();
        boolean gameplay = mode == 0;
        for (var raw : api.read("Inventory?account_id=" + id, false).getAsJsonArray()) {
            JsonObject inv = raw.getAsJsonObject();
            requireOwner(inv, id);
            if (inv.get("isDeleted").getAsBoolean() || !inv.get("isEnabled").getAsBoolean() ||
                    !"GAME".equals(text(inv, "inventoryProfile"))) continue;
            String type = text(inv, "inventoryType");
            UUID inventoryId = UUID.fromString(text(inv, "inventoryId"));
            for (var element : api.read("Inventory/" + inventoryId + "/entries", false).getAsJsonArray()) {
                var e = element.getAsJsonObject();
                if (!matches(e, "inventoryId", inventoryId)) throw new IOException("所持品の所属が一致しません");
                if (e.get("isDeleted").getAsBoolean()) continue;
                Integer slot = e.get("slotIndex").isJsonNull() ? null : e.get("slotIndex").getAsInt();
                String iid = text(e, "itemId"), instance = text(e, "instanceId");
                var entry = new CharacterState.Entry(type, slot, iid, text(e, "itemCategory"), e.get("quantity").getAsLong(),
                        instance == null ? null : UUID.fromString(instance));
                entries.add(entry);
                if (!gameplay || !"HOTBAR".equals(type) || slot == null || slot < 1 || slot > 10) continue;
                if ("EQUIPMENT".equalsIgnoreCase(text(e, "instanceType")) && entry.instanceId() != null) {
                    var eq = instance(id, entry.instanceId());
                    iid = text(eq, "itemId");
                    hotbarEquipment.put(slot, eq);
                }
                if (iid != null && hotbar.put(slot,
                        item(iid, entry.quantity(), entry.instanceId(), hotbarEquipment.get(slot), text(e, "metadataJson"))) != null) {
                    throw new IOException("ホットバーのスロットが重複しています");
                }
            }
        }
        for (var raw : api.read("equipment/loadouts?account_id=" + id + "&loadout_profile=GAME", false).getAsJsonArray()) {
            var loadout = raw.getAsJsonObject();
            requireOwner(loadout, id);
            if (!loadout.get("isActive").getAsBoolean() || loadout.get("isDeleted").getAsBoolean()) continue;
            for (var element : loadout.getAsJsonArray("slots")) {
                var slot = element.getAsJsonObject();
                if (slot.get("isDeleted").getAsBoolean()) continue;
                if (!slot.get("equipmentLoadoutId").equals(loadout.get("equipmentLoadoutId"))) throw new IOException("装備枠の所属が一致しません");
                UUID equipId = UUID.fromString(text(slot, "equipmentInstanceId"));
                var eq = instance(id, equipId);
                worn.add(new CharacterState.Equipped(text(slot, "slotType"), slot.get("slotIndex").getAsInt(),
                        item(text(eq, "itemId"), 1, equipId, null, null), eq.deepCopy()));
            }
        }
        var skills = readSkills(api, id);
        var wornInstances = worn.stream().map(slot -> equipment.get(slot.item().instanceId())).toList();
        var health = CharacterHealth.calculate(mode, level, classId, classLevel, bonuses, wornInstances, hotbarEquipment,
                itemId -> items.computeIfAbsent(itemId, masters::item), masters::equipmentSet);
        // 装備一個体の所持行だけを攻撃元とし、表示できなかった保存値や副手を除く。
        var mainHand = new HashMap<Integer, JsonObject>();
        hotbarEquipment.forEach((slot, instance) -> {
            CharacterState.Item projected = hotbar.get(slot);
            if (slot <= 9 && projected != null && projected.quantity() == 1) mainHand.put(slot, instance);
        });
        var combat = CharacterCombat.calculate(mode, level, classId, classLevel, bonuses, wornInstances, mainHand,
                itemId -> items.computeIfAbsent(itemId, masters::item));
        var state = new CharacterState(playerId, id, text(a, "accountName"), a.get("slotIndex").getAsInt(), mode,
                level, a.get("totalExperience").getAsLong(), classId,
                text(clazz,"name"), classLevel, a.get("classExperience").getAsLong(),
                a.get("controlsVersion").getAsInt(), a.get("selectedHotbarSlot").getAsInt(), a.get("viewYaw").getAsFloat(), a.get("viewPitch").getAsFloat(),
                text(a,"rebirthOriginalLevel") != null && a.get("rebirthOriginalLevel").getAsInt() > a.get("level").getAsInt(),
                bonuses, entries, hotbar, worn, skills, health, combat);
        return new CharacterLoad(READY, state);
    }

    static List<CharacterState.Skill> readSkills(Reader api, UUID accountId) throws IOException {
        var response = api.read("account-skills/" + accountId, true);
        if (response == null) return List.of();
        var skills = new ArrayList<CharacterState.Skill>();
        var learnedIds = new HashSet<UUID>();
        for (var element : response.getAsJsonArray()) {
            var skill = element.getAsJsonObject();
            requireOwner(skill, accountId);
            UUID learnedId = UUID.fromString(text(skill, "learnedSkillId"));
            int version = skill.has("version") ? skill.get("version").getAsInt() : 0;
            int level = skill.get("level").getAsInt();
            String id = text(skill, "skillId");
            if (!learnedIds.add(learnedId) || version < 0 || level < 1 || id == null || id.isBlank()) {
                throw new IOException("習得スキル個体が不正です");
            }
            var sigils = new ArrayList<CharacterState.Sigil>();
            if (skill.get("sigils") instanceof JsonArray attached) {
                for (var entry : attached) {
                    var sigil = entry.getAsJsonObject();
                    sigils.add(new CharacterState.Sigil(UUID.fromString(text(sigil, "learnedSkillSigilId")),
                            text(sigil, "sigilId"), text(sigil, "equipGroupId"), sigil.get("slotIndex").getAsInt()));
                }
            }
            skills.add(new CharacterState.Skill(id, level, learnedId, version, sigils));
        }
        return List.copyOf(skills);
    }

    private static void addStats(Map<String, Double> stats, JsonObject clazz, String key, int factor) {
        for (var value : clazz.getAsJsonArray(key)) {
            var s = value.getAsJsonObject();
            stats.merge(text(s,"status"), factor * s.get("value").getAsDouble(), Double::sum);
        }
    }

    private JsonObject instance(UUID owner, UUID id) throws IOException {
        if (equipment.containsKey(id)) return equipment.get(id);
        var result = api.read("equipment/instances/" + id, false).getAsJsonObject();
        requireOwner(result, owner);
        if (!matches(result, "equipmentInstanceId", id)) throw new IOException("装備個体が一致しません");
        equipment.put(id, result);
        return result;
    }

    private CharacterState.Item item(String id, long count, UUID instanceId, JsonObject instance, String metadata) throws IOException {
        var m = items.get(id);
        if (m == null) {
            m = masters.item(id);
            if (m == null || !id.equals(text(m, "id"))) throw new IOException("アイテムマスターが一致しません");
            items.put(id, m);
        }
        return new CharacterState.Item(id, text(m, "name"), count, ItemAppearance.from(m), instanceId, instance, metadata);
    }

    private static void requireOwner(JsonObject json, UUID owner) throws IOException {
        if (!matches(json, "accountId", owner)) throw new IOException("キャラクターの所有データが一致しません");
    }
    private static boolean matches(JsonObject value, String key, UUID id) { return id.toString().equalsIgnoreCase(text(value,key)); }
    private static String text(JsonObject value, String key) {
        var field = value.get(key);
        return field == null || field.isJsonNull() ? null : field.getAsString();
    }
}
