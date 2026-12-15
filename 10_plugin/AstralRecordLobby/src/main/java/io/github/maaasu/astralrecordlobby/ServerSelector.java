package io.github.maaasu.astralrecordlobby;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ServerSelector {
    private static final String LORE_SECTION_SEPARATOR = "◈───────────◈";
    private static final Set<String> ITEM_FLAG_EXCLUSIONS = Set.of(
        "HIDE_CUSTOM_NAME",
        "HIDE_ITEM_NAME",
        "HIDE_LORE",
        "HIDE_TOOLTIP"
    );
    private static final ItemFlag[] VANILLA_HIDE_FLAGS = resolveVanillaHideFlags();

    private final AstralRecordLobbyPlugin plugin;
    private final LobbyNpc npc;

    ServerSelector(AstralRecordLobbyPlugin plugin) {
        this.plugin = plugin;
        this.npc = new LobbyNpc(plugin, "selector.npc", "server_selector", "冒険の受付", true);
    }

    void spawnNpc() { npc.start(); }
    void removeNpc() { npc.stop(); }
    boolean isSelector(Entity entity) { return npc.matches(entity); }
    double raycastDistance() { return npc.raycastDistance(); }

    /**
     * ゲーム参加画面を即時表示し、APIから取得した人数情報で非同期更新する。
     *
     * @param player GUIを開くプレイヤー
     */
    void open(Player player) {
        int configuredSize = plugin.getConfig().getInt("selector.size", 27);
        int size = Math.max(9, Math.min(54, ((configuredSize + 8) / 9) * 9));
        SelectorHolder holder = new SelectorHolder();
        Inventory inventory = Bukkit.createInventory(
            holder, size, Component.text(plugin.getConfig().getString("selector.title", "ゲームに参加")));
        holder.inventory = inventory;
        populateEntries(holder, player, Map.of(), StatusLoadState.LOADING, null, Map.of(), StatusLoadState.LOADING, null);
        player.openInventory(inventory);

        String mainServer = LobbyGameTarget.gameServer(plugin.getConfig(), plugin.serverId());
        String devServer = LobbyGameTarget.devServer(plugin.getConfig(), plugin.serverId());
        if (mainServer.isEmpty() && devServer.isEmpty()) return;
        UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Map<String, LobbyApiClient.ServerPresence> presences;
            StatusLoadState loadState;
            LobbyApiClient.Admission mainAdmission = null;
            LobbyApiClient.Admission devAdmission = null;
            try {
                plugin.cacheAdmission(playerId, plugin.api().getAdmission(playerId, plugin.serverId()));
                if (!mainServer.isEmpty()) {
                    mainAdmission = plugin.api().getAdmission(playerId, mainServer);
                }
                if (!devServer.isEmpty()) {
                    devAdmission = plugin.api().getAdmission(playerId, devServer);
                }
                presences = plugin.api().getServers();
                loadState = StatusLoadState.AVAILABLE;
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Failed to load server selector status: " + exception.getMessage());
                presences = Map.of();
                loadState = StatusLoadState.FAILED;
            }
            Map<String, LobbyApiClient.ServerPresence> devPresences = presences;
            StatusLoadState devLoadState = loadState;
            LobbyApiClient devApi = plugin.devApi();
            if (!devServer.isEmpty() && devApi != null) {
                try {
                    devPresences = devApi.getServers();
                    devLoadState = StatusLoadState.AVAILABLE;
                } catch (RuntimeException exception) {
                    plugin.getLogger().warning("Failed to load dev server selector status: " + exception.getMessage());
                    devPresences = Map.of();
                    devLoadState = StatusLoadState.FAILED;
                }
            }
            Map<String, LobbyApiClient.ServerPresence> result = presences;
            StatusLoadState resultState = loadState;
            LobbyApiClient.Admission resolvedMainAdmission = mainAdmission;
            Map<String, LobbyApiClient.ServerPresence> devResult = devPresences;
            StatusLoadState devResultState = devLoadState;
            LobbyApiClient.Admission resolvedDevAdmission = devAdmission;
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player current = Bukkit.getPlayer(playerId);
                if (current == null || !current.isOnline()
                    || current.getOpenInventory().getTopInventory().getHolder() != holder) return;
                populateEntries(holder, current, result, resultState, resolvedMainAdmission,
                    devResult, devResultState, resolvedDevAdmission);
            });
        });
    }

    /**
     * 設定済みサーバーアイコンへ閲覧者別の人数・接続可否を反映する。
     */
    private void populateEntries(
        SelectorHolder holder,
        Player player,
        Map<String, LobbyApiClient.ServerPresence> presences,
        StatusLoadState loadState,
        LobbyApiClient.Admission mainAdmission,
        Map<String, LobbyApiClient.ServerPresence> devPresences,
        StatusLoadState devLoadState,
        LobbyApiClient.Admission devAdmission
    ) {
        holder.targets.clear();
        holder.inventory.clear();
        var config = plugin.getConfig();
        String server = LobbyGameTarget.gameServer(config, plugin.serverId());
        int center = holder.inventory.getSize() / 2;
        int configuredSlot = config.getInt("selector.entry.slot", center);
        int slot = configuredSlot >= 0 && configuredSlot < holder.inventory.getSize() ? configuredSlot : center;
        Material material = Material.matchMaterial(config.getString("selector.entry.material", "COMPASS"));
        if (material == null || material.isAir()) material = Material.COMPASS;
        ItemStack item = new ItemStack(server.isEmpty() ? Material.BARRIER : material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(createEntryDisplayName(config.getString("selector.entry.name", "冒険へ出発")));
        List<Component> lore = createEntryLore(config.getStringList("selector.entry.lore"));
        lore.add(Component.text("❖ 接続情報", NamedTextColor.AQUA, TextDecoration.BOLD));
        if (server.isEmpty()) {
            lore.add(detailLine("ゲームへの接続は準備中です", NamedTextColor.RED));
        } else if (loadState == StatusLoadState.AVAILABLE && mainAdmission != null && !mainAdmission.admitted()) {
            lore.add(detailLine(admissionDeniedText(mainAdmission), NamedTextColor.RED));
        } else {
            var presence = presences.get(server.toLowerCase(Locale.ROOT));
            boolean connectable = appendServerStatus(lore, presence, plugin.permissionOf(player.getUniqueId()),
                plugin.hasActiveVip(player.getUniqueId()), loadState);
            if (connectable) {
                holder.targets.put(slot, server);
            }
        }
        lore.add(Component.empty());
        lore.add(sectionSeparator());
        meta.lore(lore);
        applyVanillaHideFlags(meta);
        item.setItemMeta(meta);
        holder.inventory.setItem(slot, item);

        String devServer = LobbyGameTarget.devServer(config, plugin.serverId());
        if (!devServer.isEmpty() && !devServer.equalsIgnoreCase(server)) {
            int defaultDevSlot = holder.inventory.getSize() - 1;
            int configuredDevSlot = config.getInt("selector.devEntry.slot", defaultDevSlot);
            int devSlot = configuredDevSlot >= 0 && configuredDevSlot < holder.inventory.getSize() && configuredDevSlot != slot
                ? configuredDevSlot
                : (defaultDevSlot != slot ? defaultDevSlot : Math.max(0, slot - 1));
            Material devMaterial = Material.matchMaterial(config.getString("selector.devEntry.material", "REDSTONE"));
            if (devMaterial == null || devMaterial.isAir()) devMaterial = Material.REDSTONE;
            ItemStack devItem = new ItemStack(devMaterial);
            ItemMeta devMeta = devItem.getItemMeta();
            devMeta.displayName(createSubEntryDisplayName(config.getString("selector.devEntry.name", "テストサーバー (DEV)")));
            List<String> devConfiguredLore = config.getStringList("selector.devEntry.lore");
            if (devConfiguredLore.isEmpty()) {
                devConfiguredLore = List.of("開発・先行体験用のテストサーバーです");
            }
            List<Component> devLore = createEntryLore(devConfiguredLore);
            devLore.add(Component.text("❖ 接続情報", NamedTextColor.GRAY, TextDecoration.BOLD));
            int playerPermission = plugin.permissionOf(player.getUniqueId());
            if (loadState == StatusLoadState.LOADING) {
                devLore.add(detailLine("接続情報を取得しています...", NamedTextColor.GRAY));
            } else if (loadState == StatusLoadState.FAILED) {
                devLore.add(detailLine("接続情報を利用できません", NamedTextColor.RED));
            } else if (devAdmission == null || !devAdmission.admitted()) {
                devLore.add(detailLine(admissionDeniedText(devAdmission), NamedTextColor.DARK_GRAY));
            } else {
                var devPresence = devPresences.get(devServer.toLowerCase(Locale.ROOT));
                boolean devConnectable = appendServerStatus(devLore, devPresence, playerPermission,
                    plugin.hasActiveVip(player.getUniqueId()), devLoadState);
                if (devConnectable) {
                    holder.targets.put(devSlot, devServer);
                }
            }
            devLore.add(Component.empty());
            devLore.add(sectionSeparator());
            devMeta.lore(devLore);
            applyVanillaHideFlags(devMeta);
            devItem.setItemMeta(devMeta);
            holder.inventory.setItem(devSlot, devItem);
        }
    }

    private static String admissionDeniedText(LobbyApiClient.Admission admission) {
        String reason = admission == null ? null : admission.denyReason();
        if ("vip_required".equalsIgnoreCase(reason)) {
            return "VIP限定のため接続できません（DONER / ASTRALDER）";
        }
        if ("unknown_channel".equalsIgnoreCase(reason)) {
            return "ネットワーク設定に未登録のため接続できません";
        }
        return "現在の役職では接続できません";
    }

    /**
     * サーバー状態をアイコンloreへ追加する。
     *
     * @param lore 更新対象lore
     * @param presence APIサーバー状態
     * @param permission 閲覧者のAPI権限
     * @param activeVip 選択中アカウントのVIPが有効か
     * @param loadState API取得状態
     * @return 現在接続操作を許可する場合true
     */
    private boolean appendServerStatus(
        List<Component> lore,
        LobbyApiClient.ServerPresence presence,
        int permission,
        boolean activeVip,
        StatusLoadState loadState
    ) {
        if (loadState == StatusLoadState.LOADING) {
            lore.add(detailLine("人数情報を取得しています...", NamedTextColor.GRAY));
            return false;
        }
        if (loadState == StatusLoadState.FAILED) {
            lore.add(detailLine("人数情報を利用できません", NamedTextColor.RED));
            return false;
        }
        if (presence == null || !presence.online()) {
            lore.add(detailLine("現在は接続できません", NamedTextColor.RED));
            return false;
        }

        int online = Math.max(0, presence.onlineCount());
        int baseCapacity = Math.max(0, presence.capacity());
        int extra = presence.extraFor(permission, activeVip);
        int limit = presence.limitFor(permission, activeVip);
        lore.add(detailLine("現在人数: " + online, NamedTextColor.WHITE));
        if (extra > 0) {
            lore.add(detailLine(
                "最大人数: " + limit + "（基本 " + baseCapacity + " +" + extra + "）",
                NamedTextColor.AQUA));
        } else {
            lore.add(detailLine("最大人数: " + limit, NamedTextColor.WHITE));
        }
        if (presence.fullFor(permission, activeVip)) {
            lore.add(detailLine("満員のため接続できません", NamedTextColor.RED));
            return false;
        }
        lore.add(detailLine("クリックして接続", NamedTextColor.GREEN));
        return true;
    }

    /**
     * サーバー選択アイコンの表示名をRPGアイテムと同じ記号付きの形式へ整えます。
     *
     * @param name 設定されたサーバー名
     * @return 装飾済みの表示名
     */
    private static Component createEntryDisplayName(String name) {
        return Component.text("◆ ", NamedTextColor.AQUA, TextDecoration.BOLD)
            .append(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
    }

    private static Component createSubEntryDisplayName(String name) {
        return Component.text("◇ ", NamedTextColor.GOLD)
            .decoration(TextDecoration.ITALIC, false)
            .append(Component.text(name, NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false));
    }

    /**
     * 設定説明とRPGアイテム風のセクション見出しを持つLoreを作成します。
     *
     * @param configuredLore 設定された説明行
     * @return 装飾済みのLore
     */
    private static List<Component> createEntryLore(List<String> configuredLore) {
        List<Component> lore = new ArrayList<>();
        lore.add(sectionSeparator());
        lore.add(Component.text("❖ サーバー情報", NamedTextColor.GOLD, TextDecoration.BOLD));
        configuredLore.forEach(line -> lore.add(descriptionLine(line)));
        if (!configuredLore.isEmpty()) lore.add(Component.empty());
        return lore;
    }

    /**
     * Loreのセクション区切りを作成します。
     *
     * @return 濃い灰色の区切り線
     */
    private static Component sectionSeparator() {
        return Component.text(LORE_SECTION_SEPARATOR, NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false);
    }

    /**
     * 設定された説明文をLoreの詳細行へ変換します。
     *
     * @param text 説明文
     * @return イタリック体の説明行
     */
    private static Component descriptionLine(String text) {
        return Component.text(" ▸ ", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false)
            .append(Component.text(text, NamedTextColor.GRAY, TextDecoration.ITALIC));
    }

    /**
     * 接続状態をLoreの詳細行へ変換します。
     *
     * @param text 状態文
     * @param color 状態に対応する色
     * @return 装飾なしの状態行
     */
    private static Component detailLine(String text, NamedTextColor color) {
        return Component.text(" ▸ ", NamedTextColor.DARK_GRAY)
            .decoration(TextDecoration.ITALIC, false)
            .append(Component.text(text, color).decoration(TextDecoration.ITALIC, false));
    }

    /**
     * 表示名とLoreを維持しながら、バニラ由来のアイテム情報を非表示にします。
     *
     * @param meta 表示対象アイテムのメタデータ
     */
    private static void applyVanillaHideFlags(ItemMeta meta) {
        meta.addItemFlags(VANILLA_HIDE_FLAGS);
    }

    /**
     * 現在のPaper APIが持つバニラ表示抑制用フラグを解決します。
     * 独自の表示名・Loreと全体ツールチップを消すフラグは除外します。
     *
     * @return 適用対象のItemFlag配列
     */
    private static ItemFlag[] resolveVanillaHideFlags() {
        return Arrays.stream(ItemFlag.values())
            .filter(flag -> flag.name().startsWith("HIDE_"))
            .filter(flag -> !ITEM_FLAG_EXCLUSIONS.contains(flag.name()))
            .toArray(ItemFlag[]::new);
    }

    /**
     * ゲーム参加画面のクリックを処理する。
     *
     * @param event インベントリクリックイベント
     * @return ゲーム参加画面内の操作だった場合true
     */
    boolean handleClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SelectorHolder holder)) return false;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return true;
        String target = holder.targets.get(event.getRawSlot());
        if (target != null && !target.isEmpty()) {
            player.closeInventory();
            BackendProtocol.sendConnect(plugin, player, target, plugin.permissionOf(player.getUniqueId()));
        }
        return true;
    }

    private static final class SelectorHolder implements InventoryHolder {
        private final Map<Integer, String> targets = new HashMap<>();
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private enum StatusLoadState {
        LOADING,
        AVAILABLE,
        FAILED
    }
}
