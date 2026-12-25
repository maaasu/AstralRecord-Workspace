package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedChallenges.CombatRole;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ステラシード挑戦用の敵・ボスマスター一覧キャッシュと、
 * Tier 別のレベル・群れ頭数・個性比率を保ったステータス正規化を担う補助クラス。
 */
final class StellaChallengeScaling {
    record MobSnapshot(Map<String, JsonObject> enemies, List<JsonObject> bosses) {
        boolean usable() {
            return !enemies.isEmpty() && !bosses.isEmpty();
        }
    }

    private final MasterData.Source masterSource;
    private final Object mobCatalogLock = new Object();
    private volatile MobSnapshot mobSnapshot;

    StellaChallengeScaling(MasterData.Source masterSource) {
        this.masterSource = masterSource;
    }

    MobSnapshot loadMobSnapshot() {
        MobSnapshot cached = mobSnapshot;
        if (cached != null && cached.usable()) return cached;
        synchronized (mobCatalogLock) {
            if (mobSnapshot != null && mobSnapshot.usable()) return mobSnapshot;
            Map<String, JsonObject> enemies = new LinkedHashMap<>();
            List<JsonObject> bosses = new ArrayList<>();
            loadCategoryMobs("ENEMY", enemies, null);
            loadCategoryMobs("BOSS", null, bosses);
            bosses.sort(Comparator.comparing(obj -> obj.has("id") ? obj.get("id").getAsString() : ""));
            MobSnapshot loaded = new MobSnapshot(Map.copyOf(enemies), List.copyOf(bosses));
            if (loaded.usable()) {
                mobSnapshot = loaded;
            }
            return loaded;
        }
    }

    private void loadCategoryMobs(String category, Map<String, JsonObject> mapOut, List<JsonObject> listOut) {
        try {
            JsonElement listElement = masterSource.get("Mob?category=" + category);
            if (listElement == null || !listElement.isJsonArray()) return;
            JsonArray summaries = listElement.getAsJsonArray();
            for (JsonElement element : summaries) {
                if (!element.isJsonObject()) continue;
                JsonObject summary = element.getAsJsonObject();
                if (!summary.has("id") || !summary.get("id").isJsonPrimitive()) continue;
                String id = summary.get("id").getAsString();
                try {
                    JsonElement detail = masterSource.get("Mob/" + id);
                    if (detail == null || !detail.isJsonObject()) continue;
                    JsonObject mob = detail.getAsJsonObject().deepCopy();
                    if (mapOut != null) mapOut.put(id, mob);
                    if (listOut != null) listOut.add(mob);
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("StellaSeedChallenges#loadMob:" + id, failure);
                }
            }
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("StellaSeedChallenges#listMobs:" + category, failure);
        }
    }

    static List<JsonObject> resolvePool(Map<String, JsonObject> allEnemies, List<String> preferredIds) {
        List<JsonObject> result = new ArrayList<>();
        for (String id : preferredIds) {
            JsonObject found = allEnemies.get(id);
            if (found != null) result.add(found);
        }
        return result;
    }

    static int mobLevelForTier(int tier) {
        return Math.max(1, Math.min(50, 1 + (tier - 1) * 2));
    }

    static int packMinCountForTier(int tier) {
        if (tier >= 6) return 10;
        if (tier >= 3) return 9;
        return 8;
    }

    static int packMaxCountForTier(int tier) {
        return packMinCountForTier(tier) + 2;
    }

    static double targetHpForTier(CombatRole role, int tier) {
        return Math.round(role.baseHp * Math.pow(1.38, Math.max(0, tier - 1)));
    }

    static double targetAttackForTier(CombatRole role, int tier) {
        return Math.round(role.baseAtk * Math.pow(1.22, Math.max(0, tier - 1)));
    }

    static double targetDefenseForTier(CombatRole role, int tier) {
        return Math.round(role.baseDef * Math.pow(1.16, Math.max(0, tier - 1)));
    }

    /**
     * 任意のモブ／ボスマスターを Tier 基準の目標ステータスへ正規化し、
     * 元の HP/ATK/DEF の相対バランス（個性）だけを ±15%（雑魚は ±12%）の範囲で残した JSON を返す。
     */
    static JsonObject normalizeMasterForTier(
            JsonObject rawMaster, CombatRole role, int tier, int displayLevel, StellaItemData.RunLoadout loadout) {
        JsonObject copy = rawMaster.deepCopy();
        copy.addProperty("level", displayLevel);
        // 個別レベル表を除外し、正規化した baseStats が確実にそのまま読み込まれるようにする。
        copy.remove("levels");

        String styleAttackKey = combatStyleAttackStat(copy);
        double origHp = readBaseStat(copy, "MAX_HEALTH", role.baseHp);
        // MobMaster と同じく ATTACK + <style>_ATTACK の合算値を元攻撃力として評価する。
        double rawGenericAtk = readOptionalBaseStat(copy, "ATTACK");
        double rawStyleAtk = readOptionalBaseStat(copy, styleAttackKey);
        double origAtk = (rawGenericAtk + rawStyleAtk) > 0.0 ? (rawGenericAtk + rawStyleAtk) : role.baseAtk;
        double rawGenericDef = readOptionalBaseStat(copy, "DEFENSE");
        double rawTypedDefMax = Math.max(readOptionalBaseStat(copy, "MELEE_DEFENSE"),
                Math.max(readOptionalBaseStat(copy, "RANGED_DEFENSE"), readOptionalBaseStat(copy, "MAGIC_DEFENSE")));
        double origDef = (rawGenericDef + rawTypedDefMax) > 0.0 ? (rawGenericDef + rawTypedDefMax) : role.baseDef;

        // 各項目の基準比の幾何平均で割ることで総合力の桁差を消し、純粋な配分の偏りだけを抽出する。
        double rHp = Math.max(0.01, origHp / role.baseHp);
        double rAtk = Math.max(0.01, origAtk / role.baseAtk);
        double rDef = Math.max(0.01, origDef / role.baseDef);
        double geo = Math.cbrt(rHp) * Math.cbrt(rAtk) * Math.cbrt(rDef);
        if (!Double.isFinite(geo) || geo <= 0.0) geo = 1.0;

        double minFactor = 1.0 - role.personalityMargin;
        double maxFactor = 1.0 + role.personalityMargin;
        double pHp = clampFinite(rHp / geo, minFactor, maxFactor);
        double pAtk = clampFinite(rAtk / geo, minFactor, maxFactor);
        double pDef = clampFinite(rDef / geo, minFactor, maxFactor);

        double hpMul = loadout == null ? 1.0
                : loadout.allEnemyHpMultiplier() * (role == CombatRole.ELITE ? loadout.eliteHpMultiplier() : 1.0);
        double atkMul = loadout == null ? 1.0
                : loadout.allEnemyAtkMultiplier() * (role == CombatRole.BOSS ? loadout.bossAtkMultiplier() : 1.0);
        double defMul = loadout == null ? 1.0
                : (role == CombatRole.NORMAL ? loadout.normalDefMultiplier() : 1.0);
        double finalHp = Math.max(10.0, Math.round(targetHpForTier(role, tier) * pHp * hpMul));
        double finalAtk = Math.max(1.0, Math.round(targetAttackForTier(role, tier) * pAtk * atkMul));
        double finalDef = Math.max(1.0, Math.round(targetDefenseForTier(role, tier) * pDef * defMul));
        double defRatio = origDef > 0.0 ? finalDef / origDef : 1.0;

        JsonArray stats = copy.has("baseStats") && copy.get("baseStats").isJsonArray()
                ? copy.getAsJsonArray("baseStats")
                : new JsonArray();
        if (!copy.has("baseStats") || !copy.get("baseStats").isJsonArray()) {
            copy.add("baseStats", stats);
        }

        boolean setHp = false;
        boolean setAtk = false;
        boolean setDef = false;
        for (JsonElement element : stats) {
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            if (!row.has("status") || !row.get("status").isJsonPrimitive()) continue;
            String status = row.get("status").getAsString().toUpperCase(Locale.ROOT);
            switch (status) {
                case "MAX_HEALTH" -> { row.addProperty("value", finalHp); setHp = true; }
                case "ATTACK" -> { row.addProperty("value", finalAtk); setAtk = true; }
                // ATTACK へ一本化して合算値が finalAtk と厳密に一致するようスタイル別攻撃は 0 に正規化する。
                case "MELEE_ATTACK", "RANGED_ATTACK", "MAGIC_ATTACK" -> row.addProperty("value", 0.0);
                case "DEFENSE" -> { row.addProperty("value", finalDef); setDef = true; }
                case "MELEE_DEFENSE", "RANGED_DEFENSE", "MAGIC_DEFENSE" -> {
                    double cur = readFiniteNumber(row.get("value"));
                    double scaled = cur > 0.0 ? Math.min(finalDef, Math.round(cur * defRatio)) : 0.0;
                    row.addProperty("value", scaled);
                }
                default -> {}
            }
        }
        if (!setHp) stats.add(statEntry("MAX_HEALTH", finalHp));
        if (!setAtk) stats.add(statEntry("ATTACK", finalAtk));
        if (!setDef) stats.add(statEntry("DEFENSE", finalDef));
        // ステラシードは既存モブのドロップを使用しない（専用クリア報酬で別途精算）。
        if (copy.has("drops") && copy.get("drops").isJsonObject()) {
            JsonObject drops = copy.getAsJsonObject("drops");
            drops.remove("items");
            drops.remove("lootTable");
            drops.remove("money");
        }
        return copy;
    }

    private static String combatStyleAttackStat(JsonObject master) {
        if (master.has("ai") && master.get("ai").isJsonObject()) {
            JsonObject ai = master.getAsJsonObject("ai");
            if (ai.has("combat") && ai.get("combat").isJsonObject()) {
                JsonObject combat = ai.getAsJsonObject("combat");
                if (combat.has("style") && combat.get("style").isJsonPrimitive()) {
                    String style = combat.get("style").getAsString().toUpperCase(Locale.ROOT);
                    if ("RANGED".equals(style)) return "RANGED_ATTACK";
                    if ("MAGIC".equals(style)) return "MAGIC_ATTACK";
                }
            }
        }
        return "MELEE_ATTACK";
    }

    private static double clampFinite(double value, double min, double max) {
        if (!Double.isFinite(value)) return 1.0;
        return Math.clamp(value, min, max);
    }

    private static double readFiniteNumber(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return 0.0;
        var prim = element.getAsJsonPrimitive();
        if (!prim.isNumber()) return 0.0;
        double val = prim.getAsDouble();
        return Double.isFinite(val) ? val : 0.0;
    }

    private static double readOptionalBaseStat(JsonObject master, String statusName) {
        if (!master.has("baseStats") || !master.get("baseStats").isJsonArray()) return 0.0;
        for (JsonElement element : master.getAsJsonArray("baseStats")) {
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            if (!row.has("status") || !row.get("status").isJsonPrimitive()) continue;
            if (statusName.equalsIgnoreCase(row.get("status").getAsString())) {
                double val = readFiniteNumber(row.get("value"));
                return val > 0.0 ? val : 0.0;
            }
        }
        return 0.0;
    }

    private static double readBaseStat(JsonObject master, String statusName, double fallback) {
        double val = readOptionalBaseStat(master, statusName);
        return val > 0.0 ? val : fallback;
    }

    private static JsonObject statEntry(String status, double value) {
        JsonObject obj = new JsonObject();
        obj.addProperty("status", status);
        obj.addProperty("value", value);
        return obj;
    }
}
