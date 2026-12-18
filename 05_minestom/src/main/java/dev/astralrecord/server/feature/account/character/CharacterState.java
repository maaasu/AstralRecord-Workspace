package dev.astralrecord.server.feature.account.character;

import dev.astralrecord.server.feature.world.admin.AdminWorldTeleportItem;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.player.status.CharacterCombat;
import dev.astralrecord.server.feature.player.status.CharacterHealth;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.BiFunction;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import net.minestom.server.item.ItemStack;
import net.minestom.server.tag.Tag;

/** DBの既存状態から作るセッション内の表示。MinestomのスロットをDBに書き戻さない。 */
public record CharacterState(UUID playerId, UUID accountId, String name, int slotIndex, int mode,
                             int level, long experience, String classId, String className, int classLevel,
                             long classExperience, int controlsVersion, int selectedHotbarSlot, float yaw, float pitch, boolean rebirth,
                             Map<String, Double> classBonuses, List<Entry> entries, Map<Integer, Item> hotbar,
                             List<Equipped> equipment, List<Skill> skills, CharacterHealth health, CharacterCombat combat,
                             Map<String, Modifier> treeBonuses) {
    private static final Tag<String> ITEM_ID = Tag.String("astralrecord.projected_item");
    private static final Tag<String> INSTANCE = Tag.String("astralrecord.instance");
    private static final Map<String, EquipmentSlot> ARMOR = Map.of("HEAD",EquipmentSlot.HELMET,
            "CHEST",EquipmentSlot.CHESTPLATE,"LEGS",EquipmentSlot.LEGGINGS,"FEET",EquipmentSlot.BOOTS);
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final int[] XP_WAVE = {0,90,35,140,60,185,95,230};

    public record Entry(String inventory, Integer slot, String itemId, String category, long quantity, UUID instanceId) {}
    public record Skill(String id, int level, UUID learnedId, int version, List<Sigil> sigils) {
        public Skill {
            sigils = List.copyOf(sigils);
        }

        public Skill(String id, int level) {
            this(id, level, null, 0, List.of());
        }
    }
    public record Sigil(UUID learnedSigilId, String id, String equipGroupId, int slotIndex) {}
    public record Equipped(String slotType, int slot, Item item, JsonObject instance) {
        public Equipped { instance = instance.deepCopy(); }
        @Override public JsonObject instance() { return instance.deepCopy(); }
    }
    public record Item(String id, String name, long quantity, ItemAppearance appearance, UUID instanceId,
                       JsonObject instance, String metadata) {
        public Item { instance = instance == null ? null : instance.deepCopy(); }
        public Item(String id, String name, long quantity, ItemAppearance appearance, UUID instanceId) {
            this(id, name, quantity, appearance, instanceId, null, null);
        }
        @Override public JsonObject instance() { return instance == null ? null : instance.deepCopy(); }

        ItemStack stack() {
            ItemStack item = appearance.stack(quantity, instanceId != null)
                    .withCustomName(ItemAppearance.enhancedTitle(COLORS.deserialize(name), instance)
                            .decoration(TextDecoration.ITALIC, false))
                    .withTag(ITEM_ID,id);
            return instanceId == null ? item : item.withTag(INSTANCE, instanceId.toString());
        }

        /** 投影したアイテムIDと装備個体IDがサーバーの手持ちに残っていることを確認する。 */
        public boolean matches(ItemStack item) {
            return instanceId != null && item != null && !item.isAir() && item.amount() == 1
                    && id.equals(item.getTag(ITEM_ID)) && instanceId.toString().equals(item.getTag(INSTANCE));
        }
    }

    public CharacterState(UUID playerId, UUID accountId, String name, int slotIndex, int mode,
                          int level, long experience, String classId, String className, int classLevel,
                          long classExperience, int controlsVersion, int selectedHotbarSlot, float yaw, float pitch, boolean rebirth,
                          Map<String, Double> classBonuses, List<Entry> entries, Map<Integer, Item> hotbar,
                          List<Equipped> equipment, List<Skill> skills, CharacterHealth health) {
        this(playerId, accountId, name, slotIndex, mode, level, experience, classId, className, classLevel,
                classExperience, controlsVersion, selectedHotbarSlot, yaw, pitch, rebirth,
                classBonuses, entries, hotbar, equipment, skills, health, CharacterCombat.EMPTY);
    }

    public CharacterState(UUID playerId, UUID accountId, String name, int slotIndex, int mode,
                          int level, long experience, String classId, String className, int classLevel,
                          long classExperience, int controlsVersion, int selectedHotbarSlot, float yaw, float pitch, boolean rebirth,
                          Map<String, Double> classBonuses, List<Entry> entries, Map<Integer, Item> hotbar,
                          List<Equipped> equipment, List<Skill> skills, CharacterHealth health, CharacterCombat combat) {
        this(playerId, accountId, name, slotIndex, mode, level, experience, classId, className, classLevel,
                classExperience, controlsVersion, selectedHotbarSlot, yaw, pitch, rebirth, classBonuses, entries,
                hotbar, equipment, skills, health, combat, Map.of());
    }

    public CharacterState withExperience(long persistedExperience) {
        return new CharacterState(playerId, accountId, name, slotIndex, mode, level, persistedExperience, classId,
                className, classLevel, classExperience, controlsVersion, selectedHotbarSlot, yaw, pitch, rebirth,
                classBonuses, entries, hotbar, equipment, skills, health, combat, treeBonuses);
    }

    public CharacterState withTreeBonuses(Map<String, Modifier> effects) {
        return new CharacterState(playerId, accountId, name, slotIndex, mode, level, experience, classId,
                className, classLevel, classExperience, controlsVersion, selectedHotbarSlot, yaw, pitch, rebirth,
                classBonuses, entries, hotbar, equipment, skills, health, combat, effects);
    }

    public CharacterState {
        classBonuses = Map.copyOf(classBonuses);
        treeBonuses = Map.copyOf(treeBonuses);
        entries = List.copyOf(entries);
        hotbar = Map.copyOf(hotbar);
        equipment = List.copyOf(equipment);
        skills = List.copyOf(skills);
        Objects.requireNonNull(health);
        Objects.requireNonNull(combat);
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

    /** プレイヤーに触れず、説明文を含む装備と経験値バーを組み立てる。 */
    public final class Projection {
        private final Map<Integer, ItemStack> bar = new HashMap<>();
        private final Map<EquipmentSlot, ItemStack> armor = new EnumMap<>(EquipmentSlot.class);
        private final float progress = experienceProgress();

        public Projection(BiFunction<Item, ItemStack, ItemStack> decorate) {
            if (!gameplay()) return;
            hotbar.forEach((index,item) -> bar.put(index, decorate.apply(item, item.stack())));
            for (var eq : equipment) {
                var slot = "ACCESSORY".equals(eq.slotType()) ? EquipmentSlot.OFF_HAND : ARMOR.get(eq.slotType());
                if (slot != null && eq.slot() == 0)
                    armor.put(slot, decorate.apply(eq.item(), eq.item().stack()));
            }
            if (bar.containsKey(10)) armor.putIfAbsent(EquipmentSlot.OFF_HAND,bar.get(10));
        }

        public void apply(Player player, boolean switched) {
            CharacterState.this.apply(player, switched, this);
        }
    }

    /** メインスレッドで、本人の現行セッションに一回だけ適用する。 */
    public void apply(Player player, boolean switched) {
        new Projection((item, stack) -> stack).apply(player, switched);
    }

    private void apply(Player player, boolean switched, Projection projection) {
        if (!playerId.equals(player.getUuid())) throw new IllegalArgumentException("キャラクターの所有者が一致しません");
        if (gameplay() && player.getGameMode() != GameMode.ADVENTURE && (switched || player.getGameMode() != GameMode.CREATIVE)) {
            player.setGameMode(GameMode.ADVENTURE);
        } else if (mode == 2 && player.getGameMode() == GameMode.ADVENTURE) {
            player.setGameMode(GameMode.SURVIVAL);
        }
        player.setLevel(level);
        player.setExp(projection.progress);
        if (switched) {
            if (!gameplay() && player.getFood() != 20) player.setFood(20);
            player.setView(yaw,pitch);
            player.setHeldItemSlot((byte)selectedHotbarSlot);
        }
        health.apply(player, switched);
        for (int i = 0; i < 9; i++) {
            ItemStack next = projection.bar.get(i + 1);
            ItemStack previous = player.getInventory().getItemStack(i);
            boolean retainAdminItem = !switched && AdminWorldTeleportItem.matches(previous);
            if (next != null || (isProjected(previous) && !retainAdminItem))
                player.getInventory().setItemStack(i, next == null ? ItemStack.AIR : next);
        }
        for (var slot : List.of(EquipmentSlot.OFF_HAND,EquipmentSlot.HELMET,EquipmentSlot.CHESTPLATE,EquipmentSlot.LEGGINGS,EquipmentSlot.BOOTS)) {
            ItemStack next = projection.armor.get(slot);
            if (next != null || isProjected(player.getEquipment(slot))) player.setEquipment(slot, next == null ? ItemStack.AIR : next);
        }
    }

    public static void clearProjection(Player player) {
        if (player.getGameMode() != GameMode.ADVENTURE) player.setGameMode(GameMode.ADVENTURE);
        for (int i = 0; i < 9; i++) {
            if (isProjected(player.getInventory().getItemStack(i))) player.getInventory().setItemStack(i, ItemStack.AIR);
        }
        for (var slot : List.of(EquipmentSlot.OFF_HAND, EquipmentSlot.HELMET, EquipmentSlot.CHESTPLATE,
                EquipmentSlot.LEGGINGS, EquipmentSlot.BOOTS)) {
            if (isProjected(player.getEquipment(slot))) player.setEquipment(slot, ItemStack.AIR);
        }
        player.setLevel(0);
        player.setExp(0);
        if (player.getFood() != 20) player.setFood(20);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);
        player.setHealth(Math.min(player.getHealth(), 20));
    }

    public List<String> describe(MessageCatalog messages, String language) {
        return List.of(
                messages.format(language, "character_overview", Map.of("name",name,"level",String.valueOf(level),"xp",String.valueOf(experience),
                        "class",COLORS.serialize(COLORS.deserialize(className)).replaceAll("&[0-9a-fk-orA-FK-OR]",""),
                        "class_level",String.valueOf(classLevel),"class_xp",String.valueOf(classExperience))),
                messages.format(language,"character_contents",Map.of("bag",count("BAG"),"currency",count("CURRENCY"),
                        "equipment",String.valueOf(equipment.size()),"hotbar",String.valueOf(hotbar.size()),
                        "skills",String.valueOf(skills.size()),"limit",String.valueOf(questLimit()))));
    }

    private String count(String type) {
        return Long.toString(entries.stream().filter(e -> type.equals(e.inventory())).count());
    }
}
