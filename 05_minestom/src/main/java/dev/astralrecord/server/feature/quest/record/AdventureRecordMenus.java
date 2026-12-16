package dev.astralrecord.server.feature.quest.record;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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

/** 冒険記録（モブ図鑑・カテゴリ絞込・ドロップ検索・詳細・レベル選択・ステータス詳細）を提供する GUI。 */
public final class AdventureRecordMenus {
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    private static final Component DIVIDER = Component.text("◈───────────◈", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false);
    private static final int PAGE_SIZE = 45;
    private static final int[] DROP_SLOTS = {
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private enum Filter { ALL, ENEMY, BOSS, DEFEATED, UNDEFEATED }

    private record DropEntry(String itemId, double rate, int minAmount, int maxAmount, boolean luckAffected) {}

    private record LevelProfile(int level, double maxHp, double atk, double def, double matk, double mdef,
                                double speed, long exp, long gold, List<DropEntry> drops, Map<String, Double> extraStats) {}

    private record MobEntry(String id, String name, String category, String entityType, String icon, String iconModel,
                            String iconTexture, String variantKind, List<String> description,
                            List<LevelProfile> levels, Set<String> allDropIds) {}

    private record DefeatRecord(String mobId, long defeatCount, String firstDefeatedAt, String lastDefeatedAt) {}

    private record Catalog(String revision, List<MobEntry> mobs, List<String> droppableItemIds) {}

    private record State(Catalog catalog, Map<String, DefeatRecord> records, MasterData.Snapshot defs,
                         boolean superMode, boolean javaPack, boolean bedrock, String lang,
                         Filter filter, String searchItemId, int listPage, Runnable back) {
        State withFilter(Filter next) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, next, null, 0, back);
        }

        State withSearch(String itemId) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, Filter.ALL, itemId, 0, back);
        }

        State withListPage(int page) {
            return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, filter, searchItemId, page, back);
        }
    }

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private volatile Catalog cachedCatalog;

    public AdventureRecordMenus(AstralApi api, MasterData masters, PlayerSessions sessions) {
        this.api = Objects.requireNonNull(api);
        this.masters = Objects.requireNonNull(masters);
        this.sessions = Objects.requireNonNull(sessions);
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
                Catalog catalog = loadCatalog(defs.revision());
                Map<String, DefeatRecord> records = loadRecords(accountId);
                return new State(catalog, records, defs, superMode, javaPack, bedrock, lang, Filter.ALL, null, 0, back);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).whenComplete((state, error) -> {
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

    private Catalog loadCatalog(String revision) throws IOException {
        Catalog current = cachedCatalog;
        if (current != null && Objects.equals(current.revision(), revision)) return current;
        JsonArray rawMobs = api.readMaster("Mob").getAsJsonArray();
        ChallengeLoot loot = null;
        try {
            loot = ChallengeLoot.loadFieldTables(api::readMaster);
        } catch (IOException failure) {
            // ルートテーブル読込失敗時は直接ドロップのみで継続する
            ServerExceptions.report("AdventureRecordMenus#loadCatalog", failure);
        }
        List<MobEntry> mobs = new ArrayList<>();
        Set<String> droppable = new LinkedHashSet<>();
        for (JsonElement element : rawMobs) {
            if (!element.isJsonObject()) continue;
            MobEntry entry = parseMob(element.getAsJsonObject(), loot);
            if (entry != null) {
                mobs.add(entry);
                droppable.addAll(entry.allDropIds());
            }
        }
        mobs.sort(Comparator.comparing((MobEntry m) -> !"BOSS".equals(m.category()))
                .thenComparing(m -> m.levels().isEmpty() ? Integer.MAX_VALUE : m.levels().getFirst().level())
                .thenComparing(MobEntry::id));
        Catalog built = new Catalog(revision, List.copyOf(mobs), List.copyOf(droppable));
        cachedCatalog = built;
        return built;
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
        List<MobEntry> filtered = filterMobs(state);
        int totalPages = Math.max(1, Math.ceilDiv(filtered.size(), PAGE_SIZE));
        int page = Math.clamp(state.listPage(), 0, totalPages - 1);
        State current = page == state.listPage() ? state : state.withListPage(page);
        String lang = current.lang();

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, filtered.size());
        for (int i = start; i < end; i++) {
            MobEntry mob = filtered.get(i);
            DefeatRecord rec = current.records().get(mob.id());
            long defeats = rec == null ? 0L : rec.defeatCount();
            boolean known = current.superMode() || defeats > 0;
            ItemStack icon = mobListIcon(mob, defeats, known, lang);
            menu.button(i - start, icon, () -> {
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

        menu.button(47, InventoryMenusPaperArt.icon("adventure",
                control(Material.SPYGLASS, msg(lang, "adventure_filter_button").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, "adventure_filter_current", Component.text(filterLabel(lang, current.filter()))).color(NamedTextColor.YELLOW),
                        msg(lang, "adventure_filter_hint").color(NamedTextColor.GRAY)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
            GuiSound.SELECT.play(player);
            showFilter(player, current);
        });

        String searchLabel = current.searchItemId() == null
                ? msgPlain(lang, "adventure_search_none")
                : itemName(current.defs(), current.searchItemId());
        menu.button(48, InventoryMenusPaperArt.icon("guide",
                control(Material.KNOWLEDGE_BOOK, msg(lang, "adventure_search_button").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, "adventure_search_current", Component.text(searchLabel)).color(NamedTextColor.YELLOW),
                        msg(lang, "adventure_search_hint").color(NamedTextColor.GRAY)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
            GuiSound.SELECT.play(player);
            showItemSearch(player, current, 0);
        });

        if (current.back() != null) {
            menu.button(49, InventoryMenusPaperArt.navigation("back",
                    control(Material.PLAYER_HEAD, msg(lang, "back_main").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                            msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
                GuiSound.SELECT.play(player);
                current.back().run();
            });
        } else {
            menu.button(49, InventoryMenusPaperArt.icon("close",
                    control(Material.BARRIER, msg(lang, "close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                            msg(lang, "close_hint").color(NamedTextColor.GRAY))), () -> {
                GuiSound.CLOSE.play(player);
                player.closeInventory();
            });
        }

        long discovered = current.catalog().mobs().stream()
                .filter(m -> {
                    var rec = current.records().get(m.id());
                    return rec != null && rec.defeatCount() > 0;
                })
                .count();
        long totalDefeats = current.records().values().stream().mapToLong(DefeatRecord::defeatCount).sum();
        menu.setItemStack(50, InventoryMenusPaperArt.icon("adventure",
                control(Material.SPYGLASS, msg(lang, "adventure_summary_title").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        DIVIDER,
                        msg(lang, "adventure_summary_discovered", Component.text(discovered),
                                Component.text(current.catalog().mobs().size())).color(NamedTextColor.YELLOW),
                        msg(lang, "adventure_summary_total_defeats", Component.text(totalDefeats)).color(NamedTextColor.GRAY)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));

        if (BedrockInventoryBridge.open(player, menu) != null && cue != null) cue.play(player);
    }

    private void showFilter(Player player, State state) {
        String lang = state.lang();
        Component title = ChestGuiTitle.plain(msg(lang, "adventure_filter_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_3_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

        Filter[] options = { Filter.ALL, Filter.ENEMY, Filter.BOSS, Filter.DEFEATED, Filter.UNDEFEATED };
        int[] slots = { 10, 11, 13, 15, 16 };
        for (int i = 0; i < options.length; i++) {
            Filter opt = options[i];
            boolean selected = state.filter() == opt && state.searchItemId() == null;
            Material mat = selected ? Material.LIME_CONCRETE : Material.SPYGLASS;
            String role = selected ? "confirm" : "adventure";
            menu.button(slots[i], InventoryMenusPaperArt.icon(role,
                    control(mat, Component.text(filterLabel(lang, opt),
                                    selected ? NamedTextColor.GREEN : NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, selected ? "adventure_filter_selected" : "adventure_filter_click")
                                    .color(selected ? NamedTextColor.GREEN : NamedTextColor.GRAY)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
                showMobList(player, state.withFilter(opt), GuiSound.TOGGLE);
            });
        }

        menu.button(22, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            showMobList(player, state, GuiSound.SELECT);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void showItemSearch(Player player, State state, int pageIndex) {
        String lang = state.lang();
        List<String> items = state.catalog().droppableItemIds();
        int totalPages = Math.max(1, Math.ceilDiv(items.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_search_title")
                .color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, items.size());
        for (int i = start; i < end; i++) {
            String itemId = items.get(i);
            ItemStack preview = itemPreview(state, itemId, List.of(
                    DIVIDER, msg(lang, "adventure_search_pick").color(NamedTextColor.GREEN)));
            menu.button(i - start, preview, () -> showMobList(player, state.withSearch(itemId), GuiSound.SELECT));
        }

        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> { GuiSound.PAGE.play(player); showItemSearch(player, state, page - 1); }
                        : () -> GuiSound.DENY.play(player));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> { GuiSound.PAGE.play(player); showItemSearch(player, state, page + 1); }
                        : () -> GuiSound.DENY.play(player));
        if (state.searchItemId() != null) {
            menu.button(48, InventoryMenusPaperArt.icon("cancel",
                    control(Material.RED_CONCRETE, msg(lang, "adventure_search_clear").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                            DIVIDER, msg(lang, "adventure_search_clear_hint").color(NamedTextColor.GRAY))), () -> {
                showMobList(player, state.withSearch(null), GuiSound.CANCEL);
            });
        }
        menu.button(49, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            showMobList(player, state, GuiSound.SELECT);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void showMobDetail(Player player, State state, MobEntry mob, int levelIndex) {
        String lang = state.lang();
        int safeIdx = mob.levels().isEmpty() ? 0 : Math.clamp(levelIndex, 0, mob.levels().size() - 1);
        LevelProfile profile = mob.levels().isEmpty() ? null : mob.levels().get(safeIdx);
        DefeatRecord rec = state.records().get(mob.id());
        long defeats = rec == null ? 0L : rec.defeatCount();

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_detail_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = framed(title);

        // 上段中央：モブ頭＋討伐記録
        List<Component> headerLore = new ArrayList<>();
        headerLore.add(DIVIDER);
        headerLore.add(msg(lang, "adventure_category_line", Component.text(categoryLabel(lang, mob.category())))
                .color(NamedTextColor.AQUA));
        headerLore.add(msg(lang, "adventure_defeats_line", Component.text(defeats)).color(NamedTextColor.GOLD));
        if (profile != null) {
            headerLore.add(msg(lang, "adventure_level_line", Component.text(profile.level())).color(NamedTextColor.YELLOW));
        }
        if (!mob.description().isEmpty()) {
            headerLore.add(Component.empty());
            for (String line : mob.description()) headerLore.add(legacy(line).colorIfAbsent(NamedTextColor.GRAY));
        }
        menu.setItemStack(13, AdventureRecordMobIcon.create(mob.id(), mob.entityType(), mob.icon(),
                mob.iconModel(), mob.iconTexture(), mob.variantKind(),
                legacy(mob.name()).colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD), headerLore));

        // レベル選択ボタン（スロット 20）
        if (mob.levels().size() > 1) {
            menu.button(20, InventoryMenusPaperArt.icon("settings",
                    control(Material.COMPARATOR, msg(lang, "adventure_level_select_button").color(NamedTextColor.YELLOW).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            msg(lang, "adventure_level_line", Component.text(profile.level())).color(NamedTextColor.GOLD),
                            msg(lang, "adventure_level_select_hint", Component.text(mob.levels().size())).color(NamedTextColor.GRAY)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
                GuiSound.SELECT.play(player);
                showLevelSelect(player, state, mob, safeIdx, 0);
            });
        } else if (profile != null) {
            menu.setItemStack(20, InventoryMenusPaperArt.icon("settings",
                    control(Material.COMPARATOR, msg(lang, "adventure_level_line", Component.text(profile.level()))
                            .color(NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), DIVIDER))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));
        }

        // ステータス詳細ボタン（スロット 24）
        if (profile != null) {
            menu.button(24, InventoryMenusPaperArt.icon("skill",
                    control(Material.ENCHANTING_TABLE, msg(lang, "adventure_status_button").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                            DIVIDER,
                            Component.text("HP: " + formatNum(profile.maxHp()) + "  ATK: " + formatNum(profile.atk()), NamedTextColor.GRAY),
                            msg(lang, "adventure_status_hint").color(NamedTextColor.YELLOW)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE), () -> {
                GuiSound.SELECT.play(player);
                showStatusDetail(player, state, mob, safeIdx);
            });
        }

        // ドロップ一覧（スロット 28..34, 37..43）
        List<DropEntry> drops = profile == null ? List.of() : profile.drops();
        for (int i = 0; i < Math.min(drops.size(), DROP_SLOTS.length); i++) {
            DropEntry drop = drops.get(i);
            boolean revealItem = state.superMode() || defeats >= 1;
            boolean revealRate = state.superMode() || defeats >= 10 || drop.rate() >= 10.0;
            if (!revealItem) {
                menu.setItemStack(DROP_SLOTS[i], InventoryMenusPaperArt.icon("unset",
                        control(Material.GRAY_DYE, Component.text("???", NamedTextColor.DARK_GRAY).decorate(TextDecoration.BOLD),
                                DIVIDER, msg(lang, "adventure_drop_locked").color(NamedTextColor.GRAY)))
                        .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));
            } else {
                List<Component> dropLore = new ArrayList<>();
                dropLore.add(DIVIDER);
                String qty = drop.minAmount() == drop.maxAmount()
                        ? String.valueOf(drop.minAmount())
                        : drop.minAmount() + "〜" + drop.maxAmount();
                dropLore.add(msg(lang, "adventure_drop_amount", Component.text(qty)).color(NamedTextColor.GRAY));
                if (revealRate) {
                    dropLore.add(msg(lang, "adventure_drop_rate", Component.text(formatNum(drop.rate()) + "%"))
                            .color(NamedTextColor.GOLD));
                } else {
                    dropLore.add(msg(lang, "adventure_drop_rate_hidden").color(NamedTextColor.DARK_GRAY));
                }
                menu.setItemStack(DROP_SLOTS[i], itemPreview(state, drop.itemId(), dropLore));
            }
        }

        menu.button(49, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, msg(lang, "adventure_back_list").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            showMobList(player, state, GuiSound.SELECT);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void showLevelSelect(Player player, State state, MobEntry mob, int currentLevelIdx, int pageIndex) {
        String lang = state.lang();
        List<LevelProfile> levels = mob.levels();
        int totalPages = Math.max(1, Math.ceilDiv(levels.size(), PAGE_SIZE));
        int page = Math.clamp(pageIndex, 0, totalPages - 1);

        Component title = ChestGuiTitle.plain(msg(lang, "adventure_level_select_title")
                .color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);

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
                            Component.text("HP: " + formatNum(lp.maxHp()) + "  EXP: " + lp.exp(), NamedTextColor.GRAY),
                            msg(lang, "adventure_level_pick").color(NamedTextColor.YELLOW)))
                    .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
            menu.button(i - start, btn, () -> {
                GuiSound.SELECT.play(player);
                showMobDetail(player, state, mob, idx);
            });
        }

        menu.button(45, pageButton(lang, "previous", page > 0, page, totalPages),
                page > 0 ? () -> { GuiSound.PAGE.play(player); showLevelSelect(player, state, mob, currentLevelIdx, page - 1); }
                        : () -> GuiSound.DENY.play(player));
        menu.button(53, pageButton(lang, "next", page + 1 < totalPages, page + 2, totalPages),
                page + 1 < totalPages ? () -> { GuiSound.PAGE.play(player); showLevelSelect(player, state, mob, currentLevelIdx, page + 1); }
                        : () -> GuiSound.DENY.play(player));
        menu.button(49, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, msg(lang, "adventure_back_detail").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            GuiSound.SELECT.play(player);
            showMobDetail(player, state, mob, currentLevelIdx);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void showStatusDetail(Player player, State state, MobEntry mob, int levelIdx) {
        String lang = state.lang();
        LevelProfile profile = mob.levels().get(levelIdx);
        Component title = ChestGuiTitle.plain(msg(lang, "adventure_status_title")
                .color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD));
        ActionMenu menu = framed(title);

        menu.setItemStack(13, AdventureRecordMobIcon.create(mob.id(), mob.entityType(), mob.icon(),
                mob.iconModel(), mob.iconTexture(), mob.variantKind(),
                legacy(mob.name()).colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(DIVIDER, msg(lang, "adventure_level_line", Component.text(profile.level())).color(NamedTextColor.YELLOW))));

        // 基本戦闘ステータスカード（スロット 20..24）
        menu.setItemStack(20, statCard(Material.REDSTONE, NamedTextColor.RED, "HP", formatNum(profile.maxHp())));
        menu.setItemStack(21, statCard(Material.IRON_SWORD, NamedTextColor.GOLD, "ATK", formatNum(profile.atk())));
        menu.setItemStack(22, statCard(Material.SHIELD, NamedTextColor.AQUA, "DEF", formatNum(profile.def())));
        menu.setItemStack(23, statCard(Material.AMETHYST_SHARD, NamedTextColor.LIGHT_PURPLE, "MATK", formatNum(profile.matk())));
        menu.setItemStack(24, statCard(Material.ENDER_PEARL, NamedTextColor.BLUE, "MDEF", formatNum(profile.mdef())));

        // 報酬・機動（スロット 30..32）
        menu.setItemStack(30, statCard(Material.FEATHER, NamedTextColor.WHITE, "SPD", formatNum(profile.speed())));
        menu.setItemStack(31, statCard(Material.EXPERIENCE_BOTTLE, NamedTextColor.GREEN, "EXP", String.valueOf(profile.exp())));
        menu.setItemStack(32, InventoryMenusPaperArt.navigation("currency",
                control(Material.PLAYER_HEAD, Component.text("GOLD", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                        DIVIDER, Component.text(profile.gold() + " G", NamedTextColor.YELLOW)))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE));

        menu.button(49, InventoryMenusPaperArt.navigation("back",
                control(Material.PLAYER_HEAD, msg(lang, "adventure_back_detail").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        msg(lang, "back_hint").color(NamedTextColor.GRAY))), () -> {
            GuiSound.SELECT.play(player);
            showMobDetail(player, state, mob, levelIdx);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private static ItemStack statCard(Material material, NamedTextColor color, String label, String value) {
        return ActionMenu.control(ItemStack.of(material)
                .withCustomName(Component.text("◆ " + label, color).decorate(TextDecoration.BOLD))
                .withLore(List.of(DIVIDER, Component.text(value, NamedTextColor.WHITE))))
                .with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
    }

    private List<MobEntry> filterMobs(State state) {
        List<MobEntry> result = new ArrayList<>();
        for (MobEntry mob : state.catalog().mobs()) {
            if (state.searchItemId() != null) {
                if (mob.allDropIds().contains(state.searchItemId())) result.add(mob);
                continue;
            }
            var rec = state.records().get(mob.id());
            long defeats = rec == null ? 0L : rec.defeatCount();
            boolean match = switch (state.filter()) {
                case ALL -> true;
                case ENEMY -> "ENEMY".equals(mob.category());
                case BOSS -> "BOSS".equals(mob.category());
                case DEFEATED -> defeats > 0;
                case UNDEFEATED -> defeats == 0;
            };
            if (match) result.add(mob);
        }
        return result;
    }

    private ItemStack mobListIcon(MobEntry mob, long defeats, boolean known, String lang) {
        if (!known) {
            return InventoryMenusPaperArt.icon("unset",
                    control(Material.GRAY_DYE, Component.text("???", NamedTextColor.DARK_GRAY).decorate(TextDecoration.BOLD),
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
        lore.add(msg(lang, "adventure_defeats_line", Component.text(defeats)).color(NamedTextColor.GOLD));
        if (!mob.levels().isEmpty()) {
            int min = mob.levels().getFirst().level();
            int max = mob.levels().getLast().level();
            String lvRange = min == max ? "Lv." + min : "Lv." + min + "〜" + max;
            lore.add(Component.text(lvRange, NamedTextColor.YELLOW));
        }
        lore.add(DIVIDER);
        lore.add(msg(lang, "adventure_click_detail").color(NamedTextColor.GREEN));
        return AdventureRecordMobIcon.create(mob.id(), mob.entityType(), mob.icon(), mob.iconModel(),
                mob.iconTexture(), mob.variantKind(),
                legacy(mob.name()).colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD), lore);
    }

    private ItemStack itemPreview(State state, String itemId, List<Component> extraLore) {
        JsonObject master = state.defs().item(itemId);
        String name = itemName(state.defs(), itemId);
        ItemStack stack = ItemAppearance.displayStack(master, itemId, name, 1L, false, state.javaPack(),
                state.bedrock(), null, state.defs()::item, state.defs()::characterClass);
        List<Component> lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.addAll(extraLore);
        return ActionMenu.control(stack.withLore(lore));
    }

    private static String itemName(MasterData.Snapshot defs, String itemId) {
        JsonObject master = defs.item(itemId);
        if (master == null) return itemId;
        String raw = text(master, "name", itemId);
        return PlainTextComponentSerializer.plainText().serialize(legacy(raw)).strip();
    }

    private static MobEntry parseMob(JsonObject raw, ChallengeLoot loot) {
        String id = text(raw, "id", "");
        String category = text(raw, "category", "ENEMY").trim().toUpperCase(Locale.ROOT);
        if (id.isBlank() || (!"ENEMY".equals(category) && !"BOSS".equals(category))) return null;
        String name = text(raw, "name", id);
        String entityType = text(raw, "entityType", "ZOMBIE");
        String icon = text(raw, "icon", "");
        String iconModel = text(raw, "iconModel", "");
        String iconTexture = text(raw, "iconTexture", "");
        String variantKind = raw.has("variant") && raw.get("variant").isJsonObject()
                ? text(raw.getAsJsonObject("variant"), "kind", "") : "";
        List<String> description = new ArrayList<>();
        if (raw.has("description") && raw.get("description").isJsonArray()) {
            for (JsonElement line : raw.getAsJsonArray("description")) {
                if (line.isJsonPrimitive()) description.add(line.getAsString());
            }
        }

        List<LevelProfile> profiles = new ArrayList<>();
        Set<String> allDrops = new LinkedHashSet<>();
        JsonArray levelArray = raw.has("levelProfiles") && raw.get("levelProfiles").isJsonArray()
                ? raw.getAsJsonArray("levelProfiles") : null;
        if (levelArray != null && !levelArray.isEmpty()) {
            for (JsonElement el : levelArray) {
                if (!el.isJsonObject()) continue;
                LevelProfile lp = parseLevelProfile(id, raw, el.getAsJsonObject(), loot);
                profiles.add(lp);
                lp.drops().forEach(d -> allDrops.add(d.itemId()));
            }
        } else {
            LevelProfile fallback = parseLevelProfile(id, raw, raw, loot);
            profiles.add(fallback);
            fallback.drops().forEach(d -> allDrops.add(d.itemId()));
        }
        profiles.sort(Comparator.comparingInt(LevelProfile::level));
        return new MobEntry(id, name, category, entityType, icon, iconModel, iconTexture, variantKind,
                List.copyOf(description), List.copyOf(profiles), Set.copyOf(allDrops));
    }

    private static LevelProfile parseLevelProfile(String mobId, JsonObject root, JsonObject obj, ChallengeLoot loot) {
        int level = (int) number(obj, "level", number(root, "level", 1));
        JsonObject stats = obj.has("baseStats") && obj.get("baseStats").isJsonObject()
                ? obj.getAsJsonObject("baseStats")
                : root.has("baseStats") && root.get("baseStats").isJsonObject()
                ? root.getAsJsonObject("baseStats") : new JsonObject();
        double hp = statNumber(stats, "maxHp", "HP", 20);
        double atk = statNumber(stats, "attack", "ATK", 1);
        double def = statNumber(stats, "defense", "DEF", 0);
        double matk = statNumber(stats, "magicAttack", "MATK", 0);
        double mdef = statNumber(stats, "magicDefense", "MDEF", 0);
        double spd = statNumber(stats, "moveSpeed", "SPEED", 0.25);
        long exp = (long) number(obj, "exp", number(root, "exp", 0));
        long gold = (long) number(obj, "gold", number(root, "gold", 0));

        List<DropEntry> drops = new ArrayList<>();
        JsonObject dropObj = obj.has("drops") && obj.get("drops").isJsonObject()
                ? obj.getAsJsonObject("drops")
                : root.has("drops") && root.get("drops").isJsonObject()
                ? root.getAsJsonObject("drops") : null;
        if (dropObj != null) {
            for (var item : ChallengeLoot.fieldItems(dropObj, mobId)) {
                drops.add(new DropEntry(item.itemId(), item.rate(), item.quantity().min(), item.quantity().max(), item.luckAffected()));
            }
            if (loot != null && dropObj.has("lootTableId") && !dropObj.get("lootTableId").isJsonNull()) {
                String ref = dropObj.get("lootTableId").isJsonObject()
                        ? text(dropObj.getAsJsonObject("lootTableId"), "ref", "")
                        : text(dropObj, "lootTableId", "");
                String tableId = ref.contains(":") ? ref.substring(ref.indexOf(':') + 1).trim() : ref.trim();
                ChallengeLoot.Table table = loot.table(tableId);
                if (table != null) {
                    for (var pool : table.pools()) {
                        for (var entry : pool.entries()) {
                            drops.add(new DropEntry(entry.itemId(), entry.rate(),
                                    entry.quantity().min(), entry.quantity().max(), entry.luckAffected()));
                        }
                    }
                }
            }
        }
        return new LevelProfile(level, hp, atk, def, matk, mdef, spd, exp, gold, List.copyOf(drops), Map.of());
    }

    private ActionMenu framed(Component title) {
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        ItemStack frame = InventoryMenusPaperArt.icon("frame", control(Material.BLACK_STAINED_GLASS_PANE, Component.space()));
        ItemStack panel = blankPanel();
        for (int slot = 0; slot < menu.getSize(); slot++) {
            int col = slot % 9;
            menu.setItemStack(slot, (slot < 9 || slot >= 45 || col == 0 || col == 8) ? frame : panel);
        }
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
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw.replace('§', '&'))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static String text(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        var el = obj.get(key);
        return el.isJsonPrimitive() ? el.getAsString() : fallback;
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

    private static double statNumber(JsonObject stats, String primary, String alt, double fallback) {
        if (stats.has(primary) && !stats.get(primary).isJsonNull()) return number(stats, primary, fallback);
        return number(stats, alt, fallback);
    }

    private static String formatNum(double value) {
        if (!Double.isFinite(value)) return "0";
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static ItemStack blankPanel() {
        return InventoryMenusPaperArt.icon("panel", control(Material.GRAY_STAINED_GLASS_PANE, Component.space()));
    }

    private static ItemStack control(Material material, Component label, Component... lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(label).withLore(List.of(lore)));
    }
}
