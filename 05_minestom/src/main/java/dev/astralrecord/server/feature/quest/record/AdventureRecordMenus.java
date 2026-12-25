package dev.astralrecord.server.feature.quest.record;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.challenge.ChallengeMasterValues;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiChrome;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.PlayerInventoryOverlay;
import dev.astralrecord.server.shared.gui.StatusSheetKit;
import dev.astralrecord.server.shared.gui.StatusSheetKit.StatusCategory;
import dev.astralrecord.server.shared.gui.StatusSheetKit.StatusDef;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.shared.text.MessageCatalog;

/** 冒険記録（モブ図鑑・カテゴリ絞込・ドロップ検索・詳細・ドロップ一覧・レベル選択）を提供する GUI。 */
public final class AdventureRecordMenus {
    private static final System.Logger LOG = System.getLogger(AdventureRecordMenus.class.getName());
    private static final String TOOLTIP_STYLE = StatusSheetKit.TOOLTIP_STYLE;
    private static final Component DIVIDER = StatusSheetKit.DIVIDER;
    private static final int PAGE_SIZE = 45;
    private static final int BESTIARY_PAGE_SIZE = 36;
    private static final int MAX_DROP_LORE_LINES = 15;
    private static final int MAX_SEARCH_SUMMARY_ITEMS = 5;
    private static final int MAX_MOB_FETCH_CONCURRENCY = 16;

    // モブ詳細画面（5行・45スロット タブ切替シート）のフッター配置
    private static final int DETAIL_REWARDS_SLOT = 37;
    private static final int DETAIL_DROPS_SLOT = 38;
    private static final int DETAIL_BACK_SLOT = StatusSheetKit.FOOTER_BACK_SLOT;
    private static final int DETAIL_LEVEL_SLOT = 42;
    private static final int DETAIL_RECORD_SLOT = 43;

    private static final List<StatusDef> STATUSES = StatusSheetKit.statuses();
    private static final Set<String> KNOWN_STATUS_IDS = StatusSheetKit.knownStatusIds();

    private enum Source {
        FIELD(2, "bestiary_field", Material.GRASS_BLOCK),
        DUNGEON(3, "bestiary_dungeon", Material.STONE_BRICKS),
        BOSS_INSTANCE(4, "bestiary_instance", Material.WITHER_SKELETON_SKULL),
        ALL(5, "bestiary_all", Material.BOOKSHELF);

        final int slot;
        final String role;
        final Material material;

        Source(int slot, String role, Material material) {
            this.slot = slot;
            this.role = role;
            this.material = material;
        }

        boolean includes(MobEntry mob) {
            return this == ALL || mob.sources().contains(this);
        }
    }

    private enum Filter { ALL, ENEMY, BOSS, DEFEATED, UNDEFEATED }

    private record DropEntry(String itemId, double rate, int minAmount, int maxAmount, boolean luckAffected) {}

    private record AggregatedDrop(String itemId, int minAmount, int maxAmount, double minRate, double maxRate) {}

    private record ParsedLevel(LevelProfile profile, Set<String> searchableDropIds) {}

    private record LevelProfile(int level, String name, String title, String entityType, String icon, String iconModel,
                                String iconTexture, String variantKind, List<String> lore,
                                Map<String, Double> stats, long exp, long goldMin, long goldMax,
                                List<DropEntry> drops) {
        double maxHp() {
            return stats.getOrDefault("MAX_HEALTH", 0d);
        }
    }

    private record MobEntry(String id, String name, String category, String entityType, String icon, String iconModel,
                            String iconTexture, String variantKind,
                            List<LevelProfile> levels, Set<String> allDropIds, Set<Source> sources) {}

    private record NumberedMob(int number, MobEntry mob, long defeats) {}

    private record DefeatRecord(String mobId, long defeatCount, String firstDefeatedAt, String lastDefeatedAt) {}

    private record Catalog(String revision, List<MobEntry> mobs) {}

    private record State(Catalog catalog, Map<String, DefeatRecord> records, MasterData.Snapshot defs,
                         boolean superMode, boolean javaPack, boolean bedrock, String lang,
                         Source source, Filter filter, Set<String> searchItemIds, int listPage, Runnable back) {
        State {
            searchItemIds = immutableOrderedSet(searchItemIds);
        }

        long defeats(MobEntry mob) {
            DefeatRecord record = records.get(mob.id());
            return record == null ? 0L : record.defeatCount();
        }

        State withSource(Source next) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, next, filter, searchItemIds, 0, back);
        }

        State withFilter(Filter next) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, source, next, searchItemIds, 0, back);
        }

        State toggleSearchItem(String itemId) {
            LinkedHashSet<String> next = new LinkedHashSet<>(searchItemIds);
            if (!next.add(itemId)) next.remove(itemId);
            return withSearchItems(next);
        }

        State removeSearchItem(String itemId) {
            if (!searchItemIds.contains(itemId)) return this;
            LinkedHashSet<String> next = new LinkedHashSet<>(searchItemIds);
            next.remove(itemId);
            return withSearchItems(next);
        }

        State clearSearch() {
            return searchItemIds.isEmpty() ? this : withSearchItems(Set.of());
        }

        State withSearchItems(Set<String> itemIds) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, source, filter, itemIds, 0, back);
        }

        State withListPage(int page) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, source, filter, searchItemIds, page, back);
        }
    }

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;
    private final Object catalogLock = new Object();
    private final Map<String, CompletableFuture<Catalog>> inFlightCatalogs = new HashMap<>();
    private volatile Catalog cachedCatalog;

    public AdventureRecordMenus(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventories) {
        this.api = Objects.requireNonNull(api);
        this.masters = Objects.requireNonNull(masters);
        this.sessions = Objects.requireNonNull(sessions);
        this.inventories = Objects.requireNonNull(inventories);
    }

    public void open(Player player, Runnable back) {
        var session = sessions.get(player);
        if (session == null || session.transferring || session.reloading || session.joining || session.character == null) {
            GuiSound.DENY.play(player);
            if (session != null) api.messages().sendSystem(player, session.language, "inventory_loading");
            return;
        }
        var defs = masters.snapshot();
        if (defs == null) {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, session.language, "inventory_retry");
            return;
        }
        UUID accountId = session.character.accountId();
        String lang = session.language;
        boolean superMode = PlayerSettings.enabled(player, PlayerSettingKey.ADVENTURE_RECORD_SUPER_MODE);
        boolean javaPack = session.guiPackReady;
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        var request = BedrockInventoryBridge.watchPageRequest(player);

        CompletableFuture.supplyAsync(() -> {
            try {
                Catalog catalog = loadCatalog(defs);
                Map<String, DefeatRecord> records = loadRecords(accountId);
                return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, Source.FIELD, Filter.ALL, Set.of(), 0, back);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, task -> Thread.ofVirtual().name("adventure-record-open").start(task)).whenComplete((state, error) -> {
            if (error != null) ServerExceptions.report("AdventureRecordMenus#open", error);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!player.isOnline() || !request.getAsBoolean()) return;
                if (error != null || state == null) {
                    GuiSound.DENY.play(player);
                    api.messages().sendSystem(player, lang, "adventure_load_failed");
                    return;
                }
                showMobList(player, state, GuiSound.OPEN);
            });
        });
    }

    private Catalog loadCatalog(MasterData.Snapshot defs) throws IOException {
        String revision = defs.revision();
        Catalog current = cachedCatalog;
        if (current != null && Objects.equals(current.revision(), revision)) return current;

        CompletableFuture<Catalog> flight;
        boolean owner = false;
        synchronized (catalogLock) {
            current = cachedCatalog;
            if (current != null && Objects.equals(current.revision(), revision)) return current;
            flight = inFlightCatalogs.get(revision);
            if (flight == null) {
                flight = new CompletableFuture<>();
                inFlightCatalogs.put(revision, flight);
                owner = true;
            }
        }

        if (!owner) {
            try {
                return flight.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("冒険記録カタログの読み込みが中断されました", interrupted);
            } catch (ExecutionException failed) {
                Throwable cause = failed.getCause();
                if (cause instanceof IOException io) throw io;
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IOException("冒険記録カタログの読み込みに失敗しました", cause);
            }
        }

        Catalog built = null;
        Throwable failure = null;
        try {
            CatalogBuild result = buildCatalog(defs);
            built = result.catalog();
            synchronized (catalogLock) {
                if (result.cacheable() && isCurrentRevision(revision)) {
                    cachedCatalog = built;
                }
            }
            return built;
        } catch (Throwable thrown) {
            failure = thrown;
            if (thrown instanceof IOException io) throw io;
            if (thrown instanceof RuntimeException runtime) throw runtime;
            if (thrown instanceof Error error) throw error;
            throw new IOException("冒険記録カタログの読み込みに失敗しました", thrown);
        } finally {
            synchronized (catalogLock) {
                inFlightCatalogs.remove(revision, flight);
            }
            if (built != null) {
                flight.complete(built);
            } else {
                flight.completeExceptionally(failure != null ? failure : new IOException("冒険記録カタログの読み込みに失敗しました"));
            }
        }
    }

    private boolean isCurrentRevision(String revision) {
        try {
            MasterData.Snapshot latest = masters.snapshot();
            return latest != null && Objects.equals(latest.revision(), revision);
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    private record CatalogBuild(Catalog catalog, boolean cacheable) {}

    private CatalogBuild buildCatalog(MasterData.Snapshot defs) throws IOException {
        String revision = defs.revision();
        JsonArray summaries = api.readMaster("Mob").getAsJsonArray();
        Map<String, JsonObject> summariesById = new LinkedHashMap<>();
        for (JsonElement element : summaries) {
            if (!element.isJsonObject()) continue;
            JsonObject summary = element.getAsJsonObject();
            String id = text(summary, "id", "");
            String category = text(summary, "category", "").trim().toUpperCase(Locale.ROOT);
            if (!id.matches("[a-zA-Z0-9_-]+") || (!"ENEMY".equals(category) && !"BOSS".equals(category))) continue;
            summariesById.putIfAbsent(id, summary);
        }

        ChallengeLoot loot = null;
        boolean lootLoaded = true;
        try {
            loot = ChallengeLoot.loadFieldTables(api::readMaster);
        } catch (IOException failure) {
            // ルートテーブル読込失敗時は直接ドロップのみで継続し、次回以降に再取得できるようキャッシュしない
            lootLoaded = false;
            ServerExceptions.report("AdventureRecordMenus#loadCatalog", failure);
        }

        List<JsonObject> rawDetails = fetchMobDetails(List.copyOf(summariesById.keySet()));
        List<MobEntry> mobs = new ArrayList<>();
        for (JsonObject detail : rawDetails) {
            MobEntry entry = parseMob(detail, summariesById.get(text(detail, "id", "")), loot, defs);
            if (entry != null) {
                mobs.add(entry);
            }
        }
        mobs.sort(Comparator.comparing((MobEntry m) -> !"BOSS".equals(m.category()))
                .thenComparing(m -> m.levels().isEmpty() ? Integer.MAX_VALUE : m.levels().getFirst().level())
                .thenComparing(MobEntry::id));
        return new CatalogBuild(new Catalog(revision, List.copyOf(mobs)), lootLoaded);
    }

    private List<JsonObject> fetchMobDetails(List<String> ids) throws IOException {
        if (ids.isEmpty()) return List.of();
        Semaphore limiter = new Semaphore(MAX_MOB_FETCH_CONCURRENCY);
        List<Future<JsonObject>> futures = new ArrayList<>(ids.size());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String id : ids) {
                futures.add(pool.submit(() -> {
                    limiter.acquire();
                    try {
                        JsonElement response = api.readMaster("Mob/" + id);
                        if (response == null || !response.isJsonObject()) {
                            throw new IOException("Mob 詳細の応答が不正です: " + id);
                        }
                        return response.getAsJsonObject();
                    } finally {
                        limiter.release();
                    }
                }));
            }
            List<JsonObject> results = new ArrayList<>(ids.size());
            try {
                for (Future<JsonObject> future : futures) {
                    results.add(future.get());
                }
            } catch (InterruptedException interrupted) {
                futures.forEach(f -> f.cancel(true));
                Thread.currentThread().interrupt();
                throw new IOException("Mob 詳細の読み込みが中断されました", interrupted);
            } catch (ExecutionException failed) {
                futures.forEach(f -> f.cancel(true));
                Throwable cause = failed.getCause();
                if (cause instanceof IOException io) throw io;
                if (cause instanceof RuntimeException runtime) throw runtime;
                throw new IOException("Mob 詳細の読み込みに失敗しました", cause);
            }
            return results;
        }
    }

    private Map<String, DefeatRecord> loadRecords(UUID accountId) throws IOException {
        JsonArray array = api.adventureMobRecords(accountId, null);
        Map<String, DefeatRecord> map = new LinkedHashMap<>();
        for (JsonElement el : array) {
            if (!el.isJsonObject()) continue;
            JsonObject obj = el.getAsJsonObject();
            String mobId = text(obj, "mobId", "");
            if (mobId.isBlank()) continue;
            long count = obj.has("defeatCount") && !obj.get("defeatCount").isJsonNull()
                    ? obj.get("defeatCount").getAsLong() : 0L;
            String first = text(obj, "firstDefeatedAt", "");
            String last = text(obj, "lastDefeatedAt", "");
            map.put(mobId, new DefeatRecord(mobId, count, first, last));
        }
        return Map.copyOf(map);
    }

    private void showMobList(Player player, State state, GuiSound cue) {
        List<NumberedMob> filtered = filterMobs(state);
        int totalPages = Math.max(1, Math.ceilDiv(filtered.size(), BESTIARY_PAGE_SIZE));
        int page = Math.clamp(state.listPage(), 0, totalPages - 1);
        State current = page == state.listPage() ? state : state.withListPage(page);
        String lang = current.lang();

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_title")
                .append(Component.space()).append(msg(lang, current.source().role))
                .append(Component.text(" " + (page + 1) + "/" + totalPages)));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        menu.useBestiaryPanel();
        GuiChrome.fillPanel(menu);
        menu.onPlayerInventoryClick((slot, click) -> handleInventorySearchClick(player, current, slot, click, false, 0));

        for (Source source : Source.values()) {
            boolean selected = source == current.source();
            var mobs = current.catalog().mobs().stream().filter(source::includes).toList();
            long discovered = mobs.stream().filter(mob -> current.defeats(mob) > 0).count();
            menu.button(source.slot, InventoryMenusPaperArt.icon(source.role,
                    control(source.material, msg(lang, source.role)
                                    .color(selected ? NamedTextColor.GREEN : NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, "adventure_summary_discovered", Component.text(discovered), Component.text(mobs.size()))
                                    .color(NamedTextColor.YELLOW),
                            msg(lang, selected ? "adventure_filter_selected" : "adventure_filter_click")
                                    .color(selected ? NamedTextColor.GREEN : NamedTextColor.GRAY)))
                    .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, selected)
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE),
                    () -> showMobList(player, current.withSource(source), GuiSound.TOGGLE));
        }

        if (filtered.isEmpty()) {
            menu.setItemStack(22, control(Material.PAPER, msg(lang, "bestiary_empty").color(NamedTextColor.YELLOW),
                    msg(lang, "bestiary_empty_hint").color(NamedTextColor.GRAY)));
        }
        int start = page * BESTIARY_PAGE_SIZE;
        int end = Math.min(start + BESTIARY_PAGE_SIZE, filtered.size());
        for (int i = start; i < end; i++) {
            NumberedMob entry = filtered.get(i);
            MobEntry mob = entry.mob();
            boolean known = current.superMode() || entry.defeats() > 0;
            ItemStack icon = mobListIcon(entry, current, known);
            menu.button(9 + i - start, icon, () -> {
                if (!known) {
                    GuiSound.DENY.play(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                showMobDetail(player, current, mob, 0);
            });
        }

        // ナビゲーション
        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> showMobList(player, current.withListPage(page - 1), GuiSound.PAGE)
                        : () -> GuiSound.DENY.play(player));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> showMobList(player, current.withListPage(page + 1), GuiSound.PAGE)
                        : () -> GuiSound.DENY.play(player));

        menu.button(7, InventoryMenusPaperArt.icon("bestiary_filter",
                control(Material.HOPPER, msg(lang, "adventure_filter_button").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, "adventure_filter_current", Component.text(filterLabel(lang, current.filter()))).color(NamedTextColor.YELLOW),
                        msg(lang, "adventure_filter_hint").color(NamedTextColor.GRAY)))
                .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, current.filter() != Filter.ALL)
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
            GuiSound.SELECT.play(player);
            showFilter(player, current);
        });

        Component searchSummary = searchSummary(current);
        List<Component> searchLore = new ArrayList<>();
        searchLore.add(DIVIDER);
        searchLore.add(msg(lang, "adventure_search_current", searchSummary).color(NamedTextColor.YELLOW));
        appendSearchLore(current, searchLore);
        searchLore.add(DIVIDER);
        searchLore.add(msg(lang, "adventure_search_hint").color(NamedTextColor.GRAY));
        searchLore.add(msg(lang, "adventure_search_rule").color(NamedTextColor.GRAY));
        searchLore.add(msg(lang, "adventure_search_includes_hidden").color(NamedTextColor.DARK_GRAY));
        searchLore.add(msg(lang, "adventure_search_open_hint").color(NamedTextColor.AQUA));
        menu.button(8, InventoryMenusPaperArt.icon("bestiary_search",
                ActionMenu.control(ItemStack.of(Material.SPYGLASS)
                        .withCustomName(msg(lang, "adventure_search_button").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD))
                        .withLore(searchLore)))
                .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, !current.searchItemIds().isEmpty())
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
            GuiSound.SELECT.play(player);
            showItemSearch(player, current, 0);
        });

        GuiChrome.exitButton(menu, 49, player, current.back(),
                msg(lang, "back_main").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY),
                msg(lang, "close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                msg(lang, "close_hint").color(NamedTextColor.GRAY));

        long discovered = current.catalog().mobs().stream().filter(m -> current.defeats(m) > 0).count();
        long totalDefeats = current.records().values().stream().mapToLong(DefeatRecord::defeatCount).sum();
        List<Component> summaryLore = new ArrayList<>();
        summaryLore.add(DIVIDER);
        summaryLore.add(msg(lang, "adventure_summary_discovered", Component.text(discovered),
                Component.text(current.catalog().mobs().size())).color(NamedTextColor.YELLOW));
        summaryLore.add(msg(lang, "adventure_summary_total_defeats", Component.text(formatWhole(totalDefeats))).color(NamedTextColor.GRAY));
        summaryLore.add(DIVIDER);
        summaryLore.add(msg(lang, "bestiary_results", Component.text(filtered.size())).color(NamedTextColor.AQUA));
        summaryLore.add(msg(lang, "adventure_filter_current", Component.text(filterLabel(lang, current.filter()))).color(NamedTextColor.GRAY));
        summaryLore.add(msg(lang, "adventure_search_current", searchSummary).color(NamedTextColor.GRAY));
        appendSearchLore(current, summaryLore);
        menu.setItemStack(0, InventoryMenusPaperArt.icon("bestiary_summary",
                ActionMenu.control(ItemStack.of(Material.WRITABLE_BOOK)
                        .withCustomName(msg(lang, "adventure_summary_title").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                        .withLore(summaryLore)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));

        ActionMenu logical = menu;
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            logical = existing;
        } else if (BedrockInventoryBridge.open(player, menu) == null) {
            return;
        }
        projectSearchInventory(player, current, logical);
        if (cue != null) cue.play(player);
    }

    private void showFilter(Player player, State state) {
        String lang = state.lang();
        Component title = ChestGuiTitle.plain(msg(lang, "adventure_filter_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_3_ROW, title);
        GuiChrome.fillPanel(menu);

        Filter[] options = { Filter.ALL, Filter.ENEMY, Filter.BOSS, Filter.DEFEATED, Filter.UNDEFEATED };
        int[] slots = { 10, 11, 13, 15, 16 };
        for (int i = 0; i < options.length; i++) {
            Filter opt = options[i];
            boolean selected = state.filter() == opt;
            Material mat = switch (opt) {
                case ALL -> Material.BOOK;
                case ENEMY -> Material.ZOMBIE_HEAD;
                case BOSS -> Material.DRAGON_HEAD;
                case DEFEATED -> Material.IRON_SWORD;
                case UNDEFEATED -> Material.GRAY_DYE;
            };
            menu.button(slots[i],
                    control(mat, Component.text(filterLabel(lang, opt),
                                    selected ? NamedTextColor.GREEN : NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, selected ? "adventure_filter_selected" : "adventure_filter_click")
                                    .color(selected ? NamedTextColor.GREEN : NamedTextColor.GRAY))
                    .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, selected)
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
                showMobList(player, state.withFilter(opt), GuiSound.TOGGLE);
            });
        }

        GuiChrome.backButton(menu, 22, player, () -> showMobList(player, state, null),
                msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY));
        BedrockInventoryBridge.open(player, menu);
    }

    private void showItemSearch(Player player, State state, int pageIndex) {
        String lang = state.lang();
        List<String> items = List.copyOf(state.searchItemIds());
        int totalPages = Math.max(1, Math.ceilDiv(items.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_search_title")
                .color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        if (!items.isEmpty()) menu.useListActionPanel();
        else menu.useListPagedPanel();
        GuiChrome.fillPanel(menu);
        menu.onPlayerInventoryClick((slot, click) -> handleInventorySearchClick(player, state, slot, click, true, page));

        if (items.isEmpty()) {
            menu.setItemStack(22, control(Material.PAPER,
                    msg(lang, "adventure_search_empty").color(NamedTextColor.YELLOW),
                    DIVIDER,
                    msg(lang, "adventure_search_empty_hint").color(NamedTextColor.GRAY),
                    msg(lang, "adventure_search_rule").color(NamedTextColor.GRAY),
                    msg(lang, "adventure_search_includes_hidden").color(NamedTextColor.DARK_GRAY)));
        } else {
            int start = page * PAGE_SIZE;
            int end = Math.min(start + PAGE_SIZE, items.size());
            for (int i = start; i < end; i++) {
                String itemId = items.get(i);
                ItemStack preview = itemPreview(state, itemId, List.of(
                        DIVIDER, msg(lang, "adventure_search_remove").color(NamedTextColor.RED)));
                menu.button(i - start, preview, () -> {
                    GuiSound.CANCEL.play(player);
                    showItemSearch(player, state.removeSearchItem(itemId), page);
                });
            }
        }

        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> { GuiSound.PAGE.play(player); showItemSearch(player, state, page - 1); }
                        : () -> GuiSound.DENY.play(player));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> { GuiSound.PAGE.play(player); showItemSearch(player, state, page + 1); }
                        : () -> GuiSound.DENY.play(player));
        if (!items.isEmpty()) {
            GuiChrome.cancelButton(menu, 47, player,
                    msg(lang, "adventure_search_clear").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                    List.of(DIVIDER, msg(lang, "adventure_search_clear_hint").color(NamedTextColor.GRAY)),
                    () -> showItemSearch(player, state.clearSearch(), 0));
        }
        GuiChrome.backButton(menu, 49, player, () -> showMobList(player, state, null),
                msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY));

        ActionMenu logical = menu;
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            logical = existing;
        } else if (BedrockInventoryBridge.open(player, menu) == null) {
            return;
        }
        projectSearchInventory(player, state, logical);
    }

    private void handleInventorySearchClick(Player player, State state, int slot, Click click,
                                            boolean inSearchScreen, int searchPage) {
        if (!isSelectClick(click) || !player.getInventory().getCursorItem().isAir()) return;
        InventoryStore.Entry entry = inventories.menus.storageSource(player, slot);
        if (entry == null || entry.itemId() == null || entry.itemId().isBlank()) return;
        boolean wasSelected = state.searchItemIds().contains(entry.itemId());
        State next = state.toggleSearchItem(entry.itemId());
        GuiSound cue = wasSelected ? GuiSound.CANCEL : GuiSound.TOGGLE;
        if (inSearchScreen) {
            cue.play(player);
            showItemSearch(player, next, searchPage);
        } else {
            showMobList(player, next, cue);
        }
    }

    private void projectSearchInventory(Player player, State state, ActionMenu logical) {
        PlayerInventoryOverlay.projectBag(player, logical, () -> buildSearchInventoryOverlay(player, state));
    }

    private List<ItemStack> buildSearchInventoryOverlay(Player player, State state) {
        List<ItemStack> items = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            ItemStack base = player.getInventory().getItemStack(slot);
            InventoryStore.Entry entry = inventories.menus.storageSource(player, slot);
            if (entry == null || entry.itemId() == null || entry.itemId().isBlank()) {
                items.add(base);
                continue;
            }
            boolean selected = state.searchItemIds().contains(entry.itemId());
            List<Component> lore = new ArrayList<>(base.get(DataComponents.LORE, List.of()));
            lore.add(DIVIDER);
            lore.add(msg(state.lang(), selected ? "adventure_search_inv_selected" : "adventure_search_inv_add")
                    .color(selected ? NamedTextColor.GREEN : NamedTextColor.AQUA)
                    .decoration(TextDecoration.ITALIC, false));
            var builder = base.builder().set(DataComponents.LORE, lore);
            if (selected) {
                builder.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            }
            items.add(builder.build());
        }
        return items;
    }

    private static boolean isSelectClick(Click click) {
        Click normalized = ActionMenu.normalizeClick(click);
        return normalized instanceof Click.Left || normalized instanceof Click.Right
                || normalized instanceof Click.LeftShift || normalized instanceof Click.RightShift;
    }

    private Component searchSummary(State state) {
        int count = state.searchItemIds().size();
        if (count == 0) return msg(state.lang(), "adventure_search_none");
        if (count == 1) return Component.text(itemName(state.defs(), state.searchItemIds().iterator().next()));
        return msg(state.lang(), "adventure_search_count", Component.text(count));
    }

    private void appendSearchLore(State state, List<Component> lore) {
        if (state.searchItemIds().size() <= 1) return;
        int shown = 0;
        for (String itemId : state.searchItemIds()) {
            if (shown >= MAX_SEARCH_SUMMARY_ITEMS) break;
            lore.add(Component.text("  ", NamedTextColor.DARK_GRAY)
                    .append(itemStyledName(state.defs(), itemId)));
            shown++;
        }
        int remaining = state.searchItemIds().size() - shown;
        if (remaining > 0) {
            lore.add(msg(state.lang(), "adventure_search_more", Component.text(remaining))
                    .color(NamedTextColor.GRAY));
        }
    }

    private void showMobDetail(Player player, State state, MobEntry mob, int levelIndex) {
        showMobDetail(player, state, mob, levelIndex, StatusCategory.RESOURCE, 0);
    }

    private void showMobDetail(Player player, State state, MobEntry mob, int levelIndex,
                               StatusCategory activeTab, int statPage) {
        String lang = state.lang();
        int safeIdx = mob.levels().isEmpty() ? 0 : Math.clamp(levelIndex, 0, mob.levels().size() - 1);
        LevelProfile profile = mob.levels().isEmpty() ? null : mob.levels().get(safeIdx);
        DefeatRecord rec = state.records().get(mob.id());
        long defeats = rec == null ? 0L : rec.defeatCount();
        boolean useGlyph = StatusSheetKit.useMiniGlyphs(player);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_detail_title")
                .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                .append(msg(lang, activeTab.labelKey())));
        ActionMenu menu = framed(InventoryType.CHEST_5_ROW, title);
        menu.useStatusSheetPanel(true, activeTab.tabIndex());

        // 左上（スロット 0）: モブ頭＋基本プロフィール＋討伐記録
        menu.setItemStack(StatusSheetKit.PORTRAIT_SLOT, mobProfileHead(mob, profile, defeats, lang));

        // 上段（スロット 2..8）: 7 カテゴリタブ（ホバーで概要確認、左クリックで中央 14 枠を切替）
        Map<String, Double> stats = profile == null ? Map.of() : profile.stats();
        for (StatusCategory category : StatusCategory.values()) {
            boolean selected = category == activeTab;
            menu.button(category.tabSlot(), statusCategoryTab(lang, category, stats, selected, useGlyph), () -> {
                if (selected) {
                    GuiSound.SELECT.play(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                showMobDetail(player, state, mob, safeIdx, category, 0);
            });
        }

        // 中央ウェル（14 枠）: 選択中カテゴリの各ステータスを展開表示
        List<StatusDef> activeEntries = STATUSES.stream()
                .filter(def -> def.category() == activeTab && isNonZeroStat(stats.get(def.id())))
                .toList();
        int totalPages = Math.max(1, Math.ceilDiv(activeEntries.size(), StatusSheetKit.WELL_PAGE_SIZE));
        int page = Math.clamp(statPage, 0, totalPages - 1);
        int start = page * StatusSheetKit.WELL_PAGE_SIZE;
        int end = Math.min(start + StatusSheetKit.WELL_PAGE_SIZE, activeEntries.size());
        if (activeEntries.isEmpty()) {
            menu.setItemStack(StatusSheetKit.WELL_EMPTY_SLOT, StatusSheetKit.customCard("unset", Material.GRAY_DYE,
                    msg(lang, "player_info_status_none").color(NamedTextColor.GRAY), List.of()));
        } else {
            for (int i = start; i < end; i++) {
                StatusDef def = activeEntries.get(i);
                double val = stats.get(def.id());
                List<Component> lore = List.of(
                        DIVIDER,
                        msg(lang, "player_info_status_current",
                                Component.text(def.format(val), NamedTextColor.WHITE, TextDecoration.BOLD))
                                .color(StatusSheetKit.LABEL_COLOR));
                menu.setItemStack(StatusSheetKit.WELL_SLOTS[i - start], StatusSheetKit.statEntryItem(def, lore));
            }
        }
        menu.button(StatusSheetKit.WELL_PREV_SLOT, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> {
                    GuiSound.PAGE.play(player);
                    showMobDetail(player, state, mob, safeIdx, activeTab, page - 1);
                } : () -> GuiSound.DENY.play(player));
        menu.button(StatusSheetKit.WELL_NEXT_SLOT, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> {
                    GuiSound.PAGE.play(player);
                    showMobDetail(player, state, mob, safeIdx, activeTab, page + 1);
                } : () -> GuiSound.DENY.play(player));

        // 最下段（5 行目）: 報酬(37) / ドロップ(38) / 戻る(40) / レベル切替(42) / 討伐記録(43)
        menu.setItemStack(DETAIL_REWARDS_SLOT, rewardsCard(lang, profile));

        List<DropEntry> drops = profile == null ? List.of() : profile.drops();
        boolean revealItem = state.superMode() || defeats >= 1;
        ItemStack dropSummary = dropSummaryCard(state, drops, defeats, revealItem);
        if (revealItem && !drops.isEmpty()) {
            menu.button(DETAIL_DROPS_SLOT, dropSummary, () -> {
                GuiSound.SELECT.play(player);
                showDropList(player, state, mob, safeIdx, 0, activeTab, page);
            });
        } else {
            menu.setItemStack(DETAIL_DROPS_SLOT, dropSummary);
        }

        GuiChrome.backButton(menu, DETAIL_BACK_SLOT, player, () -> showMobList(player, state, null),
                msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY));

        if (mob.levels().size() > 1 && profile != null) {
            menu.button(DETAIL_LEVEL_SLOT, InventoryMenusPaperArt.icon("settings",
                    control(Material.COMPARATOR, msg(lang, "adventure_level_select_button").color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, "adventure_level_line", Component.text(profile.level())).color(NamedTextColor.YELLOW),
                            msg(lang, "adventure_level_select_hint", Component.text(mob.levels().size())).color(NamedTextColor.GRAY)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
                GuiSound.SELECT.play(player);
                showLevelSelect(player, state, mob, safeIdx, 0, activeTab);
            });
        } else if (profile != null) {
            menu.setItemStack(DETAIL_LEVEL_SLOT, InventoryMenusPaperArt.icon("settings",
                    control(Material.COMPARATOR, msg(lang, "adventure_level_line", Component.text(profile.level()))
                            .color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, "adventure_level_single").color(NamedTextColor.GRAY)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));
        }

        menu.setItemStack(DETAIL_RECORD_SLOT, mobRecordCard(mob, profile, defeats, lang));

        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            return;
        }
        BedrockInventoryBridge.open(player, menu);
    }

    private void showDropList(Player player, State state, MobEntry mob, int levelIdx, int pageIndex,
                              StatusCategory returnTab, int returnPage) {
        String lang = state.lang();
        int safeIdx = mob.levels().isEmpty() ? 0 : Math.clamp(levelIdx, 0, mob.levels().size() - 1);
        LevelProfile profile = mob.levels().isEmpty() ? null : mob.levels().get(safeIdx);
        List<DropEntry> drops = profile == null ? List.of() : profile.drops();
        DefeatRecord rec = state.records().get(mob.id());
        long defeats = rec == null ? 0L : rec.defeatCount();

        int totalPages = Math.max(1, Math.ceilDiv(drops.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_drop_list_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        GuiChrome.fillPanel(menu);

        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, drops.size());
        for (int i = start; i < end; i++) {
            DropEntry drop = drops.get(i);
            boolean revealRate = isRateRevealed(state, defeats, drop);
            List<Component> dropLore = new ArrayList<>();
            dropLore.add(DIVIDER);
            dropLore.add(msg(lang, "adventure_drop_amount", Component.text(formatDropAmount(drop))).color(NamedTextColor.GRAY));
            if (revealRate) {
                dropLore.add(msg(lang, "adventure_drop_rate", Component.text(formatRate(drop.rate()) + "%"))
                        .color(NamedTextColor.GOLD));
            } else {
                dropLore.add(msg(lang, "adventure_drop_rate_hidden").color(NamedTextColor.DARK_GRAY));
            }
            menu.setItemStack(i - start, itemPreview(state, drop.itemId(), dropLore));
        }

        // ナビゲーション（左右対称配置：45 前ページ / 47 モブ情報 / 49 戻る / 51 件数案内 / 53 次ページ）
        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> { GuiSound.PAGE.play(player); showDropList(player, state, mob, safeIdx, page - 1, returnTab, returnPage); }
                        : () -> GuiSound.DENY.play(player));
        menu.setItemStack(47, mobProfileHead(mob, profile, defeats, lang));
        GuiChrome.backButton(menu, 49, player, () -> showMobDetail(player, state, mob, safeIdx, returnTab, returnPage),
                msg(lang, "adventure_back_detail").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY));
        menu.setItemStack(51, InventoryMenusPaperArt.icon("inventory",
                control(Material.CHEST, msg(lang, "adventure_drop_button").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, "adventure_drop_list_count", Component.text(drops.size())).color(NamedTextColor.YELLOW),
                        msg(lang, "adventure_drop_list_hint").color(NamedTextColor.GRAY)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> { GuiSound.PAGE.play(player); showDropList(player, state, mob, safeIdx, page + 1, returnTab, returnPage); }
                        : () -> GuiSound.DENY.play(player));
        BedrockInventoryBridge.open(player, menu);
    }

    private void showLevelSelect(Player player, State state, MobEntry mob, int currentLevelIdx, int pageIndex,
                                 StatusCategory returnTab) {
        String lang = state.lang();
        List<LevelProfile> levels = mob.levels();
        int totalPages = Math.max(1, Math.ceilDiv(levels.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_level_select_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        menu.useListPagedPanel();
        GuiChrome.fillPanel(menu);

        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, levels.size());
        for (int i = start; i < end; i++) {
            int idx = i;
            LevelProfile lp = levels.get(idx);
            boolean selected = idx == currentLevelIdx;
            ItemStack btn = InventoryMenusPaperArt.icon(selected ? "confirm" : "adventure",
                    control(selected ? Material.LIME_CONCRETE : Material.SPYGLASS,
                            Component.text("Lv." + lp.level(), selected ? NamedTextColor.GREEN : NamedTextColor.GOLD)
                                    .decorate(TextDecoration.BOLD),
                            DIVIDER,
                            Component.text("HP: " + formatStatNumber(lp.maxHp()) + "  EXP: " + formatWhole(lp.exp()), NamedTextColor.GRAY),
                            msg(lang, "adventure_level_pick").color(NamedTextColor.YELLOW)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
            menu.button(i - start, btn, () -> {
                GuiSound.SELECT.play(player);
                showMobDetail(player, state, mob, idx, returnTab, 0);
            });
        }

        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> { GuiSound.PAGE.play(player); showLevelSelect(player, state, mob, currentLevelIdx, page - 1, returnTab); }
                        : () -> GuiSound.DENY.play(player));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> { GuiSound.PAGE.play(player); showLevelSelect(player, state, mob, currentLevelIdx, page + 1, returnTab); }
                        : () -> GuiSound.DENY.play(player));
        GuiChrome.backButton(menu, 49, player, () -> showMobDetail(player, state, mob, currentLevelIdx, returnTab, 0),
                msg(lang, "adventure_back_detail").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                msg(lang, "back_hint").color(NamedTextColor.GRAY));
        BedrockInventoryBridge.open(player, menu);
    }

    private ItemStack mobProfileHead(MobEntry mob, LevelProfile profile, long defeats, String lang) {
        String displayName = profile == null ? mob.name() : profile.name();
        String entityType = profile == null ? mob.entityType() : profile.entityType();
        String icon = profile == null ? mob.icon() : profile.icon();
        String iconModel = profile == null ? mob.iconModel() : profile.iconModel();
        String iconTexture = profile == null ? mob.iconTexture() : profile.iconTexture();
        String variantKind = profile == null ? mob.variantKind() : profile.variantKind();

        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        if (profile != null && !profile.title().isBlank()) {
            lore.add(msg(lang, "adventure_title_line", legacy(profile.title())).color(NamedTextColor.LIGHT_PURPLE));
        }
        lore.add(msg(lang, "adventure_category_line", Component.text(categoryLabel(lang, mob.category())))
                .color(NamedTextColor.AQUA));
        if (profile != null) {
            lore.add(msg(lang, "adventure_level_line", Component.text(profile.level())).color(NamedTextColor.YELLOW));
        }
        lore.add(msg(lang, "adventure_defeats_line", Component.text(formatWhole(defeats))).color(NamedTextColor.GOLD));
        if (profile != null && !profile.lore().isEmpty()) {
            lore.add(Component.empty());
            for (String line : profile.lore()) lore.add(legacy(line).colorIfAbsent(NamedTextColor.GRAY));
        }
        return AdventureRecordMobIcon.create(mob.id(), entityType, icon, iconModel, iconTexture, variantKind,
                legacy(displayName).colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD), lore);
    }

    private ItemStack statusCategoryTab(String lang, StatusCategory category, Map<String, Double> stats,
                                        boolean selected, boolean useGlyph) {
        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        boolean hasEntries = false;
        for (StatusDef def : STATUSES) {
            if (def.category() != category) continue;
            Double val = stats.get(def.id());
            if (!isNonZeroStat(val)) continue;
            hasEntries = true;
            lore.add(StatusSheetKit.statRow(def.label(), def.format(val)));
        }
        if (!hasEntries) {
            lore.add(msg(lang, "player_info_status_none").color(NamedTextColor.GRAY));
        }
        lore.add(Component.empty());
        lore.add(msg(lang, selected ? "player_info_tab_selected" : "player_info_tab_click")
                .color(selected ? NamedTextColor.GREEN : StatusSheetKit.HEADING_GOLD));
        return StatusSheetKit.tabItem(category, msg(lang, category.labelKey()), lore, selected, useGlyph);
    }

    private static boolean isNonZeroStat(Double val) {
        return val != null && val != 0d && Double.isFinite(val);
    }

    private ItemStack mobRecordCard(MobEntry mob, LevelProfile profile, long defeats, String lang) {
        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        lore.add(msg(lang, "adventure_category_line", Component.text(categoryLabel(lang, mob.category())))
                .color(StatusSheetKit.LABEL_COLOR));
        if (profile != null) {
            lore.add(msg(lang, "adventure_level_line", Component.text(profile.level()))
                    .color(NamedTextColor.YELLOW));
        }
        lore.add(msg(lang, "adventure_defeats_line", Component.text(formatWhole(defeats)))
                .color(StatusSheetKit.HEADING_GOLD));
        return StatusSheetKit.customCard("adventure", Material.SPYGLASS,
                msg(lang, "adventure_summary_title").color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD), lore);
    }

    private ItemStack rewardsCard(String lang, LevelProfile profile) {
        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        long exp = profile == null ? 0L : profile.exp();
        long goldMin = profile == null ? 0L : profile.goldMin();
        long goldMax = profile == null ? 0L : profile.goldMax();
        if (exp > 0L) {
            lore.add(msg(lang, "adventure_rewards_exp", Component.text(formatWhole(exp))).color(NamedTextColor.GREEN));
        }
        if (goldMax > 0L) {
            String goldText = goldMin == goldMax
                    ? formatWhole(goldMin)
                    : formatWhole(goldMin) + "〜" + formatWhole(goldMax);
            lore.add(msg(lang, "adventure_rewards_gold", Component.text(goldText)).color(NamedTextColor.YELLOW));
        }
        if (exp <= 0L && goldMax <= 0L) {
            lore.add(msg(lang, "adventure_rewards_none").color(NamedTextColor.GRAY));
        }
        return StatusSheetKit.customCard("adventure_reward", Material.GOLD_INGOT,
                msg(lang, "adventure_rewards_title").color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD), lore);
    }

    private ItemStack dropSummaryCard(State state, List<DropEntry> drops, long defeats, boolean revealItem) {
        String lang = state.lang();
        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        if (!revealItem) {
            lore.add(msg(lang, "adventure_drop_locked").color(NamedTextColor.GRAY));
        } else if (drops.isEmpty()) {
            lore.add(msg(lang, "adventure_drop_none").color(NamedTextColor.GRAY));
        } else {
            int limit = Math.min(drops.size(), MAX_DROP_LORE_LINES);
            for (int i = 0; i < limit; i++) {
                DropEntry drop = drops.get(i);
                boolean revealRate = isRateRevealed(state, defeats, drop);
                Component ratePart = revealRate
                        ? Component.text(" (" + formatRate(drop.rate()) + "%)", NamedTextColor.GOLD)
                        : Component.text(" (" + msgPlain(lang, "adventure_drop_rate_short_hidden") + ")", NamedTextColor.DARK_GRAY);
                lore.add(Component.text("  ", NamedTextColor.DARK_GRAY)
                        .append(itemStyledName(state.defs(), drop.itemId()))
                        .append(Component.text(" x" + formatDropAmount(drop), NamedTextColor.GRAY))
                        .append(ratePart));
            }
            if (drops.size() > MAX_DROP_LORE_LINES) {
                lore.add(msg(lang, "adventure_drop_more", Component.text(drops.size() - MAX_DROP_LORE_LINES))
                        .color(NamedTextColor.GRAY));
            }
            lore.add(DIVIDER);
            lore.add(msg(lang, "adventure_drop_open_hint", Component.text(drops.size())).color(NamedTextColor.GREEN));
        }
        return InventoryMenusPaperArt.icon("inventory",
                ActionMenu.control(ItemStack.of(Material.CHEST)
                        .withCustomName(msg(lang, "adventure_drop_button").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                        .withLore(lore)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
    }

    private static boolean isRateRevealed(State state, long defeats, DropEntry drop) {
        return isRateRevealed(state, defeats, drop.rate());
    }

    private static boolean isRateRevealed(State state, long defeats, double rate) {
        return state.superMode() || defeats >= 10 || rate >= 10.0;
    }

    private static String formatDropAmount(DropEntry drop) {
        return formatDropAmount(drop.minAmount(), drop.maxAmount());
    }

    private static String formatDropAmount(int minAmount, int maxAmount) {
        return minAmount == maxAmount
                ? String.valueOf(minAmount)
                : minAmount + "〜" + maxAmount;
    }

    private static String formatRateRange(double minRate, double maxRate) {
        String minText = formatRate(minRate);
        String maxText = formatRate(maxRate);
        return minText.equals(maxText) ? minText : minText + "〜" + maxText;
    }

    private static List<AggregatedDrop> aggregateDrops(MobEntry mob) {
        Map<String, AggregatedDrop> byItem = new LinkedHashMap<>();
        for (LevelProfile profile : mob.levels()) {
            for (DropEntry drop : profile.drops()) {
                byItem.merge(drop.itemId(),
                        new AggregatedDrop(drop.itemId(), drop.minAmount(), drop.maxAmount(), drop.rate(), drop.rate()),
                        (a, b) -> new AggregatedDrop(
                                a.itemId(),
                                Math.min(a.minAmount(), b.minAmount()),
                                Math.max(a.maxAmount(), b.maxAmount()),
                                Math.min(a.minRate(), b.minRate()),
                                Math.max(a.maxRate(), b.maxRate())));
            }
        }
        return List.copyOf(byItem.values());
    }

    private static List<NumberedMob> filterMobs(State state) {
        List<NumberedMob> result = new ArrayList<>();
        int number = 0;
        for (MobEntry mob : state.catalog().mobs()) {
            if (!state.source().includes(mob)) continue;
            // 出現元の中で先に採番し、討伐状態・検索条件で図鑑番号を変えない。
            number++;
            if (!state.searchItemIds().isEmpty()
                    && state.searchItemIds().stream().noneMatch(mob.allDropIds()::contains)) continue;
            long defeats = state.defeats(mob);
            boolean match = switch (state.filter()) {
                case ALL -> true;
                case ENEMY -> "ENEMY".equals(mob.category());
                case BOSS -> "BOSS".equals(mob.category());
                case DEFEATED -> defeats > 0;
                case UNDEFEATED -> defeats == 0;
            };
            if (match) result.add(new NumberedMob(number, mob, defeats));
        }
        return result;
    }

    private ItemStack mobListIcon(NumberedMob entry, State state, boolean known) {
        String lang = state.lang();
        MobEntry mob = entry.mob();
        long defeats = entry.defeats();
        Component number = Component.text(String.format(Locale.ROOT, "No.%03d ", entry.number()), NamedTextColor.GRAY);
        if (!known) {
            return InventoryMenusPaperArt.icon("bestiary_unknown",
                    control(Material.GRAY_DYE, number.append(Component.text("???", NamedTextColor.GRAY).decorate(TextDecoration.BOLD)),
                            DIVIDER,
                            msg(lang, "adventure_category_line", Component.text(categoryLabel(lang, mob.category())))
                                    .color(NamedTextColor.DARK_GRAY),
                            msg(lang, "adventure_undefeated_hint").color(NamedTextColor.GRAY)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
        }
        List<Component> lore = new ArrayList<>();
        lore.add(DIVIDER);
        lore.add(msg(lang, "adventure_category_line", Component.text(categoryLabel(lang, mob.category())))
                .color(NamedTextColor.AQUA));
        lore.add(msg(lang, "adventure_defeats_line", Component.text(formatWhole(defeats))).color(NamedTextColor.GOLD));
        if (!mob.levels().isEmpty()) {
            int min = mob.levels().getFirst().level();
            int max = mob.levels().getLast().level();
            String lvRange = min == max ? "Lv." + min : "Lv." + min + "〜" + max;
            lore.add(Component.text(lvRange, NamedTextColor.YELLOW));
        }
        lore.add(DIVIDER);
        lore.add(msg(lang, "adventure_drop_button").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        List<AggregatedDrop> drops = aggregateDrops(mob);
        if (drops.isEmpty()) {
            lore.add(msg(lang, "adventure_drop_none").color(NamedTextColor.GRAY));
        } else {
            int limit = Math.min(drops.size(), MAX_DROP_LORE_LINES);
            for (int i = 0; i < limit; i++) {
                AggregatedDrop drop = drops.get(i);
                // 詳細画面で未開示の低確率を一覧画面で漏らさないよう、レベル間の最小確率で開示判定する。
                boolean revealRate = isRateRevealed(state, defeats, drop.minRate());
                Component ratePart = revealRate
                        ? Component.text(" (" + formatRateRange(drop.minRate(), drop.maxRate()) + "%)", NamedTextColor.GOLD)
                        : Component.text(" (" + msgPlain(lang, "adventure_drop_rate_short_hidden") + ")", NamedTextColor.DARK_GRAY);
                lore.add(Component.text("  ", NamedTextColor.DARK_GRAY)
                        .append(itemStyledName(state.defs(), drop.itemId()))
                        .append(Component.text(" x" + formatDropAmount(drop.minAmount(), drop.maxAmount()), NamedTextColor.GRAY))
                        .append(ratePart));
            }
            if (drops.size() > MAX_DROP_LORE_LINES) {
                lore.add(msg(lang, "adventure_drop_more", Component.text(drops.size() - MAX_DROP_LORE_LINES))
                        .color(NamedTextColor.GRAY));
            }
        }
        lore.add(DIVIDER);
        lore.add(msg(lang, "adventure_click_detail").color(NamedTextColor.GREEN));
        return AdventureRecordMobIcon.create(mob.id(), mob.entityType(), mob.icon(), mob.iconModel(),
                mob.iconTexture(), mob.variantKind(),
                number.append(legacy(mob.name()).colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)), lore);
    }

    private ItemStack itemPreview(State state, String itemId, List<Component> extraLore) {
        JsonObject master = state.defs().item(itemId);
        String rawName = master == null ? itemId : text(master, "name", itemId);
        ItemStack stack = ItemAppearance.shopDisplayStack(master, itemId, rawName, 1L, false, state.javaPack(),
                state.bedrock(), state.defs()::item, state.defs()::characterClass);
        List<Component> lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.addAll(extraLore);
        return ActionMenu.control(stack.withLore(lore));
    }

    private static Component itemStyledName(MasterData.Snapshot defs, String itemId) {
        JsonObject master = defs.item(itemId);
        if (master == null) return Component.text(itemId, NamedTextColor.WHITE);
        String raw = text(master, "name", itemId);
        NamedTextColor rarityColor = switch (text(master, "rarity", "").trim().toUpperCase(Locale.ROOT)) {
            case "UNCOMMON" -> NamedTextColor.GREEN;
            case "RARE" -> NamedTextColor.AQUA;
            case "EPIC" -> NamedTextColor.LIGHT_PURPLE;
            case "LEGENDARY" -> NamedTextColor.GOLD;
            case "MYTHIC" -> NamedTextColor.RED;
            default -> NamedTextColor.WHITE;
        };
        return legacy(raw).colorIfAbsent(rarityColor);
    }

    private static String itemName(MasterData.Snapshot defs, String itemId) {
        JsonObject master = defs.item(itemId);
        if (master == null) return itemId;
        String raw = text(master, "name", itemId);
        return MessageCatalog.plainText(raw).strip();
    }

    private static Set<Source> spawnSources(JsonObject summary, JsonObject detail) {
        var sources = java.util.EnumSet.noneOf(Source.class);
        // 空配列は出現元なし。旧 API で項目がないときだけ詳細から補完する。
        if (summary != null && summary.has("spawnSources")) {
            if (summary.get("spawnSources") instanceof JsonArray values) {
                for (JsonElement value : values) {
                    if (!(value instanceof JsonPrimitive key) || !key.isString()) continue;
                    for (Source source : Source.values()) {
                        if (source != Source.ALL && source.name().equals(key.getAsString())) sources.add(source);
                    }
                }
            }
        } else {
            if (detail.get("tags") instanceof JsonArray tags) {
                for (JsonElement tag : tags) {
                    if (tag instanceof JsonPrimitive name && "dungeon".equalsIgnoreCase(name.getAsString()))
                        sources.add(Source.DUNGEON);
                }
            }
            if (detail.get("challenge") instanceof JsonObject) sources.add(Source.BOSS_INSTANCE);
            if (sources.isEmpty()) sources.add(Source.FIELD);
        }
        return Set.copyOf(sources);
    }

    private static MobEntry parseMob(JsonObject raw, JsonObject summary, ChallengeLoot loot, MasterData.Snapshot defs) {
        String id = text(raw, "id", "");
        String category = text(raw, "category", "ENEMY").trim().toUpperCase(Locale.ROOT);
        if (id.isBlank() || (!"ENEMY".equals(category) && !"BOSS".equals(category))) return null;
        String name = text(raw, "name", id);
        String entityType = text(raw, "entityType", "ZOMBIE");
        String icon = text(raw, "icon", "");
        String iconModel = text(raw, "iconModel", "");
        String iconTexture = text(raw, "iconTexture", "");
        String variantKind = variantKind(raw);

        TreeMap<Integer, ParsedLevel> byLevel = new TreeMap<>();
        JsonArray levelArray = raw.get("levels") instanceof JsonArray arr ? arr
                : raw.get("levelProfiles") instanceof JsonArray legacyArr ? legacyArr : null;
        if (levelArray != null && !levelArray.isEmpty()) {
            for (JsonElement el : levelArray) {
                if (!el.isJsonObject()) continue;
                JsonObject override = el.getAsJsonObject();
                int lv = (int) number(override, "level", 0);
                if (lv <= 0 || byLevel.containsKey(lv)) continue;
                JsonObject merged = merge(raw, override);
                byLevel.put(lv, parseLevelProfile(id, lv, merged, loot, defs));
            }
        }
        if (byLevel.isEmpty()) {
            int lv = Math.max(1, (int) number(raw, "level", 1));
            byLevel.put(lv, parseLevelProfile(id, lv, raw, loot, defs));
        }

        List<LevelProfile> profiles = byLevel.values().stream().map(ParsedLevel::profile).toList();
        Set<String> allDrops = new LinkedHashSet<>();
        for (ParsedLevel parsed : byLevel.values()) {
            allDrops.addAll(parsed.searchableDropIds());
        }
        return new MobEntry(id, name, category, entityType, icon, iconModel, iconTexture, variantKind,
                profiles, Set.copyOf(allDrops), spawnSources(summary, raw));
    }

    private static ParsedLevel parseLevelProfile(String mobId, int level, JsonObject merged,
                                                 ChallengeLoot loot, MasterData.Snapshot defs) {
        String name = text(merged, "name", mobId);
        String title = text(merged, "title", "");
        String entityType = text(merged, "entityType", "ZOMBIE");
        String icon = text(merged, "icon", "");
        String iconModel = text(merged, "iconModel", "");
        String iconTexture = text(merged, "iconTexture", "");
        String variantKind = variantKind(merged);
        List<String> lore = parseLoreLines(merged);
        Map<String, Double> stats = parseStats(mobId, level, merged);

        long exp = 0L;
        long goldMin = 0L;
        long goldMax = 0L;
        List<DropEntry> drops = new ArrayList<>();
        Set<String> searchableDropIds = new LinkedHashSet<>();
        JsonObject dropObj = merged.get("drops") instanceof JsonObject obj ? obj : null;
        if (dropObj != null) {
            exp = Math.max(0L, (long) number(dropObj, "exp", 0));
            if (dropObj.get("money") instanceof JsonObject money) {
                long first = Math.max(0L, (long) number(money, "min", 0));
                long last = Math.max(0L, (long) number(money, "max", first));
                goldMin = Math.min(first, last);
                goldMax = Math.max(first, last);
            }
            if (dropObj.get("items") instanceof JsonArray items) {
                for (JsonElement element : items) {
                    if (!element.isJsonObject()) continue;
                    JsonObject entry = element.getAsJsonObject();
                    boolean hidden = bool(entry, "hidden", false);
                    try {
                        String itemId = ChallengeMasterValues.ref(entry.get("itemId"), "item");
                        double rate = ChallengeMasterValues.number(entry, "rate");
                        ChallengeLoot.Range amount = ChallengeLoot.range(entry, "amount");
                        boolean luckAffected = bool(entry, "luckAffected", true);
                        // 非表示ドロップや図鑑非表示品（ペット卵など）は一覧へ出さず、ドロップ検索の対象にだけ含める。
                        searchableDropIds.add(itemId);
                        if (hidden || !isVisibleDrop(defs, itemId)) continue;
                        drops.add(new DropEntry(itemId, rate, amount.min(), amount.max(), luckAffected));
                    } catch (RuntimeException invalid) {
                        LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} の直接ドロップ定義を除外します: {2}",
                                mobId, level, invalid.getMessage());
                    }
                }
            }
            if (loot != null) {
                String tableId = resolveLootTableId(dropObj, mobId, level);
                if (tableId != null) {
                    ChallengeLoot.Table table = loot.table(tableId);
                    if (table == null) {
                        LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} のルートテーブルが未定義です: {2}",
                                mobId, level, tableId);
                    } else {
                        for (var pool : table.pools()) {
                            for (var entry : pool.entries()) {
                                searchableDropIds.add(entry.itemId());
                                if (!isVisibleDrop(defs, entry.itemId())) continue;
                                drops.add(new DropEntry(entry.itemId(), entry.rate(),
                                        entry.quantity().min(), entry.quantity().max(), entry.luckAffected()));
                            }
                        }
                    }
                }
            }
        }
        LevelProfile profile = new LevelProfile(level, name, title, entityType, icon, iconModel, iconTexture, variantKind,
                List.copyOf(lore), Map.copyOf(stats), exp, goldMin, goldMax, List.copyOf(drops));
        return new ParsedLevel(profile, Set.copyOf(searchableDropIds));
    }

    private static Map<String, Double> parseStats(String mobId, int level, JsonObject merged) {
        Map<String, Double> stats = new LinkedHashMap<>();
        JsonElement rawStats = merged.get("baseStats");
        if (rawStats instanceof JsonArray arr) {
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject stat = el.getAsJsonObject();
                String key = text(stat, "status", "").trim().toUpperCase(Locale.ROOT);
                if (key.isEmpty()) continue;
                if (!KNOWN_STATUS_IDS.contains(key)) {
                    LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} の未定義ステータスをスキップします: {2}",
                            mobId, level, key);
                    continue;
                }
                double val = number(stat, "value", 0);
                if (Double.isFinite(val)) stats.put(key, val);
            }
        } else if (rawStats instanceof JsonObject obj) {
            for (var entry : obj.entrySet()) {
                String key = entry.getKey().trim().toUpperCase(Locale.ROOT);
                if (!KNOWN_STATUS_IDS.contains(key)) {
                    LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} の未定義ステータスをスキップします: {2}",
                            mobId, level, key);
                    continue;
                }
                double val = number(obj, entry.getKey(), Double.NaN);
                if (Double.isFinite(val)) stats.put(key, val);
            }
        }
        if (merged.get("shield") instanceof JsonObject shield) {
            if (bool(shield, "enabled", false)) {
                double max = number(shield, "max", 0);
                if (Double.isFinite(max) && max > 0) stats.put("MAX_SHIELD", max);
            } else {
                stats.remove("MAX_SHIELD");
            }
        }
        return stats;
    }

    private static List<String> parseLoreLines(JsonObject merged) {
        List<String> lines = new ArrayList<>();
        JsonArray arr = merged.get("lore") instanceof JsonArray loreArr ? loreArr
                : merged.get("description") instanceof JsonArray descArr ? descArr : null;
        if (arr != null) {
            for (JsonElement el : arr) {
                if (el.isJsonPrimitive()) lines.add(el.getAsString());
            }
        }
        return lines;
    }

    private static String resolveLootTableId(JsonObject dropObj, String mobId, int level) {
        try {
            String id = ChallengeLoot.tableId(dropObj);
            if (id != null) return id;
        } catch (RuntimeException invalid) {
            LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} のルートテーブル参照が不正です: {2}",
                    mobId, level, invalid.getMessage());
            return null;
        }
        if (dropObj.has("lootTableId") && !dropObj.get("lootTableId").isJsonNull()) {
            try {
                return ChallengeMasterValues.ref(dropObj.get("lootTableId"), "loot_table");
            } catch (RuntimeException invalid) {
                LOG.log(System.Logger.Level.WARNING, "Mob {0} Lv.{1} のルートテーブル参照が不正です: {2}",
                        mobId, level, invalid.getMessage());
            }
        }
        return null;
    }

    private static boolean isVisibleDrop(MasterData.Snapshot defs, String itemId) {
        JsonObject master = defs.item(itemId);
        return master == null || !"PET_EGG".equalsIgnoreCase(text(master, "category", "").trim());
    }

    private static String variantKind(JsonObject raw) {
        return raw.get("variant") instanceof JsonObject variant ? text(variant, "kind", "") : "";
    }

    private static JsonObject merge(JsonObject base, JsonObject override) {
        JsonObject target = base.deepCopy();
        override.entrySet().forEach(entry -> {
            JsonElement old = target.get(entry.getKey());
            JsonElement added = entry.getValue();
            target.add(entry.getKey(), old instanceof JsonObject oldObject && added instanceof JsonObject newObject
                    ? merge(oldObject, newObject) : added.deepCopy());
        });
        return target;
    }

    private static ActionMenu framed(InventoryType type, Component title) {
        ActionMenu menu = new ActionMenu(type, title);
        GuiChrome.fillFrame(menu, true);
        return menu;
    }

    private ItemStack pageButton(String lang, String role, boolean enabled, int targetPage, int totalPages) {
        String labelKey = enabled ? ("previous".equals(role) ? "trash_previous" : "trash_next") : "sell_stage_page_disabled";
        String loreKey = enabled ? "sell_stage_page" : "sell_stage_page_unavailable";
        return InventoryMenusPaperArt.navigation(enabled ? role : "disabled",
                control(Material.PLAYER_HEAD, msg(lang, labelKey),
                        msg(lang, loreKey, Component.text(targetPage), Component.text(totalPages))));
    }

    private String filterLabel(String lang, Filter filter) {
        return msgPlain(lang, "adventure_filter_" + filter.name().toLowerCase(Locale.ROOT));
    }

    private String categoryLabel(String lang, String category) {
        return msgPlain(lang, "BOSS".equals(category) ? "adventure_category_boss" : "adventure_category_enemy");
    }

    private Component msg(String lang, String key, Component... args) {
        return api.messages().component(lang, key, args);
    }

    private String msgPlain(String lang, String key) {
        return api.messages().format(lang, key);
    }

    private static Component legacy(String raw) {
        return MessageCatalog.legacy(raw)
                .decoration(TextDecoration.ITALIC, false);
    }

    private static String text(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        var el = obj.get(key);
        return el.isJsonPrimitive() ? el.getAsString() : fallback;
    }

    private static boolean bool(JsonObject obj, String key, boolean fallback) {
        if (obj == null || !(obj.get(key) instanceof JsonPrimitive primitive) || !primitive.isBoolean()) return fallback;
        return primitive.getAsBoolean();
    }

    private static double number(JsonObject obj, String key, double fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        try {
            return obj.get(key).getAsDouble();
        } catch (RuntimeException ignored) {
            // 数値変換できない項目は既定値へフォールバックする。
            return fallback;
        }
    }

    private static String formatWhole(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private static String formatStatNumber(double value) {
        if (!Double.isFinite(value)) return "0";
        return StatusSheetKit.formatNumber(value);
    }

    private static String formatRate(double value) {
        if (!Double.isFinite(value)) return "0";
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static Set<String> immutableOrderedSet(Set<String> source) {
        if (source == null || source.isEmpty()) return Set.of();
        return Collections.unmodifiableSet(new LinkedHashSet<>(source));
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(label).withLore(List.of(lore)));
    }
}
