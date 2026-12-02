package io.github.maaasu.astralRecord.feature.item.view;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.Pair;
import io.github.maaasu.astralRecord.feature.dungeon.service.CartographHeldMap;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskHotbarIconService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.view.MenuInventoryHolder;
import io.github.maaasu.astralRecord.feature.menu.view.screen.EquipmentMenuScreenView;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.HeadTextureItemStackSupport;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.feature.skill.service.SkillIconCatalog;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillPermissionService;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.CustomModelDataComponentUtil;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentAssetSupport;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionEndEvent;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionEndReason;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionTransitionService;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ProtocolLib パケットアダプタ。
 * <p>
 * サーバ側 {@link Material#PAPER} の ItemStack に埋め込まれた icon 情報を読み取り、
 * クライアントへ送信するパケット内の Material を icon に差し替えます。
 * <p>
 * 対象パケット:
 * <ul>
 *   <li>{@code SET_SLOT} / {@code SET_PLAYER_INVENTORY} — 単一スロットの更新</li>
 *   <li>{@code SET_CURSOR_ITEM} — カーソルで保持しているアイテムの更新</li>
 *   <li>{@code WINDOW_ITEMS} — インベントリ全体の一括送信</li>
 *   <li>{@code ENTITY_EQUIPMENT} — 本人を含むエンティティの手持ち・装備更新</li>
 * </ul>
 * <p>
 * <b>性能上の考慮:</b>
 * <ul>
 *   <li>Material 名 → Material の変換結果を {@link ConcurrentHashMap} でキャッシュし、
 *       毎パケットでの {@link Material#matchMaterial} 呼び出しを回避します。</li>
 *   <li>AstralRecord アイテムでない ItemStack は PDC チェック 1 回で即スキップします。</li>
 *   <li>パケット内の ItemStack を直接 clone → 書き換えすることで、
 *       不要なオブジェクト生成を最小限にしています。</li>
 * </ul>
 */
public class ItemStackPacketAdapter {

    /** Material 名キャッシュ (大文字名 → Material) */
    private static final Map<String, Material> MATERIAL_CACHE = new ConcurrentHashMap<>();
    private static final long EQUIPMENT_OVERRIDE_TTL_MILLIS = 5_000L;
    private static final int PLAYER_INVENTORY_WINDOW_ID = 0;
    private static final int PLAYER_INVENTORY_DIRECT_WINDOW_ID = -2;
    private static final int PLAYER_INVENTORY_HOTBAR_START_SLOT = 36;
    private static final int PLAYER_INVENTORY_OFFHAND_SLOT = 45;
    private static final int DIRECT_INVENTORY_OFFHAND_SLOT = 40;

    private final Plugin plugin;
    private final PlayerSettingService playerSettingService;
    private final SkillActionRingService actionRingService;
    private final @Nullable SkillPermissionService skillPermissionService;
    private final ItemService itemService;
    private final InventoryService inventoryService;
    private final ResourcePackService resourcePacks;
    private final CartographHeldMap cartographHeldMap;
    private final Map<UUID, Set<String>> permittedSkillSnapshots = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> bedrockSnapshots = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> actionRingHoldEligibleSnapshots = new ConcurrentHashMap<>();
    private final EquipmentOverrideRegistry equipmentOverrideRegistry = new EquipmentOverrideRegistry();
    private final Map<UUID, Integer> selectedHotbarSlots = new ConcurrentHashMap<>();
    private final Set<UUID> twoHandedMainHandSnapshots = ConcurrentHashMap.newKeySet();
    private final Set<UUID> disabledOffhandInventorySnapshots = new HashSet<>();
    private boolean registered = false;

    /**
     * 受信者ごとのスキル使用可否表示を含めてアダプタを初期化します。
     *
     * @param plugin プラグインインスタンス
     * @param playerSettingService 受信者ごとの防具表示設定を参照するサービス
     * @param actionRingService 受信者のアクションリング表示状態を参照するサービス
     * @param skillPermissionService 受信者のスキル使用可否を判定するサービス
     * @param itemService 公開済みアイテムマスタを参照するサービス
     * @param inventoryService 実アイテムと装備マスタを照合するサービス
     * @param resourcePacks 受信者がツールチップと着用ヘルメットの専用表示を使えるか判定するサービス
     * @param cartographHeldMap 本人の登録済みカルトグラフの表示情報
     */
    public ItemStackPacketAdapter(
        @NotNull Plugin plugin,
        @NotNull PlayerSettingService playerSettingService,
        @NotNull SkillActionRingService actionRingService,
        @Nullable SkillPermissionService skillPermissionService,
        @NotNull ItemService itemService,
        @NotNull InventoryService inventoryService,
        @NotNull ResourcePackService resourcePacks,
        @NotNull CartographHeldMap cartographHeldMap
    ) {
        this.plugin = plugin;
        this.playerSettingService = playerSettingService;
        this.actionRingService = actionRingService;
        this.skillPermissionService = skillPermissionService;
        this.itemService = itemService;
        this.inventoryService = inventoryService;
        this.resourcePacks = resourcePacks;
        this.cartographHeldMap = cartographHeldMap;
    }

    /**
     * ProtocolLib にパケットリスナーを登録します。
     * 複数回呼び出しても二重登録されません。
     */
    public void register() {
        if (registered) {
            return;
        }

        ProtocolManager manager = ProtocolLibrary.getProtocolManager();

        manager.addPacketListener(new PacketAdapter(plugin, ListenerPriority.HIGHEST, PacketType.Play.Client.HELD_ITEM_SLOT) {
            @Override
            public void onPacketReceiving(PacketEvent event) {
                Player player = event.getPlayer();
                if (!event.isCancelled() && actionRingService.queueBedrockHotbarSlot(player, event.getPacket())) {
                    event.setCancelled(true);
                }
            }
        });

        manager.addPacketListener(new PacketAdapter(
                plugin,
                ListenerPriority.NORMAL,
                PacketType.Play.Server.SET_SLOT,
                PacketType.Play.Server.SET_PLAYER_INVENTORY,
                PacketType.Play.Server.SET_CURSOR_ITEM,
                PacketType.Play.Server.WINDOW_ITEMS,
                PacketType.Play.Server.ENTITY_EQUIPMENT
        ) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.isCancelled()) {
                    return;
                }

                PacketContainer packet = event.getPacket();
                PacketType type = packet.getType();
                Player viewer = event.getPlayer();
                boolean bedrockViewer = bedrockSnapshots.getOrDefault(viewer.getUniqueId(), false);
                Set<String> permittedSkillIds = permittedSkillSnapshots.getOrDefault(
                    viewer.getUniqueId(),
                    Set.of()
                );
                if (type == PacketType.Play.Server.ENTITY_EQUIPMENT
                    && equipmentOverrideRegistry.consume(packet, viewer.getUniqueId(), System.currentTimeMillis())) {
                    return;
                }
                ArmorPresentation armor = armorPresentation(viewer.getUniqueId(), bedrockViewer);
                boolean randomStatusRangeDisplayEnabled = playerSettingService.isRandomStatusRangeDisplayEnabled(
                    viewer.getUniqueId()
                );
                boolean actionRingHoldSelectEnabled = !bedrockViewer
                    && playerSettingService.isActionRingHoldSelectEnabled(viewer.getUniqueId())
                    && actionRingHoldEligibleSnapshots.getOrDefault(viewer.getUniqueId(), false);
                boolean actionRingOpen = !bedrockViewer && actionRingService.isOpen(viewer);
                int selectedHotbarSlot = actionRingOpen
                    ? actionRingService.getSelectedHotbarSlot(viewer)
                    : selectedHotbarSlots.getOrDefault(viewer.getUniqueId(), -1);

                ItemTooltipPresentation tooltip = tooltipPresentation(viewer.getUniqueId());
                List<ItemStack> skillHotbar = actionRingService.bedrockHotbarProjection(viewer.getUniqueId());
                CartographHeldMap.Projection cartograph = cartographHeldMap.projection(viewer.getUniqueId());
                if (type == PacketType.Play.Server.SET_SLOT
                    || type == PacketType.Play.Server.SET_PLAYER_INVENTORY
                    || type == PacketType.Play.Server.SET_CURSOR_ITEM) {
                    int hotbarSlot = -1;
                    if (type == PacketType.Play.Server.SET_SLOT) {
                        int slot = containerSlotForSetSlot(packet);
                        if ((slot == PLAYER_INVENTORY_OFFHAND_SLOT || slot == DIRECT_INVENTORY_OFFHAND_SLOT
                            || slot == EquipmentMenuScreenView.EQUIPMENT_OFF_HAND_SLOT)
                            && slot == disabledOffhandSlot(viewer, packet)
                            && replaceWithDisabledOffhand(packet)) {
                            return;
                        }
                        hotbarSlot = hotbarSlotForSetSlot(packet, slot);
                    } else if (type == PacketType.Play.Server.SET_PLAYER_INVENTORY) {
                        Integer slot = packet.getIntegers().readSafely(0);
                        if (!bedrockViewer && slot != null && slot == DIRECT_INVENTORY_OFFHAND_SLOT
                            && hasTwoHandedMainHand(viewer) && replaceWithDisabledOffhand(packet)) {
                            return;
                        }
                        hotbarSlot = slot == null ? -1 : slot;
                    }
                    if (hotbarSlot >= 0 && hotbarSlot < skillHotbar.size()) {
                        ItemStack projected = skillHotbar.get(hotbarSlot);
                        packet.getItemModifier().writeSafely(0, skillHotbarItem(
                            projected, hotbarSlot, skillHotbar.size(), armor, permittedSkillIds,
                            randomStatusRangeDisplayEnabled, tooltip
                        ));
                        return;
                    }
                    handleSetSlot(
                        packet,
                        armor,
                        shouldVirtualizeHotbarWeapon(
                            actionRingHoldSelectEnabled,
                            hotbarSlot,
                            selectedHotbarSlot
                        ),
                        permittedSkillIds,
                        bedrockViewer,
                        randomStatusRangeDisplayEnabled,
                        tooltip,
                        cartograph,
                        hotbarSlot
                    );
                } else if (type == PacketType.Play.Server.WINDOW_ITEMS) {
                    handleWindowItems(
                        packet,
                        disabledOffhandSlot(viewer, packet),
                        armor,
                        actionRingHoldSelectEnabled,
                        selectedHotbarSlot,
                        permittedSkillIds,
                        bedrockViewer,
                        randomStatusRangeDisplayEnabled,
                        tooltip,
                        cartograph,
                        skillHotbar
                    );
                } else if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
                    handleEntityEquipment(
                        event,
                        armor,
                        actionRingHoldSelectEnabled,
                        selectedHotbarSlot,
                        permittedSkillIds,
                        bedrockViewer,
                        randomStatusRangeDisplayEnabled
                    );
                }
            }
        });
        plugin.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
            public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
                selectedHotbarSlots.put(
                    event.getPlayer().getUniqueId(),
                    event.getPlayer().getInventory().getHeldItemSlot()
                );
            }

            /**
             * オフハンド更新を含まないコンテナを閉じた場合は、本人の補助装備表示を再同期します。
             *
             * @param event Bukkit のコンテナクローズイベント
             */
            @EventHandler(priority = EventPriority.MONITOR)
            public void onInventoryClose(@NotNull InventoryCloseEvent event) {
                if (!(event.getPlayer() instanceof Player player)
                    || !inventoryService.isOffhandEquipment(player.getInventory().getItemInOffHand())) {
                    return;
                }
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline() && isPlayerInventoryOnlyOpen(player)) {
                        player.updateInventory();
                    }
                });
            }

            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
            public void onPlayerItemHeld(@NotNull PlayerItemHeldEvent event) {
                if (event.isCancelled()) {
                    return;
                }
                Player player = event.getPlayer();
                UUID playerId = player.getUniqueId();
                int slot = event.getNewSlot();
                selectedHotbarSlots.put(playerId, slot);
                if (!isBedrockViewerOnMainThread(player) && playerSettingService.isActionRingHoldSelectEnabled(playerId)) {
                    player.updateInventory();
                }
            }

            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
            public void onGuiSessionEnd(@NotNull GuiSessionEndEvent event) {
                if (event.getReason() != GuiSessionEndReason.MANUAL_CLOSE) {
                    return;
                }
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player player = event.getPlayer();
                    if (player.isOnline()
                        && !isBedrockViewerOnMainThread(player)
                        && playerSettingService.isActionRingHoldSelectEnabled(player.getUniqueId())
                        && isPlayerInventoryOnlyOpen(player)) {
                        player.updateInventory();
                    }
                });
            }

            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
            public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
                selectedHotbarSlots.remove(event.getPlayer().getUniqueId());
                permittedSkillSnapshots.remove(event.getPlayer().getUniqueId());
                bedrockSnapshots.remove(event.getPlayer().getUniqueId());
                actionRingHoldEligibleSnapshots.remove(event.getPlayer().getUniqueId());
                twoHandedMainHandSnapshots.remove(event.getPlayer().getUniqueId());
                disabledOffhandInventorySnapshots.remove(event.getPlayer().getUniqueId());
                equipmentOverrideRegistry.discardViewer(event.getPlayer().getUniqueId());
            }
        }, plugin);

        resourcePacks.onWornHelmetModelsChanged(this::refreshEquipmentView);
        plugin.getServer().getScheduler().runTaskTimer(
            plugin,
            this::refreshDisplaySnapshots,
            1L,
            1L
        );

        registered = true;
        Logger.log(LogId.I_5210);
    }

    /**
     * パケット表示に必要な使用許可、Bedrock 判定、Java 版のアクションリング長押し適格性を
     * メインスレッドで受信者別にスナップショット化します。パケット送信側ではこの不変値だけを参照し、
     * プレイヤー本体やスキルツリーへアクセスしません。
     */
    private void refreshDisplaySnapshots() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null) {
                permittedSkillSnapshots.remove(player.getUniqueId());
                bedrockSnapshots.remove(player.getUniqueId());
                actionRingHoldEligibleSnapshots.remove(player.getUniqueId());
                twoHandedMainHandSnapshots.remove(player.getUniqueId());
                disabledOffhandInventorySnapshots.remove(player.getUniqueId());
                continue;
            }
            boolean nextBedrock = astPlayer.isBedrock();
            Boolean previousBedrock = bedrockSnapshots.put(player.getUniqueId(), nextBedrock);
            boolean displaySnapshotChanged = (previousBedrock == null && nextBedrock)
                || (previousBedrock != null && previousBedrock != nextBedrock);
            boolean permittedSkillSnapshotChanged = false;
            boolean nextActionRingHoldEligible = !nextBedrock && actionRingService.hasMultipleConfiguredActions(astPlayer);
            Boolean previousActionRingHoldEligible = actionRingHoldEligibleSnapshots.put(
                player.getUniqueId(),
                nextActionRingHoldEligible
            );
            boolean actionRingHoldEligibilityChanged = previousActionRingHoldEligible == null
                || previousActionRingHoldEligible != nextActionRingHoldEligible;
            if (skillPermissionService != null) {
                Set<String> nextPermittedSkillIds = Set.copyOf(skillPermissionService.permittedSkillIds(astPlayer));
                Set<String> previousPermittedSkillIds = permittedSkillSnapshots.put(
                    player.getUniqueId(),
                    nextPermittedSkillIds
                );
                permittedSkillSnapshotChanged = previousPermittedSkillIds == null
                    || !previousPermittedSkillIds.equals(nextPermittedSkillIds);
            }
            boolean offhandDisplayChanged = refreshOffhandDisplaySnapshot(player, astPlayer);
            if (displaySnapshotChanged) {
                refreshEquipmentView(player, true);
            } else if (permittedSkillSnapshotChanged || actionRingHoldEligibilityChanged || offhandDisplayChanged) {
                player.updateInventory();
            }
        }
    }

    /**
     * 持ち替え後のオフハンド表示を次の tick で再同期します。
     * プレイヤーインベントリ以外を表示中は、閉じた直後に本人のインベントリを再送します。
     * 統合版では表示中の論理ページを使って装備画面を判定します。
     *
     * @param player 表示対象プレイヤー
     * @param astPlayer ロード済みのプレイヤー状態
     * @return 現在開いている画面の再送が必要な場合は true
     */
    private boolean refreshOffhandDisplaySnapshot(@NotNull Player player, @NotNull AstPlayer astPlayer) {
        UUID playerId = player.getUniqueId();
        boolean twoHanded = inventoryService.hasTwoHandedMainHand(astPlayer);
        boolean mainHandChanged = twoHanded
            ? twoHandedMainHandSnapshots.add(playerId) : twoHandedMainHandSnapshots.remove(playerId);
        if (!twoHanded && !mainHandChanged && !disabledOffhandInventorySnapshots.contains(playerId)) {
            return false;
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        boolean hasOffhandEquipment = inventoryService.isOffhandEquipment(offhand);
        if (isPlayerInventoryOnlyOpen(player)) {
            return twoHanded && hasOffhandEquipment ? disabledOffhandInventorySnapshots.add(playerId)
                : disabledOffhandInventorySnapshots.remove(playerId);
        }
        if (mainHandChanged && hasOffhandEquipment) {
            sendEquipmentOverride(player, player, List.of(new EquipmentUpdate(EquipmentSlot.OFF_HAND, offhand)));
        }
        if (!mainHandChanged) {
            return false;
        }
        Inventory top = player.getOpenInventory().getTopInventory();
        return BedrockMenuInventory.holder(top, false) instanceof MenuInventoryHolder holder
            && holder.screen() == MenuScreen.EQUIPMENT_GUI && !holder.equipmentReadOnly()
            && inventoryService.isOffhandEquipment(top.getItem(EquipmentMenuScreenView.EQUIPMENT_OFF_HAND_SLOT));
    }

    /** パケットが非同期の場合は、メインスレッドで収集した両手武器の状態を参照します。 */
    private boolean hasTwoHandedMainHand(@NotNull Player viewer) {
        return Bukkit.isPrimaryThread()
            ? inventoryService.hasTwoHandedMainHand(AstPlayerCache.get(viewer))
            : twoHandedMainHandSnapshots.contains(viewer.getUniqueId());
    }

    /**
     * 通常のプレイヤーインベントリまたは表示中の論理装備ページで、オフハンドの無効表示位置を返します。
     * @param viewer パケットを受信するプレイヤー
     * @param packet 判定対象のパケット
     * @return パケット上のスロット位置。対象外の場合は -1
     */
    private int disabledOffhandSlot(@NotNull Player viewer, @NotNull PacketContainer packet) {
        Integer windowId = packet.getIntegers().readSafely(0);
        if (windowId == null) {
            return -1;
        }
        if (windowId == PLAYER_INVENTORY_WINDOW_ID || windowId == PLAYER_INVENTORY_DIRECT_WINDOW_ID) {
            if (!hasTwoHandedMainHand(viewer)) {
                return -1;
            }
            return windowId == PLAYER_INVENTORY_WINDOW_ID ? PLAYER_INVENTORY_OFFHAND_SLOT : DIRECT_INVENTORY_OFFHAND_SLOT;
        }
        if (windowId <= 0 || !Bukkit.isPrimaryThread()) {
            return -1;
        }
        Inventory top = viewer.getOpenInventory().getTopInventory();
        if (!(BedrockMenuInventory.holder(top, false) instanceof MenuInventoryHolder holder) || holder.screen() != MenuScreen.EQUIPMENT_GUI) {
            return -1;
        }
        boolean twoHanded = holder.equipmentReadOnly()
            ? inventoryService.isTwoHandedWeapon(top.getItem(EquipmentMenuScreenView.EQUIPMENT_MAIN_HAND_SLOT))
            : hasTwoHandedMainHand(viewer);
        return twoHanded ? EquipmentMenuScreenView.EQUIPMENT_OFF_HAND_SLOT : -1;
    }

    /** 補助装備の単一スロットパケットを表示用バリアに差し替えます。 */
    private boolean replaceWithDisabledOffhand(@NotNull PacketContainer packet) {
        if (!inventoryService.isOffhandEquipment(packet.getItemModifier().readSafely(0))) {
            return false;
        }
        packet.getItemModifier().writeSafely(0, createDisabledOffhandIcon());
        return true;
    }

    /** 実アイテムの識別情報やアイコンモデルを持たない、送信専用のバリアを作成します。 */
    private @NotNull ItemStack createDisabledOffhandIcon() {
        ItemStack icon = new ItemStack(Material.BARRIER);
        icon.editMeta(meta -> meta.displayName(
            PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_5274.getId())
                .decoration(TextDecoration.ITALIC, false)
        ));
        return icon;
    }

    /**
     * 現在のアイテムマスターを優先してクライアントへ送るモデル番号を決めます。
     *
     * @param itemId ItemStack が持つアイテム ID
     * @param embedded ItemStack に保存されているモデル番号
     * @return 表示に使うモデル番号。モデル指定がなければ null
     */
    private @Nullable Integer resolveCustomModelData(@Nullable String itemId, @Nullable Integer embedded) {
        String modelItemId = ItemService.LEGACY_ASTRALD_CURRENCY_ITEM_ID.equals(itemId)
            ? ItemService.ASTRALD_CURRENCY_ITEM_ID : itemId;
        var master = modelItemId == null ? null : itemService.findLoadedById(modelItemId);
        return master == null ? embedded : master.getCustomModelData();
    }

    // region --- パケットハンドラ ---

    /**
     * 受信者の防具表示設定と、適用済み Java パックの着用モデルを取得します。
     *
     * @param viewer 受信者の UUID
     * @param bedrockViewer 受信者が統合版の場合は true
     * @return 送信コピーに使用する表示設定
     */
    private ArmorPresentation armorPresentation(UUID viewer, boolean bedrockViewer) {
        boolean enabled = playerSettingService.isArmorDisplayEnabled(viewer);
        return new ArmorPresentation(enabled, enabled && !bedrockViewer ? resourcePacks.wornHelmetModels(viewer) : Set.of());
    }

    private record ArmorPresentation(boolean enabled, Set<Integer> wornHelmetModels) {
    }

    /** 受信者の接続で利用可能なツールチップ装飾を返します。 */
    private @Nullable ItemTooltipPresentation tooltipPresentation(UUID viewer) {
        if (resourcePacks.hasJavaItemTooltips(viewer)) {
            return resourcePacks.hasJavaSkillTooltips(viewer)
                ? ItemTooltipPresentation.JAVA_SKILL : ItemTooltipPresentation.JAVA;
        }
        if (resourcePacks.hasBedrockSkillTooltips(viewer)) {
            return ItemTooltipPresentation.BEDROCK_SKILL;
        }
        return resourcePacks.hasBedrockItemTooltips(viewer) ? ItemTooltipPresentation.BEDROCK : null;
    }

    /**
     * 単一スロットまたはカーソルの ItemStack を書き換えます。
     *
     * @param packet 書き換え対象パケット
     * @param armor 受信者の防具表示設定と着用モデル一覧
     * @param virtualTrident 選択中の主武器を長押し入力用トライデントとして表示する場合は {@code true}
     * @param permittedSkillIds 受信者が現在使用可能なスキル ID
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     * @param randomStatusRangeDisplayEnabled ランダムステータス範囲行を表示する場合は {@code true}
     * @param tooltip 受信者の装飾方式。パックが使えない場合は null
     * @param cartograph 選択中カルトグラフの送信情報
     * @param hotbarSlot 対象スロット。ホットバー外は負値
     */
    private void handleSetSlot(
        @NotNull PacketContainer packet,
        ArmorPresentation armor,
        boolean virtualTrident,
        @Nullable Set<String> permittedSkillIds,
        boolean bedrockViewer,
        boolean randomStatusRangeDisplayEnabled,
        @Nullable ItemTooltipPresentation tooltip,
        @Nullable CartographHeldMap.Projection cartograph,
        int hotbarSlot
    ) {
        var original = packet.getItemModifier().readSafely(0);
        if (original == null || original.getType() == Material.AIR) {
            return;
        }

        var replaced = replaceIcon(original, armor, virtualTrident, permittedSkillIds, bedrockViewer,
            randomStatusRangeDisplayEnabled, tooltip);
        replaced = applyCartograph(cartograph, hotbarSlot, original, replaced);
        if (replaced != null) {
            packet.getItemModifier().writeSafely(0, replaced);
        }
    }

    /**
     * WINDOW_ITEMS パケット内の ItemStack リストを書き換えます。
     *
     * @param packet 書き換え対象パケット
     * @param disabledOffhandSlot 無効表示対象のオフハンド枠。対象外は負値
     * @param armor 受信者の防具表示設定と着用モデル一覧
     * @param actionRingHoldSelectEnabled 長押し選択設定が有効な場合は {@code true}
     * @param selectedHotbarSlot 選択中 hotbar slot（0-8）、不明な場合は負値
     * @param permittedSkillIds 受信者が現在使用可能なスキル ID
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     * @param randomStatusRangeDisplayEnabled ランダムステータス範囲行を表示する場合は {@code true}
     * @param tooltip 受信者の装飾方式。パックが使えない場合は null
     * @param cartograph 選択中カルトグラフの送信情報
     * @param skillHotbar 本人に送る統合版スキルホットバー。選択外では空リスト
     */
    private void handleWindowItems(
        @NotNull PacketContainer packet,
        int disabledOffhandSlot,
        ArmorPresentation armor,
        boolean actionRingHoldSelectEnabled,
        int selectedHotbarSlot,
        @Nullable Set<String> permittedSkillIds,
        boolean bedrockViewer,
        boolean randomStatusRangeDisplayEnabled,
        @Nullable ItemTooltipPresentation tooltip,
        @Nullable CartographHeldMap.Projection cartograph,
        List<ItemStack> skillHotbar
    ) {
        // カーソルで保持しているスタックにも、受信者の表示設定を適用します。
        handleSetSlot(packet, armor, false, permittedSkillIds, bedrockViewer,
            randomStatusRangeDisplayEnabled, tooltip, null, -1);
        var items = packet.getItemListModifier().readSafely(0);
        if (items == null || items.isEmpty()) {
            return;
        }

        var modified = false;
        for (int i = 0; i < items.size(); i++) {
            int hotbarSlot = playerInventoryHotbarSlot(packet, i);
            if (hotbarSlot >= 0 && hotbarSlot < skillHotbar.size()) {
                items.set(i, skillHotbarItem(skillHotbar.get(hotbarSlot), hotbarSlot, skillHotbar.size(),
                    armor, permittedSkillIds, randomStatusRangeDisplayEnabled, tooltip));
                modified = true;
                continue;
            }
            var original = items.get(i);
            if (i == disabledOffhandSlot && inventoryService.isOffhandEquipment(original)) {
                items.set(i, createDisabledOffhandIcon());
                modified = true;
                continue;
            }
            if (original == null || original.getType() == Material.AIR) {
                continue;
            }

            boolean virtualTrident = shouldVirtualizeHotbarWeapon(
                actionRingHoldSelectEnabled,
                hotbarSlot,
                selectedHotbarSlot
            );
            var replaced = replaceIcon(original, armor, virtualTrident, permittedSkillIds, bedrockViewer,
                randomStatusRangeDisplayEnabled, tooltip);
            replaced = applyCartograph(cartograph, hotbarSlot, original, replaced);
            if (replaced != null) {
                items.set(i, replaced);
                modified = true;
            }
        }

        if (modified) {
            packet.getItemListModifier().writeSafely(0, items);
        }
    }

    private ItemStack skillHotbarItem(
        ItemStack projected,
        int slot,
        int slotCount,
        ArmorPresentation armor,
        @Nullable Set<String> permittedSkillIds,
        boolean randomStatusRangeDisplayEnabled,
        @Nullable ItemTooltipPresentation tooltip
    ) {
        // 9番の武器は通常の統合版向けアイコン処理を通します。
        if (slot == slotCount - 1) {
            ItemStack rendered = replaceIcon(projected, armor, false, permittedSkillIds, true,
                randomStatusRangeDisplayEnabled, tooltip);
            if (rendered != null) {
                return rendered;
            }
        }
        ItemStack copy = projected.clone();
        String skillId = tooltip == null ? null : SkillLore.styleId(projected.getPersistentDataContainer());
        if (skillId != null) {
            tooltip.applySkill(copy, skillId, false, null);
        }
        return copy;
    }

    private static @Nullable ItemStack applyCartograph(
        @Nullable CartographHeldMap.Projection projection,
        int hotbarSlot,
        @NotNull ItemStack original,
        @Nullable ItemStack replaced
    ) {
        if (projection == null) {
            return replaced;
        }
        ItemStack map = projection.apply(hotbarSlot, replaced == null ? original : replaced);
        return map == null ? replaced : map;
    }

    /**
     * ENTITY_EQUIPMENT パケットを中止し、Paper API が符号化する受信者専用の装備更新へ置き換えます。
     * 本人のメインハンドだけは、選択中 hotbar slot の仮想トライデント表示も再適用します。
     *
     * @param event 中止対象のパケットイベント
     * @param armor 受信者の防具表示設定と着用モデル一覧
     * @param actionRingHoldSelectEnabled 長押し選択設定が有効な場合は {@code true}
     * @param selectedHotbarSlot 受信者が選択中の hotbar slot
     * @param permittedSkillIds 受信者が現在使用可能なスキル ID
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     * @param randomStatusRangeDisplayEnabled ランダムステータス範囲行を表示する場合は {@code true}
     */
    private void handleEntityEquipment(
        @NotNull PacketEvent event,
        ArmorPresentation armor,
        boolean actionRingHoldSelectEnabled,
        int selectedHotbarSlot,
        @Nullable Set<String> permittedSkillIds,
        boolean bedrockViewer,
        boolean randomStatusRangeDisplayEnabled
    ) {
        PacketContainer packet = event.getPacket();
        List<Pair<EnumWrappers.ItemSlot, ItemStack>> equipment = packet.getSlotStackPairLists().readSafely(0);
        if (equipment == null || equipment.isEmpty()) {
            return;
        }

        Integer entityId = packet.getIntegers().readSafely(0);
        if (entityId == null) {
            return;
        }

        Player viewer = event.getPlayer();
        boolean virtualizeSelectedMainHand = shouldVirtualizeSelectedMainHand(
            actionRingHoldSelectEnabled,
            selectedHotbarSlot,
            entityId == viewer.getEntityId()
        );
        List<EquipmentUpdate> updates = new java.util.ArrayList<>(equipment.size());
        boolean requiresOverride = false;
        for (Pair<EnumWrappers.ItemSlot, ItemStack> pair : equipment) {
            ItemStack original = pair.getSecond();
            boolean virtualTrident = virtualizeSelectedMainHand
                && pair.getFirst() == EnumWrappers.ItemSlot.MAINHAND;
            if (entityId == viewer.getEntityId() && pair.getFirst() == EnumWrappers.ItemSlot.OFFHAND
                && hasTwoHandedMainHand(viewer) && inventoryService.isOffhandEquipment(original)) {
                requiresOverride = true;
            } else if (original != null && original.getType() != Material.AIR
                && replaceIcon(original, armor, virtualTrident, permittedSkillIds, bedrockViewer,
                    randomStatusRangeDisplayEnabled, null) != null) {
                requiresOverride = true;
            }
            updates.add(new EquipmentUpdate(
                toBukkitEquipmentSlot(pair.getFirst()),
                original == null ? new ItemStack(Material.AIR) : original.clone()
            ));
        }

        if (!requiresOverride) {
            return;
        }

        PacketContainer originalPacket = packet.deepClone();
        event.setCancelled(true);
        plugin.getServer().getScheduler().runTask(
            plugin,
            () -> sendEquipmentOverride(
                viewer,
                entityId,
                updates,
                originalPacket,
                virtualizeSelectedMainHand,
                bedrockViewer
            )
        );
    }

    // endregion

    // region --- Material 差し替えロジック ---

    /**
     * 受信者の設定とパックに従って、アイコン・防具・ツールチップを送信コピーへ反映します。
     *
     * @param original サーバー側 ItemStack。変更しません
     * @param armor 受信者の防具表示設定と着用モデル一覧
     * @param virtualTrident 長押し入力用トライデントとして表示する場合は {@code true}
     * @param permittedSkillIds 受信者が使用可能なスキル ID
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     * @param randomStatusRangeDisplayEnabled ランダムステータス範囲行を表示する場合は {@code true}
     * @param tooltip 受信者の装飾方式。パックが使えない場合は null
     * @return 変換済みコピー。変換不要の場合は {@code null}
     */
    private ItemStack replaceIcon(
        @NotNull ItemStack original,
        ArmorPresentation armor,
        boolean virtualTrident,
        @Nullable Set<String> permittedSkillIds,
        boolean bedrockViewer,
        boolean randomStatusRangeDisplayEnabled,
        @Nullable ItemTooltipPresentation tooltip
    ) {
        var iconName = ItemStackFactory.getIconName(original);
        var iconTexture = ItemStackFactory.getIconTexture(original);
        var itemData = original.getPersistentDataContainer();
        var itemId = ItemStackFactory.getAstralItemId(itemData);
        var embeddedModelData = ItemStackFactory.getCustomModelData(original);
        var diskModelData = CastDiskHotbarIconService.displayModelData(original);
        var customModelData = diskModelData == null ? resolveCustomModelData(itemId, embeddedModelData) : diskModelData;
        boolean clearCustomModelData = embeddedModelData != null && customModelData == null;
        var itemMaster = itemId == null ? null : itemService.findLoadedById(itemId);
        var embeddedEquipmentAsset = ItemStackFactory.getEquipmentAsset(original);
        var equipmentAsset = itemMaster == null ? embeddedEquipmentAsset
            : itemMaster.getAppearance() == null ? null : itemMaster.getAppearance().getEquipmentAsset();
        boolean clearEquipmentAsset = embeddedEquipmentAsset != null && equipmentAsset == null;
        var appearanceColor = ItemStackFactory.getAppearanceColor(original);
        var potionType = ItemStackFactory.getPotionType(original);
        boolean hookshotLoaded = ItemStackFactory.isHookshotLoaded(original);
        boolean virtualWeapon = !bedrockViewer && virtualTrident && ItemStackFactory.isWeapon(original);

        String skillTooltipId = tooltip == null ? null : SkillLore.styleId(itemData);
        boolean decorateTooltip = tooltip != null && (itemId != null || skillTooltipId != null);
        List<Component> referenceLore = null;
        var lore = original.getData(DataComponentTypes.LORE);
        if (lore != null) {
            List<Component> lines = lore.lines();
            List<Component> rendered = ItemLoreReference.render(lines, itemService::findLoadedById, !bedrockViewer, tooltip != null);
            if (rendered != lines) referenceLore = rendered;
        }
        if (referenceLore == null && !decorateTooltip && !virtualWeapon
            && iconName == null
            && iconTexture == null
            && customModelData == null
            && !clearCustomModelData
            && equipmentAsset == null
            && !clearEquipmentAsset
            && appearanceColor == null
            && potionType == null) {
            if (randomStatusRangeDisplayEnabled || itemId == null) {
                return null;
            }
            ItemStack loreCopy = original.clone();
            return ItemStackFactory.hideRandomStatusRangeLore(loreCopy) ? loreCopy : null;
        }

        ItemStack replaced = original.clone();
        boolean modified = false;

        if (virtualWeapon) {
            replaced = original.withType(Material.TRIDENT);
            modified = true;
        } else if (diskModelData != null) {
            replaced = original.withType(SkillIconCatalog.ITEM_MATERIAL);
            modified = true;
        } else if (iconName != null) {
            var iconMaterial = resolveMaterial(iconName);
            var displayIconMaterial = bedrockViewer && iconMaterial == Material.POTION
                ? Material.PAPER
                : iconMaterial;
            if (displayIconMaterial != null && displayIconMaterial != original.getType()) {
                replaced = ItemStackFactory.applyDisplayIcon(original, displayIconMaterial);
                modified = true;
            }
        }
        if (replaced.getType() == Material.PLAYER_HEAD) {
            modified |= HeadTextureItemStackSupport.apply(replaced, iconTexture);
        }

        modified |= applyHookshotChargedIcon(replaced, hookshotLoaded);
        modified |= ItemStackFactory.hideBundleContentsTooltip(replaced);
        if (referenceLore != null) {
            var meta = replaced.getItemMeta();
            meta.lore(referenceLore);
            replaced.setItemMeta(meta);
            modified = true;
        }
        if (decorateTooltip) {
            modified |= skillTooltipId == null
                ? tooltip.apply(replaced, itemMaster)
                : tooltip.applySkill(replaced, skillTooltipId, itemId != null, itemMaster);
        }
        if (!randomStatusRangeDisplayEnabled) {
            modified |= ItemStackFactory.hideRandomStatusRangeLore(replaced);
        }

        if (customModelData != null || clearCustomModelData) {
            var meta = replaced.getItemMeta();
            if (meta != null && CustomModelDataComponentUtil.updateModelId(meta, customModelData)) {
                replaced.setItemMeta(meta);
                modified = true;
            }
        }

        if (ItemStackFactory.applyAppearance(replaced)) {
            modified = true;
        }
        boolean useWornHelmetModel = customModelData != null && armor.wornHelmetModels().contains(customModelData);
        modified |= EquipmentAssetSupport.apply(replaced, equipmentAsset, useWornHelmetModel);
        if (bedrockViewer && customModelData != null && EquipmentAssetSupport.isNativeBodyArmor(replaced)) {
            var meta = replaced.getItemMeta();
            if (meta != null && CustomModelDataComponentUtil.updateArmorHiddenFlag(meta, !armor.enabled())) {
                replaced.setItemMeta(meta);
                modified = true;
            }
        }
        if (ItemStackFactory.applyDurabilityVisual(replaced)) {
            modified = true;
        }
        if (!armor.enabled() && replaced.hasData(DataComponentTypes.EQUIPPABLE)) {
            if (replaced == original) {
                replaced = original.clone();
            }
            modified |= removeEquippableComponent(replaced);
        }

        return modified ? replaced : null;
    }

    /**
     * 装填済みフックショットの送信コピーへ、バニラのチャージ済みクロスボウ状態を適用します。
     *
     * @param item 送信コピー
     * @param hookshotLoaded 元 ItemStack が装填済みフックショット表示を持つ場合は true
     * @return ItemMeta を変更した場合は true
     */
    static boolean applyHookshotChargedIcon(@NotNull ItemStack item, boolean hookshotLoaded) {
        if (!hookshotLoaded || item.getType() != Material.CROSSBOW) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof CrossbowMeta crossbowMeta) || crossbowMeta.hasChargedProjectiles()) {
            return false;
        }
        crossbowMeta.setChargedProjectiles(List.of(new ItemStack(Material.ARROW)));
        item.setItemMeta(crossbowMeta);
        return true;
    }

    /** SET_SLOT の形式差を吸収してコンテナ内のスロット番号を返します。 */
    private int containerSlotForSetSlot(@NotNull PacketContainer packet) {
        Integer slot = packet.getIntegers().readSafely(2);
        if (slot == null) {
            Short shortSlot = packet.getShorts().readSafely(0);
            slot = shortSlot == null ? null : Short.toUnsignedInt(shortSlot);
        }
        return slot == null ? -1 : slot;
    }

    /** プレイヤーインベントリの単一スロット更新をホットバーの位置へ変換します。 */
    private int hotbarSlotForSetSlot(@NotNull PacketContainer packet, int slot) {
        Integer windowId = packet.getIntegers().readSafely(0);
        if (windowId == null || slot < 0) {
            return -1;
        }
        if (windowId == PLAYER_INVENTORY_WINDOW_ID) {
            return playerInventoryHotbarSlot(slot);
        }
        return windowId == PLAYER_INVENTORY_DIRECT_WINDOW_ID && slot >= 0 && slot < 9 ? slot : -1;
    }

    /**
     * player inventory window 内の hotbar item index を hotbar slot へ変換します。
     *
     * @param packet WINDOW_ITEMS パケット
     * @param itemIndex パケット内の item index
     * @return hotbar slot（0-8）、対象外の場合は負値
     */
    private int playerInventoryHotbarSlot(@NotNull PacketContainer packet, int itemIndex) {
        Integer windowId = packet.getIntegers().readSafely(0);
        return windowId != null && windowId == PLAYER_INVENTORY_WINDOW_ID
            ? playerInventoryHotbarSlot(itemIndex)
            : -1;
    }

    private static int playerInventoryHotbarSlot(int inventorySlot) {
        return inventorySlot >= PLAYER_INVENTORY_HOTBAR_START_SLOT
            && inventorySlot < PLAYER_INVENTORY_HOTBAR_START_SLOT + 9
            ? inventorySlot - PLAYER_INVENTORY_HOTBAR_START_SLOT
            : -1;
    }

    /**
     * 長押し選択用の仮想トライデントを表示する条件を判定します。
     *
     * @param actionRingHoldSelectEnabled 長押し選択設定が有効か
     * @param hotbarSlot 判定対象 hotbar slot
     * @param selectedHotbarSlot プレイヤーが選択中の hotbar slot
     * @return 選択中の武器を仮想トライデント化する場合は {@code true}
     */
    static boolean shouldVirtualizeHotbarWeapon(
        boolean actionRingHoldSelectEnabled,
        int hotbarSlot,
        int selectedHotbarSlot
    ) {
        return actionRingHoldSelectEnabled
            && hotbarSlot >= 0
            && hotbarSlot < 9
            && hotbarSlot == selectedHotbarSlot;
    }

    /**
     * 本人の ENTITY_EQUIPMENT メインハンドを仮想トライデント表示にする条件を判定します。
     *
     * @param actionRingHoldSelectEnabled 長押し選択設定が有効か
     * @param selectedHotbarSlot 受信者が選択中の hotbar slot
     * @param viewerEntityPacket 本人のエンティティ向けパケットか
     * @return 本人のメインハンドを仮想トライデント化する場合は {@code true}
     */
    static boolean shouldVirtualizeSelectedMainHand(
        boolean actionRingHoldSelectEnabled,
        int selectedHotbarSlot,
        boolean viewerEntityPacket
    ) {
        return actionRingHoldSelectEnabled
            && viewerEntityPacket
            && selectedHotbarSlot >= 0
            && selectedHotbarSlot < 9;
    }

    /**
     * プレイヤーインベントリだけが表示されている状態かを判定します。
     *
     * <p>GUI セッション終了後の再同期に使います。プラグイン管理 GUI の遷移中や、
     * バニラの別インベントリが表示中の場合は {@code false} を返します。</p>
     *
     * @param player 判定対象プレイヤー
     * @return プレイヤーインベントリだけが表示中の場合は {@code true}
     */
    static boolean isPlayerInventoryOnlyOpen(@NotNull Player player) {
        var view = player.getOpenInventory();
        return view.getType() == InventoryType.CRAFTING
            && !GuiSessionTransitionService.isPluginManagedGui(view.getTopInventory());
    }

    /**
     * 指定プレイヤーの inventory と、そのプレイヤーが追跡中の全プレイヤーの防具表示を再送します。
     *
     * <p>Bukkit メインスレッドから呼び出してください。設定変更時・ログイン設定ロード完了時・
     * Java 着用モデルの利用可否変更時に、
     * 次の通常装備更新を待たず、現在選択中 hotbar slot の仮想表示と装備表示を含む
     * 表示状態を即時反映します。</p>
     *
     * @param viewer 表示設定を反映する受信プレイヤー
     */
    public void refreshEquipmentView(@NotNull Player viewer) {
        refreshEquipmentView(viewer, false);
    }

    /**
     * 指定プレイヤーの表示を再同期します。Bedrock 判定確定時は追跡中プレイヤーの手持ちも再送します。
     *
     * @param viewer 表示設定を反映する受信プレイヤー
     * @param includeTrackedPlayerHands Bedrock 判定変更時に追跡中プレイヤーの手持ちを含める場合は {@code true}
     */
    private void refreshEquipmentView(@NotNull Player viewer, boolean includeTrackedPlayerHands) {
        if (!viewer.isOnline()) {
            return;
        }
        selectedHotbarSlots.put(viewer.getUniqueId(), viewer.getInventory().getHeldItemSlot());
        viewer.updateInventory();
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (target != viewer && !target.isTrackedBy(viewer)) {
                continue;
            }
            List<EquipmentUpdate> updates = new java.util.ArrayList<>(includeTrackedPlayerHands ? 7 : 5);
            updates.add(new EquipmentUpdate(EquipmentSlot.HEAD, copyOrAir(target.getInventory().getHelmet())));
            updates.add(new EquipmentUpdate(EquipmentSlot.CHEST, copyOrAir(target.getInventory().getChestplate())));
            updates.add(new EquipmentUpdate(EquipmentSlot.LEGS, copyOrAir(target.getInventory().getLeggings())));
            updates.add(new EquipmentUpdate(EquipmentSlot.FEET, copyOrAir(target.getInventory().getBoots())));
            boolean viewerTarget = target == viewer;
            if (!viewerTarget && includeTrackedPlayerHands) {
                updates.add(new EquipmentUpdate(EquipmentSlot.HAND, copyOrAir(target.getInventory().getItemInMainHand())));
                updates.add(new EquipmentUpdate(EquipmentSlot.OFF_HAND, copyOrAir(target.getInventory().getItemInOffHand())));
            } else if (viewerTarget) {
                updates.add(new EquipmentUpdate(
                    EquipmentSlot.OFF_HAND,
                    copyOrAir(target.getInventory().getItemInOffHand())
                ));
            }
            sendEquipmentOverride(
                viewer,
                target,
                updates,
                false
            );
        }
    }

    /**
     * ProtocolLib から中止した装備更新を、Paper API 経由で受信者専用の表示として送信します。
     *
     * @param viewer 装備表示を受信するプレイヤー
     * @param entityId 元パケットのエンティティ ID
     * @param updates 元パケットから退避した装備更新
     * @param originalPacket 解決失敗時にフィルタを通さず再送する元パケット
     * @param virtualizeSelectedMainHand 本人のメインハンドを仮想トライデント化する場合は {@code true}
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     */
    private void sendEquipmentOverride(
        @NotNull Player viewer,
        int entityId,
        @NotNull List<EquipmentUpdate> updates,
        @NotNull PacketContainer originalPacket,
        boolean virtualizeSelectedMainHand,
        boolean bedrockViewer
    ) {
        if (!viewer.isOnline()) {
            return;
        }

        var target = viewer.getWorld().getEntities().stream()
            .filter(entity -> entity.getEntityId() == entityId)
            .filter(org.bukkit.entity.LivingEntity.class::isInstance)
            .map(org.bukkit.entity.LivingEntity.class::cast)
            .findFirst()
            .orElse(null);
        if (target == null) {
            sendOriginalPacketWithoutFilters(ProtocolLibrary.getProtocolManager(), viewer, originalPacket);
            return;
        }

        sendEquipmentOverride(viewer, target, updates, virtualizeSelectedMainHand, bedrockViewer);
    }

    /**
     * Paper API 経由で受信者専用の表示として装備更新を送信します。
     *
     * @param viewer 装備表示を受信するプレイヤー
     * @param target 装備を表示する対象エンティティ
     * @param updates 送信する装備更新
     */
    private void sendEquipmentOverride(
        @NotNull Player viewer,
        @NotNull org.bukkit.entity.LivingEntity target,
        @NotNull List<EquipmentUpdate> updates
    ) {
        sendEquipmentOverride(viewer, target, updates, false);
    }

    /**
     * Paper API 経由で装備更新を送信し、必要な場合は本人のメインハンドだけを仮想化します。
     *
     * @param viewer 装備表示を受信するプレイヤー
     * @param target 装備を表示する対象エンティティ
     * @param updates 送信する装備更新
     * @param virtualizeSelectedMainHand 本人のメインハンドを仮想トライデント化する場合は {@code true}
     */
    private void sendEquipmentOverride(
        @NotNull Player viewer,
        @NotNull org.bukkit.entity.LivingEntity target,
        @NotNull List<EquipmentUpdate> updates,
        boolean virtualizeSelectedMainHand
    ) {
        sendEquipmentOverride(
            viewer,
            target,
            updates,
            virtualizeSelectedMainHand,
            isBedrockViewerOnMainThread(viewer)
        );
    }

    /**
     * Paper API 経由で装備更新を送信し、必要な表示変換を受信者別に適用します。
     *
     * @param viewer 装備表示を受信するプレイヤー
     * @param target 装備を表示する対象エンティティ
     * @param updates 送信する装備更新
     * @param virtualizeSelectedMainHand 本人のメインハンドを仮想トライデント化する場合は {@code true}
     * @param bedrockViewer 受信者が Bedrock Edition の場合は {@code true}
     */
    private void sendEquipmentOverride(
        @NotNull Player viewer,
        @NotNull org.bukkit.entity.LivingEntity target,
        @NotNull List<EquipmentUpdate> updates,
        boolean virtualizeSelectedMainHand,
        boolean bedrockViewer
    ) {
        ArmorPresentation armor = armorPresentation(viewer.getUniqueId(), bedrockViewer);
        CartographHeldMap.Projection cartograph = target == viewer
            ? cartographHeldMap.projection(viewer.getUniqueId()) : null;
        Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentUpdate update : updates) {
            if (target == viewer && update.slot() == EquipmentSlot.OFF_HAND
                && hasTwoHandedMainHand(viewer) && inventoryService.isOffhandEquipment(update.item())) {
                equipment.put(update.slot(), createDisabledOffhandIcon());
                continue;
            }
            boolean virtualTrident = virtualizeSelectedMainHand && update.slot() == EquipmentSlot.HAND;
            ItemStack replaced = replaceIcon(
                update.item(),
                armor,
                virtualTrident,
                permittedSkillSnapshots.getOrDefault(viewer.getUniqueId(), Set.of()),
                bedrockViewer,
                playerSettingService.isRandomStatusRangeDisplayEnabled(viewer.getUniqueId()),
                null
            );
            if (cartograph != null && update.slot() == EquipmentSlot.HAND) {
                replaced = applyCartograph(cartograph, viewer.getInventory().getHeldItemSlot(), update.item(), replaced);
            }
            equipment.put(update.slot(), replaced != null ? replaced : update.item());
        }
        if (equipment.isEmpty()) {
            return;
        }

        equipmentOverrideRegistry.mark(viewer.getUniqueId(), target.getEntityId(), equipment, System.currentTimeMillis());
        viewer.sendEquipmentChange(target, equipment);
    }

    /**
     * メインスレッド上で Paper API 再送に使う Bedrock 判定を取得します。
     * スナップショットが未作成の場合だけ、キャッシュ済みセッションをフォールバックとして参照します。
     *
     * @param viewer 判定対象の受信プレイヤー
     * @return Bedrock Edition の場合は {@code true}
     */
    private boolean isBedrockViewerOnMainThread(@NotNull Player viewer) {
        Boolean snapshot = bedrockSnapshots.get(viewer.getUniqueId());
        if (snapshot != null) {
            return snapshot;
        }
        AstPlayer astPlayer = AstPlayerCache.get(viewer);
        return astPlayer != null && astPlayer.isBedrock();
    }

    /**
     * cancel 済みの元パケットを、ProtocolLib listener filter を通さず再送します。
     *
     * @param manager ProtocolLib の送信管理器
     * @param viewer パケットを受信するプレイヤー
     * @param originalPacket pair-list を書き換えていない元パケットのコピー
     */
    static void sendOriginalPacketWithoutFilters(
        @NotNull ProtocolManager manager,
        @NotNull Player viewer,
        @NotNull PacketContainer originalPacket
    ) {
        manager.sendServerPacket(viewer, originalPacket, false);
    }

    /**
     * ProtocolLib の装備スロットを Paper API の装備スロットへ対応付けます。
     *
     * @param slot ProtocolLib が通知した装備スロット
     * @return Paper API で同じ装備位置を表すスロット
     */
    static EquipmentSlot toBukkitEquipmentSlot(@NotNull EnumWrappers.ItemSlot slot) {
        return switch (slot) {
            case MAINHAND -> EquipmentSlot.HAND;
            case OFFHAND -> EquipmentSlot.OFF_HAND;
            case FEET -> EquipmentSlot.FEET;
            case LEGS -> EquipmentSlot.LEGS;
            case CHEST -> EquipmentSlot.CHEST;
            case HEAD -> EquipmentSlot.HEAD;
            case BODY -> EquipmentSlot.BODY;
            case SADDLE -> EquipmentSlot.SADDLE;
        };
    }

    private record EquipmentUpdate(@NotNull EquipmentSlot slot, @NotNull ItemStack item) {
    }

    private static ItemStack copyOrAir(@Nullable ItemStack item) {
        return item == null ? new ItemStack(Material.AIR) : item.clone();
    }

    /**
     * Paper API で再送した装備更新を、ProtocolLib の dispatch スレッドに依存せず一度だけ通過させます。
     */
    static final class EquipmentOverrideRegistry {
        private final Map<EquipmentOverrideKey, PendingEquipmentOverride> pendingOverrides = new ConcurrentHashMap<>();

        /**
         * 再送予定の全装備更新を登録します。同じ更新が連続しても件数を保持します。
         */
        void mark(
            @NotNull UUID viewerId,
            int entityId,
            @NotNull Map<EquipmentSlot, ItemStack> equipment,
            long nowMillis
        ) {
            discardExpired(nowMillis);
            for (Map.Entry<EquipmentSlot, ItemStack> entry : equipment.entrySet()) {
                EquipmentOverrideKey key = new EquipmentOverrideKey(viewerId, entityId, entry.getKey(), entry.getValue());
                pendingOverrides.compute(key, (ignored, pending) -> pending == null
                    ? new PendingEquipmentOverride(1, nowMillis + EQUIPMENT_OVERRIDE_TTL_MILLIS)
                    : pending.add(nowMillis + EQUIPMENT_OVERRIDE_TTL_MILLIS));
            }
        }

        /**
         * 対応する再送パケットなら登録を一回分だけ消費します。
         */
        synchronized boolean consume(@NotNull PacketContainer packet, @NotNull UUID viewerId, long nowMillis) {
            int entityId = packet.getIntegers().readSafely(0);
            List<Pair<EnumWrappers.ItemSlot, ItemStack>> equipment = packet.getSlotStackPairLists().readSafely(0);
            if (equipment == null || equipment.isEmpty()) {
                return false;
            }

            Map<EquipmentSlot, ItemStack> updates = new EnumMap<>(EquipmentSlot.class);
            for (Pair<EnumWrappers.ItemSlot, ItemStack> pair : equipment) {
                updates.put(
                    toBukkitEquipmentSlot(pair.getFirst()),
                    pair.getSecond() == null ? new ItemStack(Material.AIR) : pair.getSecond()
                );
            }
            return consume(viewerId, entityId, updates, nowMillis);
        }

        /**
         * 対応する再送装備更新なら登録を一回分だけ消費します。
         */
        synchronized boolean consume(
            @NotNull UUID viewerId,
            int entityId,
            @NotNull Map<EquipmentSlot, ItemStack> equipment,
            long nowMillis
        ) {
            discardExpired(nowMillis);
            List<EquipmentOverrideKey> keys = new java.util.ArrayList<>(equipment.size());
            for (Map.Entry<EquipmentSlot, ItemStack> entry : equipment.entrySet()) {
                EquipmentOverrideKey key = new EquipmentOverrideKey(
                    viewerId,
                    entityId,
                    entry.getKey(),
                    entry.getValue() == null ? new ItemStack(Material.AIR) : entry.getValue()
                );
                if (!pendingOverrides.containsKey(key)) {
                    return false;
                }
                keys.add(key);
            }

            for (EquipmentOverrideKey key : keys) {
                pendingOverrides.computeIfPresent(key, (ignored, pending) -> pending.consume());
            }
            return true;
        }

        /**
         * viewer の logout 時に未消費の再送識別を破棄します。
         */
        void discardViewer(@NotNull UUID viewerId) {
            pendingOverrides.keySet().removeIf(key -> key.viewerId().equals(viewerId));
        }

        private void discardExpired(long nowMillis) {
            pendingOverrides.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis() <= nowMillis);
        }
    }

    private record EquipmentOverrideKey(
        @NotNull UUID viewerId,
        int entityId,
        @NotNull EquipmentSlot slot,
        @NotNull ItemStack item
    ) {
        private EquipmentOverrideKey {
            item = item.clone();
        }
    }

    private record PendingEquipmentOverride(int count, long expiresAtMillis) {
        private PendingEquipmentOverride add(long expiresAtMillis) {
            return new PendingEquipmentOverride(count + 1, expiresAtMillis);
        }

        private PendingEquipmentOverride consume() {
            return count > 1 ? new PendingEquipmentOverride(count - 1, expiresAtMillis) : null;
        }
    }

    /**
     * 送信 ItemStack から身体装備レイヤーを描画する component を除去します。
     *
     * @param item 送信専用の ItemStack コピー
     * @return component を除去した場合は {@code true}
     */
    static boolean removeEquippableComponent(@NotNull ItemStack item) {
        if (!item.hasData(DataComponentTypes.EQUIPPABLE)) {
            return false;
        }
        item.unsetData(DataComponentTypes.EQUIPPABLE);
        return true;
    }



    /**
     * Material 名を解決します。キャッシュにヒットしない場合のみ {@link Material#matchMaterial} を呼び出します。
     *
     * @param name Material 名（大文字）
     * @return 解決された Material。不正な名前なら {@code null}
     */
    private static Material resolveMaterial(@NotNull String name) {
        var upper = name.toUpperCase(Locale.ROOT);
        return MATERIAL_CACHE.computeIfAbsent(upper, k -> {
            var mat = MaterialNameResolver.match(k);
            if (mat == null) {
                Logger.log(LogId.W_5210, k);
            }
            return mat;
        });
    }

    // endregion
}
