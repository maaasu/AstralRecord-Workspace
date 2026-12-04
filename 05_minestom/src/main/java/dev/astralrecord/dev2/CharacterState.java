package dev.astralrecord.dev2;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.tag.Tag;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** DBの既存状態から作るセッション内の表示。MinestomのスロットをDBに書き戻さない。 */
public record CharacterState(UUID playerId, UUID accountId, String name, int slotIndex, int mode,
                             int level, long experience, String classId, String className, int classLevel,
                             long classExperience, int controlsVersion, int selectedHotbarSlot, float yaw, float pitch, boolean rebirth,
                             Map<String, Double> classBonuses, List<Entry> entries, Map<Integer, Item> hotbar,
                             List<Equipped> equipment, List<Skill> skills) {
    private static final Tag<String> ITEM_ID = Tag.String("astralrecord.projected_item");
    private static final Tag<String> INSTANCE = Tag.String("astralrecord.instance");
    private static final Map<String, EquipmentSlot> ARMOR = Map.of("HEAD",EquipmentSlot.HELMET,
            "CHEST",EquipmentSlot.CHESTPLATE,"LEGS",EquipmentSlot.LEGGINGS,"FEET",EquipmentSlot.BOOTS);
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final int[] XP_WAVE = {0,90,35,140,60,185,95,230};

    public record Entry(String inventory, Integer slot, String itemId, String category, long quantity, UUID instanceId) {}
    public record Skill(String id, int level) {}
    public record Equipped(String slotType, int slot, Item item, JsonObject instance) {
        public Equipped { instance = instance.deepCopy(); }
        @Override public JsonObject instance() { return instance.deepCopy(); }
    }
    public record Item(String id, String name, String icon, long quantity, int model, UUID instanceId) {
        ItemStack stack() {
            String key = icon == null ? "paper" : icon.toLowerCase(Locale.ROOT);
            Material material = Material.fromKey(key.contains(":") ? key : "minecraft:" + key);
            if (material == null || material.equals(Material.AIR)) material = Material.PAPER;
            int amount = (int)Math.clamp(quantity, 1L, (long)material.maxStackSize());
            var item = ItemStack.of(material, amount).withCustomName(COLORS.deserialize(name)).withTag(ITEM_ID,id);
            if (model > 0) item = item.with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of((float)model),List.of(),List.of(),List.of()));
            if (instanceId != null) item = item.withTag(INSTANCE, instanceId.toString());
            return item;
        }
    }

    public CharacterState {
        classBonuses = Map.copyOf(classBonuses);
        entries = List.copyOf(entries);
        hotbar = Map.copyOf(hotbar);
        equipment = List.copyOf(equipment);
        skills = List.copyOf(skills);
        if (level < 1 || level > 100 || classLevel < 1 || experience < 0 || classExperience < 0 ||
                controlsVersion < 0 || selectedHotbarSlot < 0 || selectedHotbarSlot > 8 || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("キャラクターの保存値が不正です");
        }
    }

    public boolean gameplay() { return mode == 0; }
    public static boolean isProjected(ItemStack item) { return item != null && item.getTag(ITEM_ID) != null; }

    public int questLimit() {
        return Math.max(3, (int)Math.floor(3 + classBonuses.getOrDefault("QUEST_LIMIT", 0d)));
    }

    /** Paperと同じUUID由来の揺らぎ・5レベル区切り・転生時除数によるバー進捗。 */
    public float experienceProgress() {
        if (level == 100) return 1f;
        long minimum = 0;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int n = 1; n <= level; n++) {
                byte[] hash = digest.digest((accountId + ":" + n).getBytes(StandardCharsets.UTF_8));
                int offset = Math.floorMod(ByteBuffer.wrap(hash).getInt(), Integer.MAX_VALUE) % (90 + n * 4);
                long cost = 500 + n * n * 120 + n / 10 * 850 + XP_WAVE[(n - 1) % XP_WAVE.length]
                        + (n % 5 == 0 ? 600 + n * 80 : 0) + offset;
                if (rebirth) cost = (cost + 2) / 3;
                if (n == level) return (float)Math.clamp((experience - minimum) / (double)cost, 0, 1);
                minimum += cost;
            }
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        throw new IllegalStateException("キャラクターレベルが不正です");
    }

    /** メインスレッドで、本人の現行セッションに一回だけ適用する。 */
    public void apply(Player player, boolean switched) {
        if (!playerId.equals(player.getUuid())) throw new IllegalArgumentException("キャラクターの所有者が一致しません");
        var bar = new HashMap<Integer, ItemStack>();
        var armor = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        if (gameplay()) {
            hotbar.forEach((index,item) -> bar.put(index,item.stack()));
            for (var eq : equipment) {
                var slot = "ACCESSORY".equals(eq.slotType()) ? EquipmentSlot.OFF_HAND : ARMOR.get(eq.slotType());
                if (slot != null && eq.slot() == 0) armor.put(slot,eq.item().stack());
            }
        }
        float progress = experienceProgress();
        player.setLevel(level);
        player.setExp(progress);
        if (switched) {
            player.setView(yaw,pitch);
            player.setHeldItemSlot((byte)selectedHotbarSlot);
        }
        double vitality = 5 + (mode == 2 ? 5 : 0) + classBonuses.getOrDefault("VITALITY", 0d);
        double hp = 20 + (mode == 2 ? 10 : 0) + classBonuses.getOrDefault("MAX_HEALTH", 0d) + 2 * vitality;
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.clamp(hp, 1, 1024));
        float maxHealth = (float)player.getAttributeValue(Attribute.MAX_HEALTH);
        player.setHealth(switched ? maxHealth : Math.min(player.getHealth(), maxHealth));
        for (int i = 0; i < 9; i++) {
            ItemStack next = bar.get(i + 1);
            if (next != null || isProjected(player.getInventory().getItemStack(i)))
                player.getInventory().setItemStack(i, next == null ? ItemStack.AIR : next);
        }
        if (bar.containsKey(10)) armor.putIfAbsent(EquipmentSlot.OFF_HAND,bar.get(10));
        for (var slot : List.of(EquipmentSlot.OFF_HAND,EquipmentSlot.HELMET,EquipmentSlot.CHESTPLATE,EquipmentSlot.LEGGINGS,EquipmentSlot.BOOTS)) {
            ItemStack next = armor.get(slot);
            if (next != null || isProjected(player.getEquipment(slot))) player.setEquipment(slot, next == null ? ItemStack.AIR : next);
        }
    }

    static void clearProjection(Player player) {
        for (int i = 0; i < 9; i++) {
            if (isProjected(player.getInventory().getItemStack(i))) player.getInventory().setItemStack(i, ItemStack.AIR);
        }
        for (var slot : List.of(EquipmentSlot.OFF_HAND, EquipmentSlot.HELMET, EquipmentSlot.CHESTPLATE,
                EquipmentSlot.LEGGINGS, EquipmentSlot.BOOTS)) {
            if (isProjected(player.getEquipment(slot))) player.setEquipment(slot, ItemStack.AIR);
        }
        player.setLevel(0);
        player.setExp(0);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);
        player.setHealth(Math.min(player.getHealth(), 20));
    }

    public List<String> describe(AstralApi api, String language) {
        return List.of(
                api.render(language, "character_overview", Map.of("name",name,"level",String.valueOf(level),"xp",String.valueOf(experience),
                        "class",COLORS.serialize(COLORS.deserialize(className)).replaceAll("&[0-9a-fk-orA-FK-OR]",""),
                        "class_level",String.valueOf(classLevel),"class_xp",String.valueOf(classExperience))),
                api.render(language,"character_contents",Map.of("bag",count("BAG"),"currency",count("CURRENCY"),
                        "equipment",String.valueOf(equipment.size()),"hotbar",String.valueOf(hotbar.size()),
                        "skills",String.valueOf(skills.size()),"limit",String.valueOf(questLimit()))));
    }

    private String count(String type) {
        return Long.toString(entries.stream().filter(e -> type.equals(e.inventory())).count());
    }
}
