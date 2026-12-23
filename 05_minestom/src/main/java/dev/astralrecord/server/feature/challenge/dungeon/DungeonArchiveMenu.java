package dev.astralrecord.server.feature.challenge.dungeon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.ChallengeCatalog;
import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.challenge.ChallengeMasterValues;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** ダンジョン外でカルトグラフを右クリックした際に、踏破済みダンジョン回数と設定報酬一覧を表示する。 */
public final class DungeonArchiveMenu {
    public static final int SIZE = 54;
    public static final int CONTENT_SIZE = 45;
    public static final int PREVIOUS_SLOT = 45;
    public static final int BACK_SLOT = 49;
    public static final int NEXT_SLOT = 53;

    private static final System.Logger LOG = System.getLogger(DungeonArchiveMenu.class.getName());
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    private static final Component DIVIDER = Component.text("◈───────────◈", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter
            .ofPattern("yyyy/MM/dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    /** API または直近クリアの踏破記録。 */
    public record RecordEntry(String dungeonId, long clearCount, Instant lastClearedAt) {
        public RecordEntry {
            dungeonId = dungeonId == null ? "" : dungeonId.trim();
        }
    }

    /** 一覧に表示するダンジョン踏破記録。 */
    public record ArchiveDungeon(
            String dungeonId,
            String displayName,
            long clearCount,
            Instant lastClearedAt,
            List<ArchiveReward> rewards
    ) {
        public ArchiveDungeon {
            rewards = List.copyOf(rewards);
        }
    }

    /** 詳細画面に表示する獲得可能アイテム。 */
    public record ArchiveReward(String itemId, String amount, double rate) {}

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final MessageCatalog messages;
    private final Supplier<ChallengeCatalog> catalogSupplier;
    private final Set<UUID> loadingAccounts = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Map<String, RecordEntry>> optimisticByAccount = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> lastKnownCountsByAccount = new ConcurrentHashMap<>();

    public DungeonArchiveMenu(
            AstralApi api,
            PlayerSessions sessions,
            MasterData masters,
            MessageCatalog messages,
            Supplier<ChallengeCatalog> catalogSupplier
    ) {
        this.api = Objects.requireNonNull(api);
        this.sessions = Objects.requireNonNull(sessions);
        this.masters = Objects.requireNonNull(masters);
        this.messages = Objects.requireNonNull(messages);
        this.catalogSupplier = Objects.requireNonNull(catalogSupplier);
    }

    /** 踏破直後に API 保存完了前でも一覧へ反映できるよう楽観記録を積む。 */
    public void recordClear(UUID accountId, String dungeonId, Instant clearedAt) {
        if (accountId == null || dungeonId == null || dungeonId.isBlank() || clearedAt == null) return;
        String id = dungeonId.trim();
        optimisticByAccount.compute(accountId, (ignored, current) -> {
            Map<String, RecordEntry> next = current == null ? new LinkedHashMap<>() : new LinkedHashMap<>(current);
            RecordEntry previous = next.get(id);
            long known = lastKnownCountsByAccount.getOrDefault(accountId, Map.of()).getOrDefault(id, 0L);
            long base = previous == null ? known : Math.max(previous.clearCount(), known);
            Instant latest = previous != null && previous.lastClearedAt().isAfter(clearedAt)
                    ? previous.lastClearedAt() : clearedAt;
            next.put(id, new RecordEntry(id, base + 1L, latest));
            return next;
        });
    }

    /** 切断時にアカウントの楽観キャッシュを破棄する。 */
    public void clearAccount(UUID accountId) {
        if (accountId == null) return;
        optimisticByAccount.remove(accountId);
        lastKnownCountsByAccount.remove(accountId);
    }

    /** API から踏破記録を非同期で取得し、一覧画面を開く。 */
    public void open(Player player, Session session) {
        if (player == null || session == null || !player.isOnline() || player.getOpenInventory() != null) return;
        var character = session.character;
        if (character == null || !character.gameplay() || session.joining || session.reloading || session.transferring) {
            return;
        }
        UUID accountId = character.accountId();
        long generation = session.characterGeneration;
        String lang = session.language;
        if (!loadingAccounts.add(accountId)) {
            messages.sendSystem(player, lang, "P_7065");
            return;
        }
        var stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
        messages.sendSystem(player, lang, "P_7065");
        CompletableFuture.supplyAsync(() -> {
            try {
                return parseRecords(api.adventureDungeonRecords(accountId));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }).whenComplete((loaded, error) -> {
            if (error != null) ServerExceptions.report("DungeonArchiveMenu#open", error);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                loadingAccounts.remove(accountId);
                if (!player.isOnline() || !isCurrentAccount(player, accountId, generation)) return;
                if (error != null || loaded == null) {
                    GuiSound.DENY.play(player);
                    messages.sendSystem(player, lang, "P_7066");
                    return;
                }
                List<RecordEntry> merged = mergeWithCache(accountId, loaded);
                if (!stillVisiting.getAsBoolean()) return;
                Session current = sessions.get(player);
                if (current == null) return;
                MasterData.Snapshot defs = current.inventoryDefinitions == null
                        ? masters.snapshot() : current.inventoryDefinitions;
                List<ArchiveDungeon> entries = buildArchive(merged, catalogSupplier.get());
                openList(
                        player,
                        accountId,
                        generation,
                        entries,
                        0,
                        current.language,
                        current.guiPackReady,
                        BedrockInventoryBridge.isBedrock(player),
                        defs,
                        GuiSound.OPEN
                );
            });
        });
    }

    private List<RecordEntry> mergeWithCache(UUID accountId, List<RecordEntry> loaded) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (RecordEntry record : loaded) {
            counts.put(record.dungeonId(), record.clearCount());
        }
        lastKnownCountsByAccount.put(accountId, Map.copyOf(counts));

        Map<String, RecordEntry> optimistic = optimisticByAccount.get(accountId);
        List<RecordEntry> merged = mergeRecords(loaded, optimistic);
        optimisticByAccount.compute(accountId, (ignored, current) -> {
            if (current == null || current.isEmpty()) return null;
            Map<String, RecordEntry> remaining = new LinkedHashMap<>(current);
            for (RecordEntry record : loaded) {
                RecordEntry pending = remaining.get(record.dungeonId());
                if (pending != null && record.clearCount() >= pending.clearCount()) {
                    remaining.remove(record.dungeonId());
                }
            }
            return remaining.isEmpty() ? null : remaining;
        });
        return merged;
    }

    private void openList(
            Player player,
            UUID accountId,
            long generation,
            List<ArchiveDungeon> entries,
            int requestedPage,
            String lang,
            boolean javaPack,
            boolean bedrock,
            MasterData.Snapshot defs,
            GuiSound cue
    ) {
        if (!player.isOnline() || !isCurrentAccount(player, accountId, generation)) return;
        int totalPages = Math.max(1, Math.ceilDiv(entries.size(), CONTENT_SIZE));
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        int start = page * CONTENT_SIZE;
        int end = Math.min(start + CONTENT_SIZE, entries.size());

        Component title = messages.component(lang, "P_7068");
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        fillPanels(menu);
        if (entries.isEmpty()) {
            menu.setItemStack(22, ActionMenu.control(ItemStack.of(Material.MAP)
                    .withCustomName(messages.component(lang, "P_7067")
                            .decoration(TextDecoration.ITALIC, false))));
        } else {
            for (int index = start; index < end; index++) {
                ArchiveDungeon entry = entries.get(index);
                menu.button(index - start, dungeonItem(entry, lang, javaPack, bedrock), () -> {
                    if (!isCurrentAccount(player, accountId, generation)) return;
                    openDetails(player, accountId, generation, entries, entry, page, 0, lang, javaPack, bedrock, defs, GuiSound.SELECT);
                });
            }
        }
        renderNavigation(
                menu,
                player,
                page,
                totalPages,
                lang,
                false,
                () -> openList(player, accountId, generation, entries, page - 1, lang, javaPack, bedrock, defs, GuiSound.PAGE),
                () -> openList(player, accountId, generation, entries, page + 1, lang, javaPack, bedrock, defs, GuiSound.PAGE),
                () -> {
                    GuiSound.CLOSE.play(player);
                    player.closeInventory();
                }
        );
        if (BedrockInventoryBridge.open(player, menu) != null && cue != null) cue.play(player);
    }

    private void openDetails(
            Player player,
            UUID accountId,
            long generation,
            List<ArchiveDungeon> entries,
            ArchiveDungeon dungeon,
            int listPage,
            int requestedPage,
            String lang,
            boolean javaPack,
            boolean bedrock,
            MasterData.Snapshot defs,
            GuiSound cue
    ) {
        if (!player.isOnline() || !isCurrentAccount(player, accountId, generation)) return;
        List<ArchiveReward> rewards = dungeon.rewards();
        int totalPages = Math.max(1, Math.ceilDiv(rewards.size(), CONTENT_SIZE));
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        int start = page * CONTENT_SIZE;
        int end = Math.min(start + CONTENT_SIZE, rewards.size());

        Component dungeonTitle = legacyName(dungeon.displayName()).colorIfAbsent(NamedTextColor.GOLD);
        Component title = messages.component(lang, "P_7072", dungeonTitle);
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        fillPanels(menu);
        if (rewards.isEmpty()) {
            menu.setItemStack(22, ActionMenu.control(ItemStack.of(Material.CHEST)
                    .withCustomName(messages.component(lang, "P_7073")
                            .decoration(TextDecoration.ITALIC, false))));
        } else {
            for (int index = start; index < end; index++) {
                menu.setItemStack(index - start, rewardItem(rewards.get(index), defs, lang, javaPack, bedrock));
            }
        }
        renderNavigation(
                menu,
                player,
                page,
                totalPages,
                lang,
                true,
                () -> openDetails(player, accountId, generation, entries, dungeon, listPage, page - 1, lang, javaPack, bedrock, defs, GuiSound.PAGE),
                () -> openDetails(player, accountId, generation, entries, dungeon, listPage, page + 1, lang, javaPack, bedrock, defs, GuiSound.PAGE),
                () -> openList(player, accountId, generation, entries, listPage, lang, javaPack, bedrock, defs, GuiSound.SELECT)
        );
        if (BedrockInventoryBridge.open(player, menu) != null && cue != null) cue.play(player);
    }

    private ItemStack dungeonItem(ArchiveDungeon entry, String lang, boolean javaPack, boolean bedrock) {
        Component name = legacyName(entry.displayName()).colorIfAbsent(NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false);
        List<Component> lore = List.of(
                DIVIDER,
                messages.component(lang, "P_7069", Component.text(entry.clearCount()))
                        .decoration(TextDecoration.ITALIC, false),
                messages.component(lang, "P_7070", Component.text(DATE_FORMAT.format(entry.lastClearedAt())))
                        .decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                messages.component(lang, "P_7071").decoration(TextDecoration.ITALIC, false)
        );
        ItemStack icon = ActionMenu.control(ItemStack.of(Material.FILLED_MAP).withCustomName(name).withLore(lore));
        return javaPack && !bedrock ? icon.with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE) : icon;
    }

    private ItemStack rewardItem(ArchiveReward reward, MasterData.Snapshot defs, String lang,
                                 boolean javaPack, boolean bedrock) {
        JsonObject master = defs == null ? null : defs.item(reward.itemId());
        if (master == null) {
            return ActionMenu.control(ItemStack.of(Material.BARRIER)
                    .withCustomName(messages.component(lang, "P_7043").decoration(TextDecoration.ITALIC, false))
                    .withLore(List.of(messages.component(lang, "P_7044").decoration(TextDecoration.ITALIC, false))));
        }
        String label = master.has("name") && !master.get("name").isJsonNull()
                ? master.get("name").getAsString() : reward.itemId();
        ItemStack stack = ItemAppearance.displayStack(master, reward.itemId(), label, 1L, false,
                javaPack, bedrock, null, defs::item, defs::characterClass);
        List<Component> lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.add(Component.empty());
        lore.add(messages.component(lang, "P_7074", Component.text(reward.amount()))
                .decoration(TextDecoration.ITALIC, false));
        lore.add(messages.component(lang, "P_7046",
                        Component.text(String.format(Locale.ROOT, "%.2f", reward.rate())))
                .decoration(TextDecoration.ITALIC, false));
        return ActionMenu.control(stack.withLore(lore));
    }

    private void renderNavigation(
            ActionMenu menu,
            Player player,
            int page,
            int totalPages,
            String lang,
            boolean details,
            Runnable previous,
            Runnable next,
            Runnable centerAction
    ) {
        boolean hasPrevious = page > 0;
        boolean hasNext = page + 1 < totalPages;
        pageButton(menu, player, PREVIOUS_SLOT, "previous", "P_7041", lang, hasPrevious, previous);
        if (details) {
            Component backLabel = messages.component(lang, "gui_back_to",
                    Component.text(PlainTextComponentSerializer.plainText()
                            .serialize(messages.component(lang, "P_7068")).strip()));
            ItemStack back = ItemStack.of(Material.FILLED_MAP)
                    .withCustomName(backLabel.decoration(TextDecoration.ITALIC, false))
                    .withLore(List.of(messages.component(lang, "gui_back_help")
                            .decoration(TextDecoration.ITALIC, false)));
            menu.button(BACK_SLOT, InventoryMenusPaperArt.icon("back", back), centerAction);
        } else {
            ItemStack close = ItemStack.of(Material.BARRIER)
                    .withCustomName(messages.component(lang, "gui_close").colorIfAbsent(NamedTextColor.RED)
                            .decoration(TextDecoration.ITALIC, false))
                    .withLore(List.of(messages.component(lang, "gui_close_help")
                            .decoration(TextDecoration.ITALIC, false)));
            menu.button(BACK_SLOT, InventoryMenusPaperArt.icon("close", close), centerAction);
        }
        pageButton(menu, player, NEXT_SLOT, "next", "P_7042", lang, hasNext, next);
    }

    private void pageButton(ActionMenu menu, Player player, int slot, String role, String labelKey,
                            String lang, boolean enabled, Runnable action) {
        Component name = messages.component(lang, enabled ? labelKey : "gui_page_disabled")
                .decoration(TextDecoration.ITALIC, false);
        ItemStack base = ItemStack.of(Material.PLAYER_HEAD).withCustomName(name);
        if (!enabled) {
            base = base.withLore(List.of(messages.component(lang, "gui_page_disabled_help")
                    .decoration(TextDecoration.ITALIC, false)));
        }
        ItemStack icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", base);
        if (enabled) menu.button(slot, icon, action);
        else menu.button(slot, ActionMenu.control(icon), () -> GuiSound.DENY.play(player));
    }

    private static void fillPanels(ActionMenu menu) {
        ItemStack panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private boolean isCurrentAccount(Player player, UUID accountId, long generation) {
        Session session = sessions.get(player);
        return session != null
                && sessions.isCurrent(player, session)
                && !session.joining
                && !session.reloading
                && !session.transferring
                && session.characterGeneration == generation
                && session.character != null
                && session.character.gameplay()
                && accountId.equals(session.character.accountId());
    }

    public static List<RecordEntry> parseRecords(JsonArray array) {
        if (array == null) return List.of();
        List<RecordEntry> result = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) continue;
            JsonObject obj = element.getAsJsonObject();
            String dungeonId = text(obj, "dungeonId");
            if (dungeonId.isBlank()) continue;
            if (!obj.has("clearCount") || !(obj.get("clearCount") instanceof JsonPrimitive countPrimitive)
                    || !countPrimitive.isNumber()) continue;
            long clearCount = countPrimitive.getAsLong();
            if (clearCount <= 0L) continue;
            String lastCleared = text(obj, "lastClearedAt");
            if (lastCleared.isBlank()) continue;
            Instant parsed = parseInstant(lastCleared);
            if (parsed == null) {
                LOG.log(System.Logger.Level.WARNING,
                        "ダンジョン踏破記録の日時を解釈できません: dungeonId={0}, lastClearedAt={1}",
                        dungeonId, lastCleared);
                continue;
            }
            result.add(new RecordEntry(dungeonId, clearCount, parsed));
        }
        return List.copyOf(result);
    }

    public static List<RecordEntry> mergeRecords(List<RecordEntry> loaded, Map<String, RecordEntry> optimistic) {
        Map<String, RecordEntry> merged = new LinkedHashMap<>();
        for (RecordEntry record : loaded) {
            if (record.clearCount() > 0L) merged.put(record.dungeonId(), record);
        }
        if (optimistic != null) {
            for (RecordEntry pending : optimistic.values()) {
                if (pending.clearCount() <= 0L) continue;
                merged.merge(pending.dungeonId(), pending, (first, second) -> {
                    if (second.clearCount() > first.clearCount()) return second;
                    if (first.clearCount() > second.clearCount()) return first;
                    return second.lastClearedAt().isAfter(first.lastClearedAt()) ? second : first;
                });
            }
        }
        return List.copyOf(merged.values());
    }

    public static List<ArchiveDungeon> buildArchive(List<RecordEntry> records, ChallengeCatalog catalog) {
        if (records == null || catalog == null) return List.of();
        return records.stream()
                .filter(record -> record.clearCount() > 0L)
                .map(record -> {
                    Definition definition = catalog.find(ChallengeType.DUNGEON, record.dungeonId()).orElse(null);
                    if (definition == null) return null;
                    return new ArchiveDungeon(
                            definition.id(),
                            definition.name(),
                            record.clearCount(),
                            record.lastClearedAt(),
                            rewardsFor(definition, catalog)
                    );
                })
                .filter(Objects::nonNull)
                .sorted(Comparator
                        .comparing(ArchiveDungeon::lastClearedAt)
                        .reversed()
                        .thenComparing(ArchiveDungeon::displayName))
                .toList();
    }

    public static List<ArchiveReward> rewardsFor(Definition definition, ChallengeCatalog catalog) {
        List<ArchiveReward> rewards = new ArrayList<>(rewardsFor(definition, catalog == null ? null : catalog.loot()));
        if (catalog != null) {
            for (ChallengeCatalog.DerivedReward derived : catalog.mobClearRewards(definition)) {
                if (derived.hidden()) continue;
                ChallengeLoot.Entry entry = derived.entry();
                rewards.add(new ArchiveReward(entry.itemId(), formatRange(entry.quantity()), entry.rate()));
            }
        }
        return List.copyOf(rewards);
    }

    public static List<ArchiveReward> rewardsFor(Definition definition, ChallengeLoot loot) {
        List<ArchiveReward> rewards = new ArrayList<>();
        JsonObject clearRewards = ChallengeMasterValues.object(definition.raw(), "clearRewards");
        for (JsonElement element : ChallengeMasterValues.array(clearRewards, "items")) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (item.get("hidden") instanceof JsonPrimitive hidden && hidden.isBoolean() && hidden.getAsBoolean()) {
                continue;
            }
            String itemId = ChallengeMasterValues.ref(item.get("itemId"), "item");
            ChallengeLoot.Range range = ChallengeLoot.range(item, "amount");
            double rate = ChallengeMasterValues.number(item, "rate", 100.0);
            rewards.add(new ArchiveReward(itemId, formatRange(range), rate));
        }
        String tableId = ChallengeLoot.tableId(clearRewards);
        if (tableId != null && loot != null) {
            ChallengeLoot.Table table = loot.table(tableId);
            if (table != null) {
                for (ChallengeLoot.Pool pool : table.pools()) {
                    for (ChallengeLoot.Entry entry : pool.entries()) {
                        rewards.add(new ArchiveReward(entry.itemId(), formatRange(entry.quantity()), entry.rate()));
                    }
                }
            }
        }
        return List.copyOf(rewards);
    }

    private static String formatRange(ChallengeLoot.Range range) {
        return range.min() == range.max()
                ? Integer.toString(range.min())
                : range.min() + "~" + range.max();
    }

    private static Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
            } catch (DateTimeParseException ignoredOffset) {
                try {
                    return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toInstant(ZoneOffset.UTC);
                } catch (DateTimeParseException invalid) {
                    return null;
                }
            }
        }
    }

    private static String text(JsonObject obj, String key) {
        return obj != null && obj.get(key) instanceof JsonPrimitive primitive && primitive.isString()
                ? primitive.getAsString().trim() : "";
    }

    private static Component legacyName(String raw) {
        return LEGACY.deserialize((raw == null ? "" : raw).replace('§', '&'));
    }
}
