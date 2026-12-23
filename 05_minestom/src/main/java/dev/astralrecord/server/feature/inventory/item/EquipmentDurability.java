package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.sound.SoundEvent;

/** 戦闘時の装備耐久値消費、破損・低耐久通知、破損装備リマインダー用の判定を担う。 */
public final class EquipmentDurability {
    public static final double WEAPON_HIT_CONSUME_CHANCE = 0.10d;
    public static final double ARMOR_DAMAGE_TAKEN_CONSUME_CHANCE = 0.20d;
    public static final double ACCESSORY_HIT_CONSUME_CHANCE = 0.06d;
    public static final double ACCESSORY_DAMAGE_TAKEN_CONSUME_CHANCE = 0.10d;
    public static final int LOW_DURABILITY_WARNING_MAX_PERCENT = 5;
    public static final int LOW_DURABILITY_WARNING_MIN_PERCENT = 1;
    public static final long REMINDER_INTERVAL_SECONDS = 180L;

    private static final Set<String> ARMOR_SLOTS = Set.of("HEAD", "CHEST", "LEGS", "FEET");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    private EquipmentDurability() {}

    public record WearEvent(UUID instanceId, String itemId, String displayName, String slot,
                            int previousValue, int updatedValue, int durabilityMax) {
        public boolean broke() {
            return previousValue > 0 && updatedValue <= 0;
        }
    }

    public record WearResult(InventoryStore.View view, List<WearEvent> events) {
        public boolean changed() {
            return !events.isEmpty();
        }
    }

    /** 攻撃命中時に主手武器と装備中アクセサリの耐久値を確率で消費する。 */
    public static WearResult consumeOnAttackHit(InventoryStore.View view, int heldSlot,
                                                Function<String, JsonObject> itemMaster, DoubleSupplier random)
            throws IOException {
        if (view == null || heldSlot < 0 || heldSlot > 8) return new WearResult(view, List.of());
        var working = view;
        var events = new ArrayList<WearEvent>();
        var seen = new HashSet<UUID>();

        var mainHand = hotbarEntry(working, heldSlot + 1);
        if (mainHand != null && mainHand.instanceId() != null && "EQUIPMENT".equals(mainHand.instanceType())
                && "equipment".equalsIgnoreCase(mainHand.category())) {
            working = consumeOne(working, mainHand.instanceId(), mainHand.itemId(),
                    "WEAPON"::equals, WEAPON_HIT_CONSUME_CHANCE, itemMaster, random, seen, events);
        }
        for (var equipped : working.equipped()) {
            working = consumeOne(working, equipped.instanceId(), equipped.itemId(),
                    "ACCESSORY"::equals, ACCESSORY_HIT_CONSUME_CHANCE, itemMaster, random, seen, events);
        }
        return new WearResult(working, List.copyOf(events));
    }

    /** 被ダメージ時に装備中の防具4部位とアクセサリの耐久値を確率で消費する。 */
    public static WearResult consumeOnDamageTaken(InventoryStore.View view,
                                                  Function<String, JsonObject> itemMaster, DoubleSupplier random)
            throws IOException {
        if (view == null) return new WearResult(view, List.of());
        var working = view;
        var events = new ArrayList<WearEvent>();
        var seen = new HashSet<UUID>();

        for (var equipped : working.equipped()) {
            working = consumeOne(working, equipped.instanceId(), equipped.itemId(),
                    ARMOR_SLOTS::contains, ARMOR_DAMAGE_TAKEN_CONSUME_CHANCE, itemMaster, random, seen, events);
        }
        for (var equipped : working.equipped()) {
            working = consumeOne(working, equipped.instanceId(), equipped.itemId(),
                    "ACCESSORY"::equals, ACCESSORY_DAMAGE_TAKEN_CONSUME_CHANCE, itemMaster, random, seen, events);
        }
        return new WearResult(working, List.copyOf(events));
    }

    /** 装備中の防具・アクセサリのうち耐久値0になっている装備の表示名一覧を返す。 */
    public static List<String> brokenArmorAndAccessoryNames(InventoryStore.View view,
                                                            Function<String, JsonObject> itemMaster) {
        if (view == null) return List.of();
        var seen = new HashSet<UUID>();
        var names = new ArrayList<String>();
        for (var equipped : view.equipped()) {
            UUID id = equipped.instanceId();
            if (id == null || !seen.add(id)) continue;
            var instance = view.equipmentInstance(id);
            if (instance == null || !isBroken(instance)) continue;
            String itemId = equipped.itemId() != null ? equipped.itemId() : text(instance, "itemId");
            if (itemId == null || itemId.isBlank()) continue;
            var master = itemMaster.apply(itemId);
            String slot = equipmentSlot(master);
            if (!ARMOR_SLOTS.contains(slot) && !"ACCESSORY".equals(slot)) continue;
            names.add(displayName(master, itemId));
        }
        return List.copyOf(names);
    }

    /** 採集など外部処理で耐久値が減少した装備の破損判定用イベントを組み立てる。 */
    public static WearEvent detectBreak(InventoryStore.View before, InventoryStore.View after,
                                        UUID instanceId, Function<String, JsonObject> itemMaster) {
        if (before == null || after == null || instanceId == null) return null;
        var prev = before.equipmentInstance(instanceId);
        var next = after.equipmentInstance(instanceId);
        if (prev == null || next == null) return null;
        int max = integer(next, "durabilityMax");
        int prevVal = integer(prev, "durabilityValue");
        int nextVal = integer(next, "durabilityValue");
        if (max <= 0 || prevVal <= 0 || nextVal > 0) return null;
        String itemId = text(next, "itemId");
        if (itemId == null || itemId.isBlank()) return null;
        var master = itemMaster.apply(itemId);
        return new WearEvent(instanceId, itemId, displayName(master, itemId), equipmentSlot(master),
                prevVal, nextVal, max);
    }

    /** 耐久消費イベントに応じて破損メッセージ・効果音・ガイド記録・武器の低耐久警告を送信する。 */
    public static void notifyWearEvents(Player player, String language, MessageCatalog messages,
                                        List<WearEvent> events, BiConsumer<Player, String> onBroken) {
        if (player == null || !player.isOnline() || events == null || events.isEmpty()) return;
        for (var event : events) {
            Component name = COLORS.deserialize(event.displayName());
            if (event.broke()) {
                messages.sendSystem(player, language, "P_5279", name);
                player.playSound(Sound.sound(SoundEvent.ENTITY_ITEM_BREAK, Sound.Source.PLAYER, 0.9f, 0.75f));
                if (onBroken != null) onBroken.accept(player, event.itemId());
            } else if ("WEAPON".equals(event.slot()) && event.durabilityMax() > 0
                    && event.updatedValue() > 0 && event.previousValue() > event.updatedValue()) {
                for (int percent = LOW_DURABILITY_WARNING_MIN_PERCENT;
                     percent <= LOW_DURABILITY_WARNING_MAX_PERCENT;
                     percent++) {
                    double threshold = (double) event.durabilityMax() * percent / 100.0d;
                    if ((double) event.previousValue() > threshold && (double) event.updatedValue() <= threshold) {
                        messages.sendSystem(player, language, "P_5282", name, Component.text(percent));
                        break;
                    }
                }
            }
        }
    }

    /** 破損中の防具・アクセサリがある場合に定期リマインダーを送信する。 */
    public static void notifyBrokenReminder(Player player, String language, MessageCatalog messages,
                                            List<String> brokenNames) {
        if (player == null || !player.isOnline() || brokenNames == null || brokenNames.isEmpty()) return;
        String delimiter = "en".equalsIgnoreCase(language) ? "&r&f, " : "&r&f、";
        Component joined = COLORS.deserialize(String.join(delimiter, brokenNames));
        messages.sendSystem(player, language, "P_5283", joined);
    }

    private static InventoryStore.View consumeOne(InventoryStore.View view, UUID instanceId, String fallbackItemId,
                                                  Predicate<String> slotPredicate, double chance,
                                                  Function<String, JsonObject> itemMaster, DoubleSupplier random,
                                                  Set<UUID> seen, List<WearEvent> events) throws IOException {
        if (instanceId == null || seen.contains(instanceId)) return view;
        var instance = view.equipmentInstance(instanceId);
        if (instance == null) return view;
        int max = integer(instance, "durabilityMax");
        int current = integer(instance, "durabilityValue");
        if (max <= 0 || current <= 0) return view;
        String itemId = fallbackItemId != null && !fallbackItemId.isBlank()
                ? fallbackItemId : text(instance, "itemId");
        if (itemId == null || itemId.isBlank()) return view;
        var master = itemMaster.apply(itemId);
        String slot = equipmentSlot(master);
        if (!slotPredicate.test(slot) || !seen.add(instanceId)) return view;
        if (chance < 1.0d && random.getAsDouble() >= chance) return view;

        int consume = consumeAmount(master);
        int next = Math.max(0, current - consume);
        if (next == current) return view;
        instance.addProperty("durabilityValue", next);
        var updated = view.withEquipment(instanceId, instance);
        events.add(new WearEvent(instanceId, itemId, displayName(master, itemId), slot, current, next, max));
        return updated;
    }

    private static InventoryStore.Entry hotbarEntry(InventoryStore.View view, int dbSlot) {
        var hotbar = view.container("HOTBAR");
        if (hotbar == null || !hotbar.enabled()) return null;
        for (var row : hotbar.rows()) {
            if (Integer.valueOf(dbSlot).equals(row.slot())) return row;
        }
        return null;
    }

    private static boolean isBroken(JsonObject instance) {
        return integer(instance, "durabilityMax") > 0 && integer(instance, "durabilityValue") <= 0;
    }

    private static int consumeAmount(JsonObject master) {
        if (master == null || !(master.get("equipment") instanceof JsonObject eq)) return 1;
        if (!(eq.get("durability") instanceof JsonObject durability)) return 1;
        int consume = integer(durability, "consume");
        return Math.max(1, consume);
    }

    private static String equipmentSlot(JsonObject master) {
        if (master == null || !(master.get("equipment") instanceof JsonObject eq)) return "";
        String slot = text(eq, "slot");
        return slot == null ? "" : slot.strip().toUpperCase(Locale.ROOT);
    }

    private static String displayName(JsonObject master, String fallbackId) {
        String name = text(master, "name");
        return name == null || name.isBlank() ? fallbackId : name;
    }

    private static String text(JsonObject obj, String key) {
        JsonElement element = obj == null ? null : obj.get(key);
        return element instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
    }

    private static int integer(JsonObject obj, String key) {
        JsonElement element = obj == null ? null : obj.get(key);
        return element instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 0;
    }
}
