package dev.astralrecord.server.feature.inventory.persistence;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.server.feature.player.status.CharacterCombat;
import dev.astralrecord.server.feature.player.status.CharacterHealth;
import dev.astralrecord.server.feature.player.status.SkillTreeStatOverlay;
import dev.astralrecord.server.feature.skill.disk.CastDiskDurability;
import dev.astralrecord.server.feature.skill.disk.CastDiskSettings;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemTooltip;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import java.util.function.BiFunction;

/** 所有済みの行を読み込み、表示スロットに対応するメモリ上の変更を計画する。 */
public final class InventoryStore {
    public record Denial(String key, List<String> arguments) {
        Denial(String key, String... arguments) {
            this(key, List.of(arguments));
        }
    }

    /** 保存要求を送信する前に確定した拒否。再照会・操作変更ができる。 */
    public static final class InvalidMove extends IOException {
        private final Denial denial;

        public InvalidMove(String message) {
            this(message, null);
        }

        InvalidMove(String message, Throwable cause) {
            super(message, cause);
            denial = new Denial("inventory_move_denied");
        }

        InvalidMove(Denial denial) {
            super(denial.key());
            this.denial = denial;
        }

        public Denial denial() { return denial; }
    }

    static final Set<String> INVENTORIES =
            Set.of("BAG", "HOTBAR", "EQUIP_SLOT", "ACCESSORY_SLOT", "STORAGE", "CURRENCY");
    private static final Semaphore INSTANCE_REQUESTS = new Semaphore(16, true);
    private final AstralApi api;

    private final BiFunction<UUID, UUID, IntUnaryOperator> bagAllowance;

    public InventoryStore(AstralApi api) {
        this(api, (player, account) -> IntUnaryOperator.identity());
    }

    public InventoryStore(AstralApi api, BiFunction<UUID, UUID, IntUnaryOperator> bagAllowance) {
        this.api = Objects.requireNonNull(api);
        this.bagAllowance = Objects.requireNonNull(bagAllowance);
    }

    public record Slot(String type, int index) {
        public Slot {
            Objects.requireNonNull(type);
        }

        boolean inventory() {
            return type.equals("BAG") || type.equals("HOTBAR");
        }

        public boolean gear() {
            return switch (type) {
                case "HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK" -> index == 0;
                case "ACCESSORY" -> index >= 0 && index <= 9;
                default -> false;
            };
        }

        Slot mirror() {
            return switch (type) {
                case "ACCESSORY" -> new Slot("ACCESSORY_SLOT", index + 1);
                case "HEAD" -> new Slot("EQUIP_SLOT", 2);
                case "CHEST" -> new Slot("EQUIP_SLOT", 3);
                case "LEGS" -> new Slot("EQUIP_SLOT", 4);
                case "FEET" -> new Slot("EQUIP_SLOT", 5);
                case "SKILLBOOK" -> new Slot("EQUIP_SLOT", 6);
                default -> this;
            };
        }
    }

    public record Entry(
            UUID id,
            String container,
            Integer slot,
            String itemId,
            String category,
            UUID instanceId,
            String instanceType,
            long quantity,
            String metadata,
            String updatedAt,
            String createdAt) {
        public Entry(UUID id, String container, Integer slot, String itemId, String category,
                     UUID instanceId, String instanceType, long quantity, String metadata, String updatedAt) {
            this(id, container, slot, itemId, category, instanceId, instanceType, quantity, metadata, updatedAt, null);
        }

        public Entry at(Slot position, long amount, UUID row) {
            return new Entry(
                    row,
                    position.type(),
                    position.index(),
                    itemId,
                    category,
                    instanceId,
                    instanceType,
                    amount,
                    metadata,
                    row.equals(id) ? updatedAt : null,
                    row.equals(id) ? createdAt : null);
        }

        Entry withVersion(String version) {
            return new Entry(id, container, slot, itemId, category, instanceId, instanceType, quantity, metadata,
                    version, createdAt);
        }

        /** 表示中の行と保存確定後の行を、API が発行する更新時刻を除いて照合する。 */
        public static boolean sameContents(Entry left, Entry right) {
            return left == right || left != null && right != null && left.withVersion(right.updatedAt()).equals(right);
        }

        public Entry withQuantity(long amount) {
            return new Entry(id, container, slot, itemId, category, instanceId, instanceType, amount, metadata,
                    updatedAt, createdAt);
        }

        Entry withItemId(String resolved) {
            return new Entry(id, container, slot, resolved, category, instanceId, instanceType, quantity, metadata,
                    updatedAt, createdAt);
        }
    }

    public record Equipped(Slot slot, String itemId, UUID instanceId) {}

    public record Preset(UUID id, String name, boolean active) {}

    public record Container(
            UUID id,
            String type,
            Integer capacity,
            String metadata,
            String version,
            List<Entry> rows,
            boolean enabled) {
        public Container(UUID id, String type, Integer capacity, String metadata, String version, List<Entry> rows) {
            this(id, type, capacity, metadata, version, rows, true);
        }

        public Container { rows = List.copyOf(rows); }

        public Container withRows(List<Entry> updated) {
            return new Container(id, type, capacity, metadata, version, updated, enabled);
        }
    }

    record Loadout(Preset preset, String version, Map<Slot, UUID> slots) {}

    public static final class View {
        final UUID player, account;
        final int level, classLevel;
        final String classId;
        final Function<String, JsonObject> master;
        private final Function<String, JsonObject> setMaster;
        final Map<String, Container> containers;
        final Map<UUID, Loadout> loadouts;
        final Map<UUID, String> itemIds;
        final Map<UUID, JsonObject> equipmentInstances;
        final Map<UUID, JsonObject> newStellaItems;
        final Map<String, Double> classBonuses;
        final Map<String, Modifier> treeBonuses;
        final Set<UUID> discardedEquipment, discardedPets, discardedStellaItems;
        final Loadout active;
        final int normalCapacity;
        private final int occupiedBagSlots;
        private final IntUnaryOperator bagAllowance;

        View(
                UUID player,
                UUID account,
                int level,
                int classLevel,
                String classId,
                Function<String, JsonObject> master,
                Map<String, Container> containers,
                Map<UUID, Loadout> loadouts,
                Map<UUID, String> itemIds,
                int normalCapacity)
                throws IOException {
            this(player, account, level, classLevel, classId, master, containers, loadouts, itemIds,
                    normalCapacity, Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Set.of(),
                    ignored -> null, IntUnaryOperator.identity());
        }

        private View(UUID player, UUID account, int level, int classLevel, String classId,
                     Function<String, JsonObject> master, Map<String, Container> containers,
                     Map<UUID, Loadout> loadouts, Map<UUID, String> itemIds, int normalCapacity,
                     Map<UUID, JsonObject> instances, Map<UUID, JsonObject> newStellaItems,
                     Map<String, Double> classBonuses, Map<String, Modifier> treeBonuses,
                     Set<UUID> discardedEquipment, Set<UUID> discardedPets, Set<UUID> discardedStellaItems,
                     Function<String, JsonObject> setMaster, IntUnaryOperator bagAllowance) throws IOException {
            this.player = player;
            this.account = account;
            this.level = level;
            this.classLevel = classLevel;
            this.classId = classId;
            this.master = master;
            this.setMaster = setMaster;
            this.containers = Map.copyOf(containers);
            this.loadouts = Map.copyOf(loadouts);
            this.itemIds = Map.copyOf(itemIds);
            this.equipmentInstances = Map.copyOf(instances);
            this.newStellaItems = Map.copyOf(newStellaItems);
            this.classBonuses = Map.copyOf(classBonuses);
            this.treeBonuses = treeBonuses == null ? Map.of() : Map.copyOf(treeBonuses);
            this.discardedEquipment = Set.copyOf(discardedEquipment);
            this.discardedPets = Set.copyOf(discardedPets);
            this.discardedStellaItems = Set.copyOf(discardedStellaItems);
            this.normalCapacity = normalCapacity;
            var current = loadouts.values().stream().filter(l -> l.preset.active()).toList();
            if (current.size() > 1) throw new IOException("装備プリセットの選択が重複しています");
            active = current.isEmpty() ? null : current.getFirst();
            var bag = containers.get("BAG");
            int maxSlot =
                    bag == null || !bag.enabled()
                            ? 0
                            : bag.rows.stream()
                                    .map(Entry::slot)
                                    .filter(Objects::nonNull)
                                    .max(Integer::compare)
                                    .orElse(0);
            this.occupiedBagSlots = maxSlot;
            this.bagAllowance = bagAllowance;
        }

        public int unlockedBagSlots() { return bagAllowance.applyAsInt(normalCapacity); }

        int unlockedBagSlots(Container bag) {
            return bagAllowance.applyAsInt(bag.capacity() == null ? normalCapacity : Math.min(normalCapacity, bag.capacity()));
        }

        public UUID playerId() { return player; }
        public UUID accountId() { return account; }
        public Container container(String type) { return containers.get(type); }

        /** 装備可否の判定に使うキャラクター側の入力が同じか。 */
        public boolean sameEquipmentRequirements(View other) {
            return level == other.level && classLevel == other.classLevel && classId.equals(other.classId)
                    && classBonuses.equals(other.classBonuses) && treeBonuses.equals(other.treeBonuses);
        }

        public Map<String, Modifier> treeBonuses() { return treeBonuses; }

        public View withTreeBonuses(Map<String, Modifier> effects) throws IOException {
            var next = effects == null ? Map.<String, Modifier>of() : Map.copyOf(effects);
            if (next.equals(treeBonuses)) return this;
            return new View(player, account, level, classLevel, classId, master, containers, loadouts, itemIds,
                    normalCapacity, equipmentInstances, newStellaItems, classBonuses, next, discardedEquipment,
                    discardedPets, discardedStellaItems, setMaster, bagAllowance);
        }

        /** 個体の内部データを公開・複製せず、表示の再利用可否を確認する。 */
        public boolean sameEquipmentInstance(View other, UUID id) {
            return id == null || Objects.equals(equipmentInstances.get(id), other.equipmentInstances.get(id));
        }

        public JsonObject equipmentInstance(UUID id) {
            var instance = id == null ? null : equipmentInstances.get(id);
            return instance == null ? null : instance.deepCopy();
        }

        public View withEquipment(UUID id, JsonObject updated) throws IOException {
            var previous = equipmentInstances.get(id);
            if (previous == null || updated == null || discardedEquipment.contains(id)
                    || !id.equals(uuid(updated, "equipmentInstanceId")) || !account.equals(uuid(updated, "accountId"))
                    || !Objects.equals(text(previous, "itemId"), text(updated, "itemId"))
                    || !array(previous, "statRolls").equals(array(updated, "statRolls")))
                throw new InvalidMove("所持している装備個体を確認できません");
            boolean inInventory = containers.values().stream().filter(Container::enabled)
                    .flatMap(holder -> holder.rows().stream()).anyMatch(row -> id.equals(row.instanceId()));
            if (!inInventory && !currentGear().containsValue(id))
                throw new InvalidMove("所持している装備個体を確認できません");
            var instances = new HashMap<>(equipmentInstances);
            instances.put(id, updated.deepCopy());
            return withInstances(instances);
        }

        public View withNewEquipment(UUID id, JsonObject created) throws IOException {
            String itemId = text(created, "itemId");
            var definition = itemId == null ? null : master.apply(itemId);
            if (equipmentInstances.containsKey(id) || !id.equals(uuid(created, "equipmentInstanceId"))
                    || !account.equals(uuid(created, "accountId")) || definition == null
                    || !(definition.get("equipment") instanceof JsonObject))
                throw new InvalidMove("新しい装備個体を確認できません");
            var instances = new HashMap<>(equipmentInstances);
            instances.put(id, created.deepCopy());
            return withInstances(instances);
        }

        View withInstances(Map<UUID, JsonObject> instances) throws IOException {
            if (instances.equals(equipmentInstances)) return this;
            var ids = new HashMap<>(itemIds);
            equipmentInstances.keySet().forEach(ids::remove);
            instances.forEach((id, instance) -> ids.put(id, text(instance, "itemId")));
            return new View(player, account, level, classLevel, classId, master, containers, loadouts, ids,
                    normalCapacity, instances, newStellaItems, classBonuses, treeBonuses, discardedEquipment, discardedPets,
                    discardedStellaItems, setMaster, bagAllowance);
        }

        public View withNewStellaItem(UUID id, JsonObject payload) throws IOException {
            if (id == null || payload == null) throw new InvalidMove("ステラアイテム個体が不正です");
            var next = new HashMap<>(newStellaItems);
            next.put(id, payload.deepCopy());
            return withNewStellaItems(next);
        }

        View withNewStellaItems(Map<UUID, JsonObject> pending) throws IOException {
            var next = pending == null ? Map.<UUID, JsonObject>of() : Map.copyOf(pending);
            if (next.equals(newStellaItems)) return this;
            return new View(player, account, level, classLevel, classId, master, containers, loadouts, itemIds,
                    normalCapacity, equipmentInstances, next, classBonuses, treeBonuses, discardedEquipment, discardedPets,
                    discardedStellaItems, setMaster, bagAllowance);
        }

        View withoutPendingStellaItems() throws IOException {
            return withNewStellaItems(Map.of());
        }

        public Entry row(UUID id) {
            return containers.values().stream().filter(Container::enabled)
                    .flatMap(i -> i.rows().stream()).filter(e -> e.id().equals(id)).findFirst().orElse(null);
        }

        public Entry entryAt(Slot position) {
            var physical = position.mirror();
            var inventory = containers.get(physical.type());
            if (inventory == null || !inventory.enabled()) return null;
            return inventory.rows().stream().filter(row -> Objects.equals(row.slot(), physical.index()))
                    .findFirst().orElse(null);
        }

        public View withContainers(Map<String, Container> changed) throws IOException {
            var merged = new HashMap<>(containers);
            merged.putAll(changed);
            return withState(merged, loadouts, discardedEquipment, discardedPets);
        }

        View withState(Map<String, Container> containers, Map<UUID, Loadout> loadouts,
                       Set<UUID> discardedEquipment, Set<UUID> discardedPets) throws IOException {
            return withState(containers, loadouts, discardedEquipment, discardedPets, discardedStellaItems);
        }

        View withState(Map<String, Container> containers, Map<UUID, Loadout> loadouts,
                       Set<UUID> discardedEquipment, Set<UUID> discardedPets,
                       Set<UUID> discardedStellaItems) throws IOException {
            if (this.containers.equals(containers) && this.loadouts.equals(loadouts)
                    && this.discardedEquipment.equals(discardedEquipment)
                    && this.discardedPets.equals(discardedPets)
                    && this.discardedStellaItems.equals(discardedStellaItems))
                return this;
            return new View(player, account, level, classLevel, classId, master, containers, loadouts, itemIds,
                    normalCapacity, equipmentInstances, newStellaItems, classBonuses, treeBonuses, discardedEquipment, discardedPets,
                    discardedStellaItems, setMaster, bagAllowance);
        }

        public Entry equippedPet() {
            var equipment = containers.get("EQUIP_SLOT");
            if (equipment == null || !equipment.enabled()) return null;
            return equipment.rows().stream()
                    .filter(e -> Integer.valueOf(7).equals(e.slot()) && "PET".equals(e.instanceType()))
                    .findFirst().orElse(null);
        }

        public boolean canUseEquipment(JsonObject gear) { return equipmentDenial(gear) == null; }

        public Denial equipmentDenial(JsonObject gear) {
            var requiredLevel = integer(gear, "requiredLevel");
            if (requiredLevel != null && level < requiredLevel)
                return new Denial("P_5284", requiredLevel.toString(), Integer.toString(level));
            var classes = array(gear, "requiredClasses");
            if (!classes.isEmpty()) {
                int minimum = Integer.MAX_VALUE;
                var labels = new ArrayList<String>();
                for (var requirement : classes) {
                    var condition = requirement instanceof JsonObject obj ? obj : null;
                    if (condition == null && !requirement.isJsonPrimitive()) continue;
                    String requiredClass = condition == null ? requirement.getAsString() : text(condition, "classId");
                    if (requiredClass == null && condition != null) requiredClass = text(condition, "class");
                    Integer configuredLevel = condition == null ? null : integer(condition, "level");
                    int needed = Math.max(1, configuredLevel == null ? 1 : configuredLevel);
                    labels.add(requiredClass + " Lv." + needed);
                    if (classId.equalsIgnoreCase(requiredClass)) minimum = Math.min(minimum, needed);
                }
                if (minimum == Integer.MAX_VALUE)
                    return new Denial("P_5285", String.join(", ", labels), classId);
                if (classLevel < minimum)
                    return new Denial("P_5286", classId, Integer.toString(minimum), Integer.toString(classLevel));
            }
            var requirementBonuses = SkillTreeStatOverlay.requirementBonuses(classBonuses, 5d, treeBonuses);
            for (var raw : array(gear, "requiredStatuses")) {
                if (!(raw instanceof JsonObject requirement)) return new Denial("inventory_move_denied");
                String rawStatus = text(requirement, "status");
                var required = requirement.get("value");
                if (rawStatus == null || required == null || required.isJsonNull())
                    return new Denial("inventory_move_denied");
                String status = rawStatus.strip().replace(' ', '_').replace('-', '_').toUpperCase(Locale.ROOT);
                double value = required.getAsDouble();
                double current = primaryBase(status) + requirementBonuses.getOrDefault(status, 0d);
                if (current < value) return new Denial("P_5275", ItemTooltip.statusLabel(status), number(value), number(current));
            }
            return null;
        }

        public int bagCapacity() {
            return Math.max(occupiedBagSlots, unlockedBagSlots());
        }

        public List<Entry> entries() {
            return containers.values().stream()
                    .filter(i -> i.enabled() && (i.type.equals("BAG") || i.type.equals("HOTBAR")))
                    .flatMap(i -> i.rows.stream())
                    .sorted(
                            Comparator.comparing(Entry::container)
                                    .thenComparing(
                                            Entry::slot, Comparator.nullsLast(Integer::compare)))
                    .toList();
        }

        Map<Slot, UUID> currentGear() throws IOException {
            if (active != null && !active.slots.isEmpty()) return active.slots;
            var fallback = new HashMap<Slot, UUID>();
            for (Slot gear : gearSlots()) {
                var mirror = gear.mirror();
                var c = containers.get(mirror.type());
                if (c == null || !c.enabled()) continue;
                for (Entry e : c.rows)
                    if (Objects.equals(e.slot, mirror.index())
                            && e.instanceId != null
                            && "EQUIPMENT".equals(e.instanceType)) {
                        if (fallback.put(gear, e.instanceId) != null)
                            throw new IOException("旧装備欄の個体が重複しています");
                    }
            }
            return fallback;
        }

        public List<Equipped> equipped() {
            try {
                return currentGear().entrySet().stream()
                        .map(e -> new Equipped(e.getKey(), itemIds.get(e.getValue()), e.getValue()))
                        .toList();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        public List<Preset> presets() {
            return loadouts.values().stream()
                    .map(Loadout::preset)
                    .sorted(Comparator.comparing(Preset::name))
                    .toList();
        }

        public boolean canMerge(Entry source, Entry target) {
            if (source == null
                    || target == null
                    || source.id.equals(target.id)
                    || source.instanceId != null
                    || target.instanceId != null
                    || !Objects.equals(source.itemId, target.itemId)
                    || !Objects.equals(source.category, target.category)
                    || !Objects.equals(source.metadata, target.metadata)) return false;
            JsonObject item = master.apply(source.itemId);
            return item != null && target.quantity < item.get("maxStack").getAsLong();
        }

        public View withProgress(QuestRewardProgress progress, JsonObject clazz) throws IOException {
            int nextLevel = progress.level();
            int nextClassLevel = progress.classLevel();
            return withClassLevels(classId, nextLevel, nextClassLevel, clazz);
        }

        View withClassLevels(String classId, int nextLevel, int nextClassLevel, JsonObject clazz) throws IOException {
            if (level == nextLevel && classLevel == nextClassLevel && this.classId.equals(classId)) return this;
            return new View(player, account, nextLevel, nextClassLevel, classId, master, containers, loadouts, itemIds,
                    bagSlots(nextLevel, nextClassLevel, clazz), equipmentInstances, newStellaItems,
                    classBonuses(clazz, nextClassLevel), treeBonuses, discardedEquipment, discardedPets, discardedStellaItems,
                    setMaster, bagAllowance);
        }

        /** キャラクターの進行情報を維持し、所持品・装備とその能力値を同じ表示版から作る。 */
        public CharacterState project(CharacterState previous) throws IOException {
            return project(previous, null);
        }

        public CharacterState project(CharacterState previous, QuestRewardProgress progress) throws IOException {
            if (!account.equals(previous.accountId()) || !player.equals(previous.playerId()))
                throw new IOException("所持品の所有者が一致しません");
            var rows = new ArrayList<CharacterState.Entry>();
            var hotbar = new HashMap<Integer, CharacterState.Item>();
            var hotbarInstances = new HashMap<Integer, JsonObject>();
            for (var holder : containers.values()) {
                if (!holder.enabled()) continue;
                for (var entry : holder.rows()) {
                    rows.add(new CharacterState.Entry(entry.container(), entry.slot(), entry.itemId(),
                            entry.category(), entry.quantity(), entry.instanceId()));
                    if (!"HOTBAR".equals(entry.container()) || entry.slot() == null
                            || entry.slot() < 1 || entry.slot() > 10) continue;
                    JsonObject instance = "EQUIPMENT".equals(entry.instanceType()) && entry.instanceId() != null
                            ? equipmentInstances.get(entry.instanceId()) : null;
                    var object = item(entry.itemId(), entry.quantity(), entry.instanceId(), instance, entry.metadata());
                    if (object != null) hotbar.put(entry.slot(), object);
                    if (instance != null) hotbarInstances.put(entry.slot(), instance);
                }
            }
            previous.entries().stream().filter(e -> !INVENTORIES.contains(e.inventory())).forEach(rows::add);
            var equipped = new ArrayList<CharacterState.Equipped>();
            for (var entry : currentGear().entrySet()) {
                UUID instanceId = entry.getValue();
                var instance = equipmentInstances.get(instanceId);
                var item = item(itemIds.get(instanceId), 1, instanceId, null, null);
                if (instance != null && item != null)
                    equipped.add(new CharacterState.Equipped(
                            entry.getKey().type(), entry.getKey().index(), item, instance));
            }
            var wornInstances = equipped.stream().map(CharacterState.Equipped::instance).toList();
            var definitions = new HashMap<String, JsonObject>();
            Function<String, JsonObject> itemMaster = id -> definitions.computeIfAbsent(id, master);
            var bonuses = progress == null ? previous.classBonuses() : classBonuses;
            var health = CharacterHealth.calculate(previous.mode(), level, classId, classLevel,
                    bonuses, wornInstances, hotbarInstances, itemMaster, setMaster, previous.treeBonuses());
            var mainHand = new HashMap<Integer, JsonObject>();
            hotbarInstances.forEach((slot, instance) -> {
                var displayed = hotbar.get(slot);
                if (slot <= 9 && displayed != null && displayed.quantity() == 1) mainHand.put(slot, instance);
            });
            var combat = CharacterCombat.calculate(previous.mode(), level, classId, classLevel,
                    bonuses, wornInstances, mainHand, itemMaster, previous.treeBonuses());
            return new CharacterState(player, account, previous.name(), previous.slotIndex(), previous.mode(),
                    progress == null ? previous.level() : progress.level(),
                    progress == null ? previous.experience() : progress.experience(), previous.classId(), previous.className(),
                    progress == null ? previous.classLevel() : progress.classLevel(),
                    progress == null ? previous.classExperience() : progress.classExperience(), previous.controlsVersion(),
                    previous.selectedHotbarSlot(), previous.yaw(), previous.pitch(),
                    progress == null ? previous.rebirth() : progress.rebirth(),
                    bonuses, rows, hotbar, equipped, previous.skills(), health, combat, previous.treeBonuses());
        }

        private CharacterState.Item item(String id, long quantity, UUID idOfInstance, JsonObject instance, String metadata) {
            var definition = id == null ? null : master.apply(id);
            return definition == null ? null : new CharacterState.Item(
                    id, text(definition, "name"), quantity, ItemAppearance.from(definition), idOfInstance, instance, metadata);
        }
    }

    static List<Slot> gearSlots() {
        var slots = new ArrayList<Slot>();
        for (var type : List.of("HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK"))
            slots.add(new Slot(type, 0));
        for (int i = 0; i < 10; i++) slots.add(new Slot("ACCESSORY", i));
        return slots;
    }

    public View load(UUID player, UUID account, MasterData.Snapshot masters) throws IOException {
        JsonObject a = api.inventoryAccount(player, account);
        int level = a.get("level").getAsInt(), classLevel = a.get("classLevel").getAsInt();
        String classId = text(a, "classId");
        var ids = new HashMap<UUID, String>();
        var neededInstances = new HashSet<UUID>();
        var cs = new HashMap<String, Container>();
        var loadouts = new LinkedHashMap<UUID, Loadout>();
        for (var raw : api.inventoryGet("Inventory?account_id=" + account).getAsJsonArray()) {
            var i = raw.getAsJsonObject();
            owned(i, account);
            String type = text(i, "inventoryType");
            if (!INVENTORIES.contains(type)
                    || !"GAME".equals(text(i, "inventoryProfile"))
                    || i.get("isDeleted").getAsBoolean()) continue;
            boolean enabled = i.get("isEnabled").getAsBoolean();
            UUID inventory = uuid(i, "inventoryId");
            var rows = new ArrayList<Entry>();
            var seen = new HashSet<Integer>();
            var rawEntries = enabled ? api.inventoryGet("Inventory/" + inventory + "/entries").getAsJsonArray()
                    : new JsonArray();
            for (var rawEntry : rawEntries) {
                var e = rawEntry.getAsJsonObject();
                if (!inventory.equals(uuid(e, "inventoryId")))
                    throw new IOException("所持枠の所有者が一致しません");
                if (e.get("isDeleted").getAsBoolean()) continue;
                Integer slot = integer(e, "slotIndex");
                String iid = text(e, "itemId"), instanceType = text(e, "instanceType");
                UUID instance = uuid(e, "instanceId");
                if ("EQUIPMENT".equalsIgnoreCase(instanceType)) {
                    instanceType = "EQUIPMENT";
                    if (instance != null) neededInstances.add(instance);
                }
                if (slot != null && !seen.add(slot)) throw new IOException("同じ所持枠に複数の行があります");
                if (uuid(e, "inventoryEntryId") == null
                        || text(e, "updatedAt") == null
                        || e.get("quantity").getAsLong() < 1)
                    throw new IOException("所持行の識別子・版または数量が不正です");
                rows.add(
                        new Entry(
                                uuid(e, "inventoryEntryId"),
                                type,
                                slot,
                                iid,
                                text(e, "itemCategory"),
                                instance,
                                instanceType,
                                e.get("quantity").getAsLong(),
                                text(e, "metadataJson"),
                                text(e, "updatedAt"),
                                text(e, "createdAt")));
            }
            if (inventory == null || text(i, "updatedAt") == null)
                throw new IOException("所持欄の識別子または版がありません");
            if (cs.put(
                            type,
                            new Container(
                                    inventory,
                                    type,
                                    integer(i, "slotCapacity"),
                                    text(i, "metadataJson"),
                                    text(i, "updatedAt"),
                                    rows,
                                    enabled))
                    != null) throw new IOException("同じ種類の所持欄が複数あります");
        }
        for (var row :
                api.inventoryGet(
                                "equipment/loadouts?account_id="
                                        + account
                                        + "&loadout_profile=GAME")
                        .getAsJsonArray()) {
            var l = row.getAsJsonObject();
            owned(l, account);
            if (l.get("isDeleted").getAsBoolean() || !"GAME".equals(text(l, "loadoutProfile")))
                continue;
            UUID id = uuid(l, "equipmentLoadoutId");
            if (id == null || text(l, "updatedAt") == null)
                throw new IOException("装備セットの識別子または版がありません");
            var slots = new HashMap<Slot, UUID>();
            var occupied = new HashSet<UUID>();
            for (var raw : l.getAsJsonArray("slots")) {
                var s = raw.getAsJsonObject();
                if (s.get("isDeleted").getAsBoolean()) continue;
                if (!id.equals(uuid(s, "equipmentLoadoutId")))
                    throw new IOException("装備プリセットの所有者が一致しません");
                var slot = new Slot(text(s, "slotType"), s.get("slotIndex").getAsInt());
                UUID instance = uuid(s, "equipmentInstanceId");
                if (instance == null || slots.put(slot, instance) != null || !occupied.add(instance))
                    throw new IOException("装備プリセットに重複があります");
                neededInstances.add(instance);
            }
            loadouts.put(
                    id,
                    new Loadout(
                            new Preset(
                                    id, text(l, "loadoutName"), l.get("isActive").getAsBoolean()),
                            text(l, "updatedAt"),
                            Map.copyOf(slots)));
        }
        var instances = readInstances(account, neededInstances);
        for (var pair : instances.entrySet()) ids.put(pair.getKey(), text(pair.getValue(), "itemId"));
        for (var container : List.copyOf(cs.values())) {
            var rows = new ArrayList<Entry>();
            for (var row : container.rows()) {
                if (row.instanceId() != null && "EQUIPMENT".equals(row.instanceType())) {
                    String id = ids.get(row.instanceId());
                    if (row.itemId() != null && !id.equalsIgnoreCase(row.itemId()))
                        throw new IOException("所持行と装備個体のアイテムが一致しません");
                    row = row.withItemId(id);
                }
                rows.add(row);
            }
            cs.put(container.type(), container.withRows(rows));
        }
        var view =
                new View(
                        player,
                        account,
                        level,
                        classLevel,
                        classId,
                        masters::item,
                        cs,
                        loadouts,
                        ids,
                        bagSlots(level, classLevel, masters.characterClass(classId)),
                        instances,
                        Map.of(),
                        classBonuses(masters.characterClass(classId), classLevel),
                        Map.of(),
                        Set.of(),
                        Set.of(),
                        Set.of(),
                        masters::equipmentSet, bagAllowance.apply(player, account));
        view.currentGear();
        return view;
    }

    static int bagSlots(int level, int classLevel, JsonObject cls) {
        double capacity = 36 + Math.max(0, level) / 5;

        if (cls != null)
            for (var key : List.of("baseStats", "growthPerLevel"))
                for (var raw : cls.getAsJsonArray(key)) {
                    var stat = raw.getAsJsonObject();
                    if ("INVENTORY_SLOTS".equals(text(stat, "status")))
                        capacity +=
                                stat.get("value").getAsDouble()
                                        * (key.equals("baseStats")
                                                ? 1
                                                : Math.max(0, classLevel - 1));
                }
        return Math.max(1, (int) Math.floor(capacity));
    }

    public void move(View view, Slot from, Slot to, UUID lease, UUID operationId)
            throws IOException {
        save(view, moveLocal(view, from, to, operationId), lease, operationId);
    }

    public void applyPreset(View view, UUID presetId, UUID lease, UUID operationId)
            throws IOException {
        Loadout target = view.loadouts.get(presetId);
        if (target == null) throw new InvalidMove("このキャラクターの装備セットではありません");
        JsonObject actual;
        try {
            actual = api.inventoryGet("equipment/loadouts/" + presetId).getAsJsonObject();
            owned(actual, view.account);
        } catch (IOException | RuntimeException failure) {
            throw new InvalidMove("装備セットを再確認できませんでした", failure);
        }
        if (!presetId.equals(uuid(actual, "equipmentLoadoutId"))
                || actual.get("isDeleted").getAsBoolean()
                || !target.version().equals(text(actual, "updatedAt")))
            throw new AstralApi.SnapshotConflict("装備セットが更新されました。もう一度選択してください");
        save(view, applyPresetLocal(view, presetId, operationId), lease, operationId);
    }

    public static View moveLocal(View view, Slot from, Slot to, UUID operation) throws IOException {
        var plan = new InventoryStorePlan(view, operation);
        plan.move(from, to);
        return plan.result();
    }

    public static View applyPresetLocal(View view, UUID preset, UUID operation) throws IOException {
        var plan = new InventoryStorePlan(view, operation);
        plan.preset(preset);
        return plan.result();
    }

    public static List<Entry> compactBag(List<Entry> rows) {
        var ordered = rows.stream().sorted(Comparator
                .comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Entry::id)).toList();
        var result = new ArrayList<Entry>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            var row = ordered.get(i);
            result.add(row.at(new Slot("BAG", i + 1), row.quantity(), row.id()));
        }
        return List.copyOf(result);
    }

    /** 共有取引 API が参照する基本の所持欄を、新規キャラクターにも用意する。 */
    public static View withTradeContainers(View view) throws IOException {
        var missing = new HashMap<String, Container>();
        for (String type : List.of("BAG", "CURRENCY")) {
            if (view.container(type) != null) continue;
            UUID id = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:" + type)
                    .getBytes(StandardCharsets.UTF_8));
            missing.put(type, new Container(id, type, null, null, null, List.of()));
        }
        return missing.isEmpty() ? view : view.withContainers(missing);
    }

    static View normalizeBag(View view) throws IOException {
        if (view == null) return null;
        var bag = view.container("BAG");
        if (bag == null || !bag.enabled()) return view;
        var packed = compactBag(bag.rows());
        if (new HashSet<>(packed).equals(new HashSet<>(bag.rows()))) return view;
        return view.withContainers(Map.of("BAG", bag.withRows(packed)));
    }

    /** 装備個体の保護フラグを切り替える。 */
    public static View setEquipmentProtected(View view, UUID instanceId, boolean protectedFlag) throws IOException {
        if (instanceId == null) throw new InvalidMove("対象の装備が見つかりません");
        var instance = view.equipmentInstance(instanceId);
        if (instance == null) throw new InvalidMove("対象の装備が見つかりません");
        boolean current = instance.has("isProtected") && !instance.get("isProtected").isJsonNull()
                && instance.get("isProtected").getAsBoolean();
        if (current == protectedFlag) return view;
        instance.addProperty("isProtected", protectedFlag);
        return view.withEquipment(instanceId, instance);
    }

    /** 確認画面で選ばれた所有行だけを破棄する。 */
    public static View discard(View view, Map<UUID, Long> amounts) throws IOException {
        return discard(view, amounts, false);
    }

    public static View discard(View view, Map<UUID, Long> amounts, boolean includeStorage) throws IOException {
        if (amounts.isEmpty()) return view;
        var discardedEquipment = new HashSet<>(view.discardedEquipment);
        var discardedPets = new HashSet<>(view.discardedPets);
        var discardedStellaItems = new HashSet<>(view.discardedStellaItems);
        var byType = new HashMap<String, List<Entry>>();
        for (var selection : amounts.entrySet()) {
            var row = view.row(selection.getKey());
            Long amount = selection.getValue();
            if (row == null || row.slot() == null || row.slot() < 1
                    || !(new Slot(row.container(), row.slot()).inventory()
                            || includeStorage && "STORAGE".equals(row.container()))
                    || row.container().equals("HOTBAR") && row.slot() > 9
                    || amount == null || amount < 1 || amount > row.quantity()
                    || row.instanceId() != null && amount != row.quantity())
                throw new InvalidMove("対象の所持品または数量が変わりました");
            if ("EQUIPMENT".equals(row.instanceType())) {
                var individual = view.equipmentInstance(row.instanceId());
                if (individual == null || individual.has("isProtected") && individual.get("isProtected").getAsBoolean()
                        || !array(individual, "nexusRegisteredBooks").isEmpty())
                    throw new InvalidMove(new Denial("P_5680"));
                discardedEquipment.add(row.instanceId());
            } else if (row.instanceId() != null && Set.of("PET", "PET_EGG")
                    .contains(Objects.toString(row.instanceType(), ""))) {
                discardedPets.add(row.instanceId());
            } else if (row.instanceId() != null && "STELLA_ITEM".equalsIgnoreCase(Objects.toString(row.instanceType(), ""))) {
                discardedStellaItems.add(row.instanceId());
            }
            var rows = byType.computeIfAbsent(row.container(),
                    type -> new ArrayList<>(view.container(type).rows()));
            rows.remove(row);
            if (amount < row.quantity())
                rows.add(row.at(new Slot(row.container(), row.slot()), row.quantity() - amount, row.id()));
        }
        var containers = new HashMap<>(view.containers);
        byType.forEach((type, rows) -> containers.put(type, view.container(type)
                .withRows(type.equals("BAG") ? compactBag(rows) : rows)));
        var loadouts = new LinkedHashMap<>(view.loadouts);
        if (!discardedEquipment.equals(view.discardedEquipment)) {
            loadouts.replaceAll((id, loadout) -> {
                var slots = new LinkedHashMap<>(loadout.slots());
                if (!slots.values().removeIf(discardedEquipment::contains)) return loadout;
                return new Loadout(loadout.preset(), loadout.version(), Map.copyOf(slots));
            });
        }
        return view.withState(containers, loadouts, discardedEquipment, discardedPets, discardedStellaItems);
    }

    /** 現在のかばん・ホットバー（遠隔アクセストークン所持時はストレージも含む）から習得素材の変更を計画する。 */
    public static View skillPayment(View view, UUID player, UUID account, Map<String, Long> requirements)
            throws IOException {
        requireSkillInventory(view, player, account);
        boolean includeStorage = StorageService.hasStorageRemoteAccessToken(view);
        var sourceRows = new ArrayList<>(view.entries());
        if (includeStorage) {
            var storage = view.container("STORAGE");
            if (storage != null && storage.enabled()) sourceRows.addAll(storage.rows());
        }
        var materials = sourceRows.stream().filter(InventoryStore::normalSkillMaterial)
                .sorted(Comparator.comparingInt((Entry row) -> skillMaterialContainerOrder(row.container()))
                        .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Entry::id)).toList();
        var payment = new HashMap<UUID, Long>();
        for (var requirement : requirements.entrySet()) {
            long remaining = requirement.getValue();
            if (remaining <= 0) throw new InvalidMove("スキル素材の必要数が不正です");
            for (var material : materials) {
                if (remaining == 0) break;
                if (!requirement.getKey().equalsIgnoreCase(material.itemId())) continue;
                long amount = Math.min(remaining, material.quantity() - payment.getOrDefault(material.id(), 0L));
                if (amount > 0) payment.merge(material.id(), amount, Long::sum);
                remaining -= amount;
            }
            if (remaining != 0) throw new InvalidMove("スキルの素材が不足しています");
        }
        return spendSkillMaterials(view, payment, includeStorage);
    }

    private static int skillMaterialContainerOrder(String container) {
        return switch (container) {
            case "BAG" -> 0;
            case "HOTBAR" -> 1;
            case "STORAGE" -> 2;
            default -> 3;
        };
    }

    /** シジル装着操作で選択したオーブ・シジル所持行を消費する。 */
    public static View skillSigilPayment(View view, UUID player, UUID account, Set<UUID> materials,
            JsonObject returnedItem, UUID operation) throws IOException {
        requireSkillInventory(view, player, account);
        var payment = new HashMap<UUID, Long>();
        for (var row : view.entries()) {
            if (!materials.contains(row.id())) continue;
            if (!normalSkillMaterial(row)) throw new InvalidMove("シジル操作の素材は個体を持たない所持行を選んでください");
            payment.put(row.id(), 1L);
        }
        if (!payment.keySet().equals(materials)) throw new InvalidMove("シジル操作の素材が見つかりません");
        var changed = spendSkillMaterials(view, payment, false);
        return returnedItem == null ? changed : returnSigil(changed, returnedItem, operation);
    }

    /** 通貨欄から指定した通常アストラルドの所持総数を返す。 */
    public static long astraldBalance(View view) {
        if (view == null) return 0L;
        var currency = view.container("CURRENCY");
        if (currency == null || !currency.enabled()) return 0L;
        long total = 0L;
        for (var row : currency.rows()) {
            if (isAstraldCurrency(row)) {
                total = total > Long.MAX_VALUE - row.quantity() ? Long.MAX_VALUE : total + row.quantity();
            }
        }
        return total;
    }

    /** 通常のスキル習得素材を指定個数だけバッグへ返却できるか判定する。 */
    public static boolean canReturnSkillItem(View view, JsonObject item, int amount) {
        if (view == null || item == null || amount <= 0) return false;
        var bag = view.container("BAG");
        if (bag != null && !bag.enabled()) return false;
        String itemId = text(item, "id");
        String category = text(item, "category");
        if (itemId == null || itemId.isBlank() || category == null || category.isBlank()) return false;
        int maxStack = Math.max(1, Objects.requireNonNullElse(integer(item, "maxStack"), 64));
        long remaining = amount;
        var occupied = new HashSet<Integer>();
        for (var row : bag == null ? List.<Entry>of() : bag.rows()) {
            if (row.slot() == null || row.slot() < 1 || row.slot() > view.unlockedBagSlots()) continue;
            occupied.add(row.slot());
            if (remaining > 0 && maxStack > 1 && normalSkillMaterial(row) && row.metadata() == null
                    && itemId.equalsIgnoreCase(row.itemId()) && category.equalsIgnoreCase(row.category())
                    && row.quantity() < maxStack) {
                remaining -= Math.min(remaining, maxStack - row.quantity());
            }
        }
        return remaining <= (long) (view.unlockedBagSlots() - occupied.size()) * maxStack;
    }

    /** 有償スキル忘却：アストラルドを消費し、初回習得素材をかばんへ返却する。 */
    public static View paidSkillForgetPayment(View view, UUID player, UUID account, long astraldCost,
            JsonObject returnedItem, int returnAmount, UUID operation) throws IOException {
        requireSkillInventory(view, player, account);
        if (astraldCost <= 0 || returnedItem == null || returnAmount <= 0) {
            throw new InvalidMove("有償忘却の条件が不正です");
        }
        String itemId = text(returnedItem, "id");
        String category = text(returnedItem, "category");
        if (itemId == null || itemId.isBlank() || category == null || category.isBlank()
                || "equipment".equalsIgnoreCase(category) || "pet".equalsIgnoreCase(category)) {
            throw new InvalidMove("返却素材を確認できないため有償忘却を利用できません");
        }
        var currency = view.container("CURRENCY");
        if (currency == null || !currency.enabled()) {
            throw new InvalidMove("アストラルドが不足しています");
        }
        long remainingCost = astraldCost;
        var currencyRows = new ArrayList<Entry>();
        for (var row : currency.rows()) {
            if (remainingCost > 0 && isAstraldCurrency(row)) {
                long used = Math.min(remainingCost, row.quantity());
                remainingCost -= used;
                if (used < row.quantity()) currencyRows.add(quantity(row, row.quantity() - used));
            } else {
                currencyRows.add(row);
            }
        }
        if (remainingCost > 0) {
            throw new InvalidMove("アストラルドが不足しています");
        }
        var bag = view.container("BAG");
        if (bag != null && !bag.enabled()) {
            throw new InvalidMove("バッグの空き枠が不足しています");
        }
        if (!canReturnSkillItem(view, returnedItem, returnAmount)) {
            throw new InvalidMove("バッグの空き枠が不足しています");
        }
        int maxStack = Math.max(1, Objects.requireNonNullElse(integer(returnedItem, "maxStack"), 64));
        var bagRows = new ArrayList<>(bag == null ? List.<Entry>of() : bag.rows());
        long remainingReturn = returnAmount;
        var occupied = new HashSet<Integer>();
        for (int index = 0; index < bagRows.size(); index++) {
            var row = bagRows.get(index);
            if (row.slot() == null || row.slot() < 1 || row.slot() > view.unlockedBagSlots()) continue;
            occupied.add(row.slot());
            if (remainingReturn > 0 && maxStack > 1 && normalSkillMaterial(row) && row.metadata() == null
                    && itemId.equalsIgnoreCase(row.itemId()) && category.equalsIgnoreCase(row.category())
                    && row.quantity() < maxStack) {
                long add = Math.min(remainingReturn, maxStack - row.quantity());
                bagRows.set(index, quantity(row, row.quantity() + add));
                remainingReturn -= add;
            }
        }
        int stackIndex = 0;
        for (int slot = 1; remainingReturn > 0 && slot <= view.unlockedBagSlots(); slot++) {
            if (occupied.contains(slot)) continue;
            long count = Math.min(remainingReturn, maxStack);
            UUID rowId = UUID.nameUUIDFromBytes((operation + "/returned-skill-item/" + stackIndex++).getBytes(StandardCharsets.UTF_8));
            bagRows.add(new Entry(rowId, "BAG", slot, itemId, category, null, null, count, null, null));
            remainingReturn -= count;
        }
        if (remainingReturn > 0) {
            throw new InvalidMove("バッグの空き枠が不足しています");
        }
        if (bag == null) {
            UUID bagId = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:BAG")
                    .getBytes(StandardCharsets.UTF_8));
            bag = new Container(bagId, "BAG", null, null, null, List.of());
        }
        return view.withContainers(Map.of(
                "CURRENCY", currency.withRows(currencyRows),
                "BAG", bag.withRows(bagRows)));
    }

    private static boolean isAstraldCurrency(Entry row) {
        return normalSkillMaterial(row) && "currency".equalsIgnoreCase(row.category())
                && (row.metadata() == null || row.metadata().isBlank())
                && ("99a00008".equalsIgnoreCase(row.itemId()) || "astrald".equalsIgnoreCase(row.itemId()));
    }

    private static void requireSkillInventory(View view, UUID player, UUID account) throws IOException {
        if (view == null || !view.playerId().equals(player) || !view.accountId().equals(account))
            throw new InvalidMove("スキル素材の所持者が一致しません");
    }

    private static boolean normalSkillMaterial(Entry row) {
        return row.quantity() > 0 && row.itemId() != null
                && row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank());
    }

    private static View spendSkillMaterials(View view, Map<UUID, Long> payment, boolean includeStorage) throws IOException {
        var changed = new HashMap<String, Container>();
        var containers = includeStorage ? List.of("BAG", "HOTBAR", "STORAGE") : List.of("BAG", "HOTBAR");
        for (var type : containers) {
            var holder = view.container(type);
            if (holder == null || !holder.enabled()) continue;
            var rows = new ArrayList<Entry>();
            boolean used = false;
            for (var row : holder.rows()) {
                long spent = payment.getOrDefault(row.id(), 0L);
                used |= spent > 0;
                if (spent < row.quantity()) rows.add(spent == 0 ? row : quantity(row, row.quantity() - spent));
            }
            if (used) changed.put(type, holder.withRows(type.equals("BAG") ? compactBag(rows) : rows));
        }
        return view.withContainers(changed);
    }

    private static View returnSigil(View view, JsonObject item, UUID operation) throws IOException {
        String itemId = text(item, "id");
        int maxStack = Math.max(1, integer(item, "maxStack"));
        var bag = view.container("BAG");
        if (bag != null && !bag.enabled()) throw new InvalidMove("シジルを戻せるバッグがありません");
        var rows = new ArrayList<>(bag == null ? List.<Entry>of() : bag.rows());
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (normalSkillMaterial(row) && "sigil".equalsIgnoreCase(row.category()) && itemId.equalsIgnoreCase(row.itemId())
                    && row.metadata() == null && row.quantity() < maxStack && row.slot() != null
                    && row.slot() > 0 && row.slot() <= view.unlockedBagSlots()) {
                rows.set(index, quantity(row, row.quantity() + 1));
                return view.withContainers(Map.of("BAG", bag.withRows(rows)));
            }
        }
        var occupied = new HashSet<Integer>();
        rows.forEach(row -> occupied.add(row.slot()));
        int slot = 1;
        while (occupied.contains(slot)) slot++;
        if (slot > view.unlockedBagSlots()) throw new InvalidMove("シジルを戻すバッグの空きがありません");
        UUID rowId = UUID.nameUUIDFromBytes((operation + "/returned-sigil").getBytes(StandardCharsets.UTF_8));
        rows.add(new Entry(rowId, "BAG", slot, itemId, "sigil", null, null, 1, null, null));
        if (bag == null) {
            UUID bagId = UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + view.accountId() + ":GAME:BAG")
                    .getBytes(StandardCharsets.UTF_8));
            bag = new Container(bagId, "BAG", null, null, null, List.of());
        }
        return view.withContainers(Map.of("BAG", bag.withRows(rows)));
    }

    private static Entry quantity(Entry row, long amount) {
        return new Entry(row.id(), row.container(), row.slot(), row.itemId(), row.category(), row.instanceId(),
                row.instanceType(), amount, row.metadata(), row.updatedAt(), row.createdAt());
    }

    public static View configureSkillDisk(View view, Entry expected, CastDiskSettings settings, int activeSlots)
            throws IOException {
        var row = requireSkillDisk(view, expected);
        if (settings.actionSlotIndex() < -1 || settings.actionSlotIndex() >= activeSlots
                || settings.weaponHotbarSlot() < -1 || settings.weaponHotbarSlot() >= 9) {
            throw new InvalidMove("使用できないキャストディスク枠です");
        }
        String metadata = settings.write(row.metadata());
        if (Objects.equals(row.metadata(), metadata)) return view;
        var holder = view.container("HOTBAR");
        var rows = new ArrayList<>(holder.rows());
        rows.set(rows.indexOf(row), new Entry(row.id(), row.container(), row.slot(), row.itemId(), row.category(),
                row.instanceId(), row.instanceType(), row.quantity(), metadata, row.updatedAt(), row.createdAt()));
        return view.withContainers(Map.of("HOTBAR", holder.withRows(rows)));
    }

    public static View wearSkillDisk(View view, Entry expected) throws IOException {
        var row = requireSkillDisk(view, expected);
        var instance = view.equipmentInstance(row.instanceId());
        var plan = CastDiskDurability.prepare(view.accountId(), row, instance, view.master.apply(row.itemId()));
        instance.addProperty("durabilityValue", plan.remaining());
        return view.withEquipment(row.instanceId(), instance);
    }

    /** Apply a frozen gathering wear roll to the captured tool, never the current hotbar selection. */
    public static View wearGatheringTool(View view, UUID captured, boolean selectedByReward) throws IOException {
        if (!selectedByReward || captured == null) return view;
        var row = view.entries().stream().filter(entry -> captured.equals(entry.instanceId())
                && "EQUIPMENT".equals(entry.instanceType()) && "equipment".equalsIgnoreCase(entry.category()))
                .findFirst().orElse(null);
        if (row == null) return view;
        var instance = view.equipmentInstance(captured);
        if (instance == null || !view.accountId().equals(uuid(instance, "accountId"))) return view;
        var master = view.master.apply(row.itemId());
        if (master == null || !master.has("equipment") || !master.get("equipment").isJsonObject()) return view;
        var equipment = master.getAsJsonObject("equipment");
        if (!"TOOL".equalsIgnoreCase(text(equipment, "slot"))) return view;
        var max = instance.get("durabilityMax");
        var value = instance.get("durabilityValue");
        if (max == null || max.isJsonNull() || value == null || value.isJsonNull()
                || max.getAsInt() <= 0 || value.getAsInt() <= 0) return view;
        var rules = equipment.get("durability");
        int wear = 1;
        if (rules instanceof JsonObject durability && durability.get("consume") instanceof com.google.gson.JsonPrimitive consume
                && consume.isNumber()) wear = Math.max(1, consume.getAsInt());
        instance.addProperty("durabilityValue", Math.max(0, value.getAsInt() - wear));
        return view.withEquipment(captured, instance);
    }

    private static Entry requireSkillDisk(View view, Entry expected) throws IOException {
        var row = view.row(expected.id());
        if (row == null || !row.equals(expected) || !"HOTBAR".equals(row.container())
                || row.slot() == null || row.slot() < 1 || row.slot() > 9 || row.quantity() != 1
                || row.instanceId() == null || !"EQUIPMENT".equals(row.instanceType())
                || !"equipment".equalsIgnoreCase(row.category()) || row.itemId() == null
                || !CastDiskSettings.isSkillDisk(view.master.apply(row.itemId()))) {
            throw new InvalidMove("操作対象のキャストディスクが変わりました");
        }
        return row;
    }

    View saveSkill(View baseline, View working, UUID lease, UUID operation, AstralApi.SkillWrite skill) throws IOException {
        var payload = InventoryStoreSnapshot.payload(baseline, working);
        var ack = api.findInventorySnapshot(baseline.account, operation);
        if (ack == null) {
            if (!api.hasCharacterRuntime(baseline.player, baseline.account, lease))
                throw new IOException("習得スキルを保存できる参加セッションがありません");
            try {
                ack = api.saveSkillInventorySnapshot(baseline.player, baseline.account, lease, operation, payload, skill);
            } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
                ack = api.findInventorySnapshot(baseline.account, operation);
                if (ack == null) {
                    // リースやゲートウェイの拒否だけでは、応答を失った先行要求の結果は判定できない。
                    if ((rejected instanceof AstralApi.SnapshotConflict conflict
                                && (conflict.authorityLost() || conflict.selectionChanged()))
                            || (rejected instanceof AstralApi.RequestRejected request
                                && (request.status() == 401 || request.status() == 403
                                    || request.status() == 408 || request.status() == 425 || request.status() == 429))) {
                        throw new IOException("習得スキルの確定結果を引き続き確認します", rejected);
                    }
                    throw rejected;
                }
            }
        }
        AstralApi.requireSkillAcknowledgement(skill, ack);
        return InventoryStoreSnapshot.acknowledge(baseline, working, payload, ack);
    }

    public View save(View baseline, View working, UUID lease, UUID operation) throws IOException {
        return save(baseline, working, lease, operation, false);
    }

    View saveQuestReward(View baseline, View working, UUID lease, UUID operation, JsonObject quest,
                         JsonObject progress, boolean retry) throws IOException {
        var inventories = InventoryStoreSnapshot.payload(baseline, working);
        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveQuestSnapshot(baseline.player, baseline.account, operation, quest, lease, inventories, progress);
        AstralApi.confirmQuestSnapshot(ack, quest, progress);
        return InventoryStoreSnapshot.acknowledge(baseline, working, inventories, ack);
    }

    /** Isolated gathering verification only. A lost response is reconciled by read, not by another mutation. */
    public final class PreparedGatheringReward {
        private final View baseline, working;
        private final JsonObject inventory, quest, progress;
        private final UUID operation;

        private PreparedGatheringReward(View baseline, View working, UUID operation, JsonObject quest,
                                        JsonObject progress) throws IOException {
            this.baseline = baseline;
            this.working = working;
            this.operation = operation;
            this.inventory = InventoryStoreSnapshot.payload(baseline, working);
            this.quest = quest == null ? null : quest.deepCopy();
            this.progress = progress == null ? null : progress.deepCopy();
        }

        public View submit(UUID lease) throws IOException {
            var ack = api.savePreparedGatheringSnapshot(baseline.player, baseline.account, operation, lease,
                    inventory, quest, progress);
            return InventoryStoreSnapshot.acknowledge(baseline, working, inventory, ack);
        }

        public View reconcile() throws IOException {
            var ack = api.findInventorySnapshot(baseline.account, operation);
            if (ack == null) return null;
            AstralApi.confirmPreparedGatheringSnapshot(ack, quest, progress);
            return InventoryStoreSnapshot.acknowledge(baseline, working, inventory, ack);
        }
    }

    public PreparedGatheringReward prepareGatheringReward(View baseline, View working, UUID operation,
                                                           JsonObject quest, JsonObject progress) throws IOException {
        return new PreparedGatheringReward(baseline, working, operation, quest, progress);
    }

    /** 決済の再送時に、初回と同一の変更・操作 ID を使う。 */
    public final class PreparedSettlement {
        private final View baseline, working;
        private final JsonObject payload;
        private final UUID operation;

        private PreparedSettlement(View baseline, View working, UUID operation) throws IOException {
            this.baseline = baseline;
            this.working = working;
            this.operation = operation;
            payload = InventoryStoreSnapshot.payload(baseline, working);
        }

        public View commit(UUID lease, boolean retry) throws IOException {
            if (payload.isEmpty()) return baseline;
            try {
                var ack = retry ? findReceipt() : null;
                if (ack == null) {
                    if (retry && !api.hasCharacterRuntime(baseline.player, baseline.account, lease)) {
                        api.inventoryAccount(baseline.player, baseline.account);
                        throw new AstralApi.CommerceUncertain("決済を再確認するための保存権限がありません");
                    }
                    try {
                        ack = api.saveSettlementSnapshot(baseline.player, baseline.account, lease, operation, payload);
                    } catch (AstralApi.SnapshotConflict conflict) {
                        // リース更新後の再送では、先行要求の受領台帳が競合の理由になり得る。
                        if (!retry) throw conflict;
                        ack = findReceipt();
                        if (ack == null) {
                            if (conflict.authorityLost())
                                throw new AstralApi.CommerceUncertain("決済を再確認するための保存権限がありません", conflict);
                            throw conflict;
                        }
                    }
                }
                return InventoryStoreSnapshot.acknowledge(baseline, working, payload, ack);
            } catch (AstralApi.RequestRejected rejected) {
                if (retry && (rejected.status() == 401 || rejected.status() == 403))
                    throw new AstralApi.CommerceUncertain("所持品と決済の確定結果を確認できません", rejected);
                throw rejected;
            } catch (AstralApi.SnapshotConflict | AstralApi.CommerceUncertain rejected) {
                throw rejected;
            } catch (IOException uncertain) {
                throw new AstralApi.CommerceUncertain("所持品と決済の確定結果を確認できません", uncertain);
            }
        }

        private JsonObject findReceipt() throws AstralApi.CommerceUncertain {
            try {
                return api.findInventorySnapshot(baseline.account, operation);
            } catch (IOException unavailable) {
                throw new AstralApi.CommerceUncertain("所持品と決済の確定結果を照会できません", unavailable);
            }
        }

        public boolean reloadAfterCommit() {
            return payload.has("deletedEquipmentInstanceIds")
                    || payload.has("deletedPetInstanceIds")
                    || payload.has("deletedStellaItemInstanceIds");
        }
    }

    public PreparedSettlement prepareSettlement(View baseline, View working, UUID operation) throws IOException {
        return new PreparedSettlement(baseline, working, operation);
    }

    View saveAdventureReward(View baseline, View working, UUID lease, UUID operation, JsonObject adventure,
                              JsonObject progress, boolean retry) throws IOException {
        var inventories = InventoryStoreSnapshot.payload(baseline, working);
        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveAdventureSnapshot(baseline.player, baseline.account, operation, lease,
                    inventories, adventure, progress);
        AstralApi.confirmAdventureSnapshot(ack, adventure, progress);
        return InventoryStoreSnapshot.acknowledge(baseline, working, inventories, ack);
    }

    /** メールの既存個体を空きバッグ枠へ仮配置する。保存・公開はまだ行わない。 */
    public InventoryItemGrant.Result stageExistingMailIndividual(View view, String item, UUID id, String category)
            throws IOException {
        String type = switch (category) {
            case "equipment" -> "EQUIPMENT";
            case "pet" -> "PET";
            case "pet_egg" -> "PET_EGG";
            default -> throw new InvalidMove("添付個体の種別を確認できません");
        };
        if (new UUID(0, 0).equals(id) || view.equipmentInstances.containsKey(id)
                || view.containers.values().stream().flatMap(container -> container.rows().stream())
                        .anyMatch(row -> id.equals(row.instanceId()))
                || view.loadouts.values().stream().anyMatch(loadout -> loadout.slots().containsValue(id)))
            throw new InvalidMove("添付個体はすでに所持しています");
        var bag = view.container("BAG");
        if (bag != null && !bag.enabled()) return new InventoryItemGrant.Result(view, 0);
        bag = InventoryItemGrant.container(view, "BAG");
        var used = new HashSet<Integer>();
        bag.rows().forEach(row -> used.add(row.slot()));
        int slot = 1;
        while (slot <= view.unlockedBagSlots() && used.contains(slot)) slot++;
        if (slot > view.unlockedBagSlots()) return new InventoryItemGrant.Result(view, 0);

        var instances = new HashMap<>(view.equipmentInstances);
        if ("EQUIPMENT".equals(type)) {
            var existing = readInstances(view.account, Set.of(id)).get(id);
            if (!item.equalsIgnoreCase(text(existing, "itemId")) || text(existing, "updatedAt") == null
                    || text(existing, "updatedAt").isBlank())
                throw new InvalidMove("添付装備の種類または保存版が一致しません");
            instances.put(id, existing);
        } else {
            var pet = api.loadOwnedPetInstance(view.account, id);
            try {
                owned(pet, view.account);
                if (!id.equals(uuid(pet, "instanceId")) || !item.equalsIgnoreCase(text(pet, "itemId"))
                        || !"WILD".equals(text(pet, "origin"))
                        || !(pet.get("isEgg") instanceof com.google.gson.JsonPrimitive egg) || !egg.isBoolean()
                        || egg.getAsBoolean() != "PET_EGG".equals(type))
                    throw new InvalidMove("添付ペットの所有者・種類を確認できません");
            } catch (RuntimeException invalid) {
                throw new InvalidMove("添付ペットの照会結果を確認できません", invalid);
            }
        }
        var rows = new ArrayList<>(bag.rows());
        rows.add(new Entry(UUID.randomUUID(), "BAG", slot, item, category, id, type,
                1, null, null, java.time.Instant.now().toString()));
        return new InventoryItemGrant.Result(view.withContainers(Map.of("BAG", bag.withRows(rows)))
                .withInstances(instances), 1);
    }

    View saveMailClaim(View baseline, View working, UUID lease, UUID operation, JsonObject mailClaim,
                       Set<UUID> existingMailEquipment, boolean retry) throws IOException {
        // 読み込んだ既存装備は、新規作成や更新ではなくバッグの参照だけを保存する。
        var normallyLoaded = new HashMap<>(baseline.equipmentInstances);
        for (UUID id : existingMailEquipment) {
            var instance = working.equipmentInstances.get(id);
            if (instance == null || normallyLoaded.putIfAbsent(id, instance) != null)
                throw new IOException("既存の添付装備を確定できません");
        }
        var before = baseline.withInstances(normallyLoaded);
        var inventories = InventoryStoreSnapshot.payload(before, working);
        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveMailClaimSnapshot(baseline.player, baseline.account, operation, lease, inventories, mailClaim);
        AstralApi.confirmMailClaimSnapshot(ack, mailClaim);
        return InventoryStoreSnapshot.acknowledge(before, working, inventories, ack);
    }

    View saveLoginBonus(View baseline, View working, UUID lease, UUID operation,
                        java.time.LocalDate date, long revision, boolean retry) throws IOException {
        var inventories = InventoryStoreSnapshot.payload(baseline, working);
        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveLoginBonusSnapshot(baseline.player, baseline.account, operation, lease,
                    inventories, date, revision);
        AstralApi.confirmLoginBonusSnapshot(ack, date, revision);
        return InventoryStoreSnapshot.acknowledge(baseline, working, inventories, ack);
    }

    View save(View baseline, View working, UUID lease, UUID operation, boolean retry) throws IOException {
        var payload = InventoryStoreSnapshot.payload(baseline, working);
        if (payload.isEmpty()) return baseline;
        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveInventorySnapshot(baseline.player, baseline.account, lease, operation, payload);
        return InventoryStoreSnapshot.acknowledge(baseline, working, payload, ack);
    }

    View acknowledgeIfSaved(View baseline, View working, UUID operation) throws IOException {
        var ack = api.findInventorySnapshot(baseline.account, operation);
        return ack == null ? null : InventoryStoreSnapshot.acknowledge(baseline, working,
                InventoryStoreSnapshot.payload(baseline, working), ack);
    }

    View saveWaystoneUnlock(View baseline, View working, UUID lease, UUID operation, String waystone, boolean retry)
            throws IOException {
        var payload = InventoryStoreSnapshot.payload(baseline, working);
        var ids = new JsonArray();
        ids.add(waystone);
        var section = new JsonObject();
        section.addProperty("clientRevision", 0);
        section.add("unlockedWaystoneIds", ids);
        payload.add("waystones", section);

        var ack = retry ? api.findInventorySnapshot(baseline.account, operation) : null;
        if (ack == null)
            ack = api.saveInventorySnapshot(baseline.player, baseline.account, lease, operation, payload);
        try {
            var saved = ack.getAsJsonObject("waystones");
            if (saved.get("clientRevision").getAsLong() != 0 || !ids.equals(saved.get("unlockedWaystoneIds")))
                throw new IllegalArgumentException("waystones");
        } catch (RuntimeException invalid) {
            throw new IOException("ウェイストーンの解放結果を確認できません", invalid);
        }
        return InventoryStoreSnapshot.acknowledge(baseline, working, payload, ack);
    }

    private Map<UUID, JsonObject> readInstances(UUID account, Set<UUID> ids) throws IOException {
        if (ids.isEmpty()) return Map.of();
        var tasks = new ArrayList<Callable<Map.Entry<UUID, JsonObject>>>();
        for (UUID id : ids) tasks.add(ApiConnectionStatus.forCurrentAudience(() -> Map.entry(id, readInstance(account, id))));
        try (var executor = Executors.newFixedThreadPool(Math.min(4, ids.size()), Thread.ofVirtual().factory())) {
            var instances = new HashMap<UUID, JsonObject>();
            for (var response : executor.invokeAll(tasks)) {
                var pair = response.get();
                instances.put(pair.getKey(), pair.getValue());
            }
            return instances;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("装備個体の読み込みが中断されました", stopped);
        } catch (ExecutionException invalid) {
            throw new IOException("装備個体の読み込みに失敗しました", invalid.getCause());
        }
    }

    private JsonObject readInstance(UUID account, UUID id) throws IOException, InterruptedException {
        INSTANCE_REQUESTS.acquire();
        try {
            var instance = api.inventoryGet("equipment/instances/" + id).getAsJsonObject();
            owned(instance, account);
            if (!id.equals(uuid(instance, "equipmentInstanceId")) || text(instance, "itemId") == null)
                throw new IOException("装備個体の識別子が一致しません");
            return instance;
        } finally {
            INSTANCE_REQUESTS.release();
        }
    }

    private static void owned(JsonObject o, UUID account) throws IOException {
        if (!account.equals(uuid(o, "accountId"))) throw new IOException("キャラクターの所有者が一致しません");
    }

    static String text(JsonObject o, String k) {
        var f = o.get(k);
        return f == null || f.isJsonNull() ? null : f.getAsString();
    }

    static UUID uuid(JsonObject o, String k) {
        var v = text(o, k);
        return v == null ? null : UUID.fromString(v);
    }

    static Integer integer(JsonObject o, String k) {
        var v = o.get(k);
        return v == null || v.isJsonNull() ? null : v.getAsInt();
    }

    static JsonArray array(JsonObject o, String key) {
        return o != null && o.get(key) instanceof JsonArray values ? values : new JsonArray();
    }

    private static double primaryBase(String status) {
        return switch (status) {
            case "STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK" -> 5d;
            default -> 0d;
        };
    }

    private static String number(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static Map<String, Double> classBonuses(JsonObject definition, int level) {
        var result = new HashMap<String, Double>();
        Integer maximum = definition == null ? null : integer(definition, "maxLevel");
        int growth = Math.clamp(level, 1, maximum == null ? 100 : Math.max(1, maximum)) - 1;
        for (var key : List.of("baseStats", "growthPerLevel")) {
            for (var value : array(definition, key)) {
                var stat = value.getAsJsonObject();
                result.merge(text(stat, "status"), stat.get("value").getAsDouble()
                        * (key.equals("baseStats") ? 1 : growth), Double::sum);
            }
        }
        return result;
    }
}
