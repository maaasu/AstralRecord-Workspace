package io.github.maaasu.astralRecord.feature.mob.service;

import io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemDropAnimationService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.view.ItemTagLore;
import io.github.maaasu.astralRecord.feature.mob.model.MobCategory;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResult;
import io.github.maaasu.astralRecord.feature.mob.model.MobDropResultItem;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.afk.service.AfkService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.shared.display.CombatRewardPlaque;
import io.github.maaasu.astralRecord.shared.display.DisplaySeparators;
import io.github.maaasu.astralRecord.shared.display.DisplayTextService;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Predicate;

/**
 * Mob ドロップの結果表示、回収アニメーション、インベントリ付与を扱います。
 */
public final class MobDropPresentationService {
    private static final double RESULT_HEIGHT = 1.9D;
    private static final long RESULT_DISPLAY_DURATION_TICKS = 120L;
    private static final int MAX_ANIMATED_ITEMS_PER_DEFEAT = 3;
    private static final int MAX_RESULT_TEXT_ITEMS = 5;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
    private static final String DROP_SOURCE = "mob_drop";
    private static final String DROP_ITEM_TOOLTIP_MARKER = "\uE000";
    private static final double ENEMY_RARE_DROP_MAX_RATE = 0.1D;
    private static final double BOSS_RARE_DROP_MAX_RATE = 5.0D;

    private final Plugin plugin;
    private final ItemService itemService;
    private final InventoryService inventoryService;
    private final ItemStackFactory itemStackFactory;
    private final ItemDropAnimationService itemDropAnimationService;
    private final PlayerSettingService playerSettingService;
    private final DisplayTextService displayTextService;
    private final Executor mainExecutor;
    private AfkService afkService;

    /**
     * Mob ドロップの表示・付与サービスを構築します。
     *
     * @param plugin Plugin インスタンス
     * @param itemService アイテム参照サービス
     * @param inventoryService インベントリ操作サービス
     * @param itemStackFactory ItemStack 生成サービス
     * @param itemDropAnimationService ドロップ回収演出サービス
     * @param playerSettingService 通知受信設定の参照サービス
     * @param displayTextService リザルトの共通表示・演出サービス
     */
    public MobDropPresentationService(
        @NotNull Plugin plugin,
        @NotNull ItemService itemService,
        @NotNull InventoryService inventoryService,
        @NotNull ItemStackFactory itemStackFactory,
        @NotNull ItemDropAnimationService itemDropAnimationService,
        @NotNull PlayerSettingService playerSettingService,
        @NotNull DisplayTextService displayTextService
    ) {
        this(
            plugin,
            itemService,
            inventoryService,
            itemStackFactory,
            itemDropAnimationService,
            playerSettingService,
            displayTextService,
            command -> plugin.getServer().getScheduler().runTask(plugin, command)
        );
    }

    MobDropPresentationService(
        @NotNull Plugin plugin,
        @NotNull ItemService itemService,
        @NotNull InventoryService inventoryService,
        @NotNull ItemStackFactory itemStackFactory,
        @NotNull ItemDropAnimationService itemDropAnimationService,
        @NotNull PlayerSettingService playerSettingService,
        @NotNull DisplayTextService displayTextService,
        @NotNull Executor mainExecutor
    ) {
        this.plugin = plugin;
        this.itemService = itemService;
        this.inventoryService = inventoryService;
        this.itemStackFactory = itemStackFactory;
        this.itemDropAnimationService = itemDropAnimationService;
        this.playerSettingService = playerSettingService;
        this.displayTextService = displayTextService;
        this.mainExecutor = mainExecutor;
    }

    /**
     * AFK中の自動ドロップ付与を抑止する状態サービスを設定します。
     *
     * @param afkService AFK状態サービス
     */
    public void setAfkService(@NotNull AfkService afkService) {
        this.afkService = afkService;
    }

    /**
     * Mob 以外の共通 drops 利用元について、結果表示、通常ドロップ通知、報酬付与を行います。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param mobName 表示名
     * @param result 抽選結果
     */
    public void presentAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String mobName,
        @NotNull MobDropResult result
    ) {
        presentAndGrant(recipient, deathLocation, mobName, result, DROP_SOURCE, null, null);
    }

    /**
     * Mob のカテゴリを考慮し、結果表示、通常ドロップ通知、報酬付与、条件を満たすレアドロップ通知とサウンド再生を行います。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation Mob の死亡位置
     * @param mobName Mob 表示名
     * @param result 抽選結果
     * @param mobCategory Mob カテゴリ
     */
    public void presentAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String mobName,
        @NotNull MobDropResult result,
        @NotNull MobCategory mobCategory
    ) {
        presentAndGrant(recipient, deathLocation, mobName, result, DROP_SOURCE, mobCategory, PlayerMsgId.P_8080);
    }

    /**
     * 解決済み報酬本文をインスタンスの戦績表示へ渡し、報酬付与・回収演出を実行します。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation Mobの死亡位置
     * @param mobName Mob表示名
     * @param result 抽選結果
     * @param mobCategory レア判定対象のカテゴリ
     * @param resultHandler trueを返すと通常表示を統合先へ委ねる判定。nullなら通常表示
     * @implNote メインスレッドから呼び出します。AFK中の付与・表示抑止を維持します。
     */
    public void presentAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String mobName,
        @NotNull MobDropResult result,
        @NotNull MobCategory mobCategory,
        @Nullable Predicate<RewardResult> resultHandler
    ) {
        if (!recipient.getBukkit().isOnline() || (afkService != null && afkService.isAfk(recipient))) return;
        presentResolved(recipient, deathLocation, mobName, result, DROP_SOURCE, mobCategory,
                resolveItems(result), PlayerMsgId.P_8080, resultHandler);
    }

    /**
     * 任意のドロップ取得元について、結果表示、通常ドロップ通知、報酬付与を行います。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param sourceName 取得元表示名
     * @param result 抽選結果
     * @param dropSource インベントリ履歴用取得元
     */
    public void presentAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull String dropSource
    ) {
        presentAndGrant(recipient, deathLocation, sourceName, result, dropSource, null, null);
    }

    /**
     * 採集の当選報酬を付与し、受取人へ採集報酬プレートを表示します。
     *
     * @param recipient 受取プレイヤー
     * @param location 採集位置
     * @param sourceName 採集対象の表示名
     * @param result 抽選結果
     * @param dropSource インベントリ履歴用取得元
     */
    public void presentGatheringAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location location,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull String dropSource
    ) {
        presentAndGrant(recipient, location, sourceName, result, dropSource, null, PlayerMsgId.P_8086);
    }

    /**
     * セッション開始時に保持したアイテム世代を使って表示・付与します。実行時のAPI取得は行いません。
     * @param recipient 受取プレイヤー
     * @param deathLocation 取得位置
     * @param sourceName 取得元表示名
     * @param result 確定報酬
     * @param dropSource インベントリ履歴用取得元
     * @param itemSnapshot 参照アイテムが全て解決済みの開始時世代
     */
    public void presentAndGrantSnapshot(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull String dropSource,
        @NotNull Map<String, ItemModel> itemSnapshot
    ) {
        List<ResolvedDropItem> resolved = new ArrayList<>();
        for (MobDropResultItem reward : result.items()) {
            ItemModel model = itemSnapshot.get(reward.itemId().trim().toLowerCase(java.util.Locale.ROOT));
            if (model == null) throw new IllegalArgumentException("Snapshot reward item is missing");
            resolved.add(new ResolvedDropItem(model, Math.max(1, reward.amount()), reward.dropRate()));
        }
        presentResolved(recipient, deathLocation, sourceName, result, dropSource, null, resolved, null, null);
    }

    /**
     * 結果表示、通常・レアドロップ通知、付与用アイテム展開と回収処理をまとめて実行します。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param sourceName 取得元表示名
     * @param result 抽選結果
     * @param dropSource インベントリ履歴用取得元
     * @param mobCategory レア判定対象の Mob カテゴリ。Mob 以外は {@code null} で全当選アイテムを通常ドロップ通知
     * @param plaqueTitle 専用プレートの見出し。従来表示の取得元は {@code null}
     */
    private void presentAndGrant(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull String dropSource,
        @Nullable MobCategory mobCategory,
        @Nullable PlayerMsgId plaqueTitle
    ) {
        if (!recipient.getBukkit().isOnline() || (afkService != null && afkService.isAfk(recipient))) return;
        presentResolved(recipient, deathLocation, sourceName, result, dropSource, mobCategory,
                resolveItems(result), plaqueTitle, null);
    }

    /**
     * 解決済み報酬を表示または戦績へ統合し、付与と通知を行います。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param sourceName 取得元の表示名
     * @param result 確定報酬
     * @param dropSource インベントリ履歴用取得元
     * @param mobCategory レア判定に用いるMobカテゴリ。Mob以外はnull
     * @param resolvedItems 解決済みの当選アイテム
     * @param plaqueTitle 専用プレートの見出し。従来表示の取得元はnull
     * @param resultHandler 戦績に統合した場合にtrueを返す処理。統合しない場合はnull
     */
    private void presentResolved(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull String dropSource,
        @Nullable MobCategory mobCategory,
        @NotNull List<ResolvedDropItem> resolvedItems,
        @Nullable PlayerMsgId plaqueTitle,
        @Nullable Predicate<RewardResult> resultHandler
    ) {
        Player player = recipient.getBukkit();
        if (!player.isOnline() || (afkService != null && afkService.isAfk(recipient))) {
            return;
        }

        if (result.money() > 0) {
            inventoryService.addGold(recipient, result.money());
        }
        if (resultHandler == null
                || !resultHandler.test(formatRewardResult(sourceName, result, resolvedItems, mobCategory))) {
            spawnResultText(player, deathLocation, sourceName, result, resolvedItems, mobCategory, plaqueTitle);
        }
        announceDropLogs(recipient, mobCategory, resolvedItems);
        List<ResolvedDropItem> grantItems = expandInstanceItems(resolvedItems);
        for (int index = 0; index < grantItems.size(); index++) {
            ResolvedDropItem item = grantItems.get(index);
            if (index < MAX_ANIMATED_ITEMS_PER_DEFEAT) {
                spawnCollectingItem(recipient, deathLocation, item, index, dropSource);
                continue;
            }
            grantWithoutAnimation(recipient, deathLocation, item, dropSource);
        }
    }

    /**
     * 当選 item ID をロード済みアイテムモデルへ解決します。
     *
     * @param result ドロップ抽選結果
     * @return 解決できた当選アイテム一覧
     */
    private @NotNull List<ResolvedDropItem> resolveItems(@NotNull MobDropResult result) {
        List<ResolvedDropItem> resolved = new ArrayList<>();
        for (MobDropResultItem entry : result.items()) {
            ItemModel model = itemService.findLoadedById(entry.itemId());
            if (model == null) {
                model = itemService.loadItem(entry.itemId());
            }
            if (model == null) {
                continue;
            }

            int amount = Math.max(1, entry.amount());
            resolved.add(new ResolvedDropItem(model, amount, entry.dropRate()));
        }
        return resolved;
    }

    /**
     * 装備の複数個ドロップを、インスタンス生成単位の 1 個ずつに展開します。
     *
     * @param items 解決済みドロップ一覧
     * @return 付与単位へ展開した一覧
     */
    private @NotNull List<ResolvedDropItem> expandInstanceItems(@NotNull List<ResolvedDropItem> items) {
        List<ResolvedDropItem> expanded = new ArrayList<>();
        for (ResolvedDropItem item : items) {
            ItemCategory category = ItemCategory.fromApiValue(item.model().getCategory());
            if (category == ItemCategory.EQUIPMENT) {
                for (int index = 0; index < item.amount(); index++) {
                    expanded.add(new ResolvedDropItem(item.model(), 1, item.dropRate()));
                }
                continue;
            }
            expanded.add(item);
        }
        return expanded;
    }

    /**
     * 受取人だけへ、共通の拡大・順次表示・フェード演出付きの報酬を表示します。
     *
     * @param viewer 受取人
     * @param deathLocation 取得位置
     * @param sourceName 取得元の表示名
     * @param result 経験値とゴールドの抽選結果
     * @param items 解決済み獲得アイテム
     * @param category レア判定に用いるMobカテゴリ。Mob以外はnull
     * @param plaqueTitle 専用プレートの見出し。従来表示の取得元はnull
     */
    private void spawnResultText(
        @NotNull Player viewer,
        @NotNull Location deathLocation,
        @NotNull String sourceName,
        @NotNull MobDropResult result,
        @NotNull List<ResolvedDropItem> items,
        @Nullable MobCategory category,
        @Nullable PlayerMsgId plaqueTitle
    ) {
        if (deathLocation.getWorld() == null) return;
        Location origin = deathLocation.clone().add(0.0D, RESULT_HEIGHT, 0.0D);
        String text = formatResultText(sourceName, result, items);
        if (plaqueTitle == null) {
            displayTextService.createResultText(origin, text, viewer, RESULT_DISPLAY_DURATION_TICKS);
        } else {
            displayTextService.createCombatRewardPlaque(origin, text, viewer, RESULT_DISPLAY_DURATION_TICKS,
                    category != null,
                    widthMode -> formatRewardPlaque(plaqueTitle, sourceName, result, items, category, widthMode));
        }
    }

    /**
     * 単独表示用の報酬を、固定報酬とアイテムの行に分けてプレートへ渡します。
     *
     * @param plaqueTitle 専用プレートの見出し
     * @param sourceName 取得元の表示名
     * @param result 経験値とゴールドの抽選結果
     * @param items 解決済み獲得アイテム
     * @param category レア判定に用いるMobカテゴリ。Mob以外はnull
     * @param widthMode 接続が利用できる枠幅
     * @return 両版のプレートに使う報酬本文
     */
    private static CombatRewardPlaque formatRewardPlaque(
            PlayerMsgId plaqueTitle, String sourceName, MobDropResult result,
            List<ResolvedDropItem> items, @Nullable MobCategory category, CombatRewardPlaque.WidthMode widthMode
    ) {
        PlaqueItems details = formatPlaqueItems(items, category);
        String title = PlayerMsgResource.getMessage(plaqueTitle.getId());
        if (details.titleBadge()) {
            title += "  " + PlayerMsgResource.getMessage(PlayerMsgId.P_8084.getId());
        }
        String summary = String.join("   ", formatFixedRewards(result));
        return CombatRewardPlaque.layout(title, PlayerMsgResource.format(PlayerMsgId.P_5741.getId(), sourceName),
                () -> summary, details.rows(), details.rare(), widthMode);
    }

    /**
     * 戦績へ統合できる個人報酬を作ります。取得元と外枠の見出しは統合先で付けます。
     *
     * @param sourceName 取得元の表示名
     * @param result 経験値とゴールドの抽選結果
     * @param items 解決済み獲得アイテム
     * @param category レア判定に用いるMobカテゴリ。Mob以外はnull
     * @return 従来表示と専用プレート用の個人報酬
     */
    private static RewardResult formatRewardResult(
            String sourceName, MobDropResult result, List<ResolvedDropItem> items, @Nullable MobCategory category
    ) {
        PlaqueItems details = formatPlaqueItems(items, category);
        List<CombatRewardPlaque.Row> rows = new ArrayList<>();
        if (details.titleBadge()) {
            rows.add(CombatRewardPlaque.Row.text(PlayerMsgResource.getMessage(PlayerMsgId.P_8084.getId())));
        }
        for (String total : formatFixedRewards(result)) {
            rows.add(CombatRewardPlaque.Row.text(total));
        }
        rows.addAll(details.rows());
        return new RewardResult(formatResultText(sourceName, result, items, false), rows, details.rare());
    }

    /**
     * 付与済み経験値とゴールドを、アイコン付きの個別表示へ整形します。
     *
     * @param result 経験値とゴールドの抽選結果
     * @return 付与があった固定報酬の行
     */
    private static List<String> formatFixedRewards(MobDropResult result) {
        List<String> totals = new ArrayList<>(2);
        if (result.exp() >= 1) {
            totals.add("&f\uE706 " + PlayerMsgResource.format(PlayerMsgId.P_8081.getId(),
                    String.format(Locale.ROOT, "%,d", result.exp())));
        }
        if (result.money() >= 1) {
            totals.add("&f\uE707 " + PlayerMsgResource.format(PlayerMsgId.P_8082.getId(),
                    String.format(Locale.ROOT, "%,d", result.money())));
        }
        return totals;
    }

    /**
     * レアを先頭へ移し、名前と数量・確率を分けた獲得アイテム行へ整形します。
     *
     * @param items 解決済み獲得アイテム
     * @param category レア判定に用いるMobカテゴリ。Mob以外はnull
     * @return 全獲得アイテム行とレア表示の状態
     */
    private static PlaqueItems formatPlaqueItems(List<ResolvedDropItem> items, @Nullable MobCategory category) {
        if (items.isEmpty()) {
            return new PlaqueItems(List.of(new CombatRewardPlaque.Row("&f\uE708 ",
                    PlayerMsgResource.getMessage(PlayerMsgId.P_8085.getId()), "")), false, false);
        }

        List<CombatRewardPlaque.Row> rows = new ArrayList<>(items.size());
        List<ResolvedDropItem> ordered = items.stream()
                .sorted(Comparator.comparing(item -> !isRareDrop(category, item.dropRate())))
                .toList();
        String rareBadge = PlayerMsgResource.getMessage(PlayerMsgId.P_8084.getId());
        boolean rare = false;
        boolean titleBadge = false;
        for (ResolvedDropItem item : ordered) {
            boolean rareItem = isRareDrop(category, item.dropRate());
            CombatRewardPlaque.Row row = formatRewardItem(item.model(), item.amount(), item.dropRate(), rareItem);
            if (rareItem) {
                rare = true;
                String markedSuffix = row.suffix() + " " + rareBadge;
                if (CombatRewardPlaque.fitsItemRow(row.prefix() + row.text() + markedSuffix)) {
                    row = new CombatRewardPlaque.Row(row.prefix(), row.text(), markedSuffix);
                } else {
                    titleBadge = true;
                }
            }
            rows.add(row);
        }
        return new PlaqueItems(rows, rare, titleBadge);
    }

    /**
     * 確定報酬のアイコン、表示名、数量と設定確率を一つの詳細項目にまとめます。
     * @param model アイテム定義。未解決の場合は共通の代替名を表示
     * @param amount 確定した数量
     * @param configuredRate 報酬の設定確率（%）
     * @param rare レアドロップとして色を付けるか
     * @return プレート用の詳細項目
     */
    public static @NotNull CombatRewardPlaque.Row formatRewardItem(
            @Nullable ItemModel model, int amount, double configuredRate, boolean rare
    ) {
        char icon = model == null ? '\uE700' : rewardIcon(model, rare);
        String name = ColorCodeUtil.toLegacyText(model == null ? null : model.getName(),
                PlayerMsgResource.getMessage(PlayerMsgId.P_5748.getId()));
        String suffix = PlayerMsgResource.format(PlayerMsgId.P_8083.getId(),
                String.format(Locale.ROOT, "%,d", amount),
                rare ? ColorCodeUtil.LIGHT_PURPLE : ColorCodeUtil.GRAY, formatDropRate(configuredRate));
        return new CombatRewardPlaque.Row("&f" + icon + " ", name, suffix);
    }

    /**
     * 戦績へ統合するための個人報酬です。
     *
     * @param fallbackText 専用パックを利用できない場合の従来表示
     * @param rows 専用プレートに表示する固定報酬と獲得アイテム
     * @param rare レアドロップを含むか
     */
    public record RewardResult(@NotNull String fallbackText, @NotNull List<CombatRewardPlaque.Row> rows, boolean rare) {
        public RewardResult {
            rows = List.copyOf(rows);
        }
    }

    private record PlaqueItems(List<CombatRewardPlaque.Row> rows, boolean rare, boolean titleBadge) {
    }

    private static char rewardIcon(ItemModel item, boolean rare) {
        ItemCategory category = ItemCategory.fromApiValue(item.getCategory());
        if (category == ItemCategory.EQUIPMENT) return '\uE703';
        if (category == ItemCategory.CONSUMABLE) return '\uE704';
        if (category == ItemCategory.CURRENCY) return '\uE707';
        if (category == ItemCategory.BUNDLE) return '\uE708';
        var material = MaterialNameResolver.match(item.getIcon());
        if (material != null) {
            switch (material) {
                case LEATHER, RABBIT_HIDE -> { return '\uE701'; }
                case BEEF, PORKCHOP, CHICKEN, RABBIT, MUTTON, ROTTEN_FLESH -> { return '\uE705'; }
                default -> { }
            }
        }
        return rare ? '\uE702' : '\uE700';
    }

    /**
     * ドロップ結果を、日本語の縦並びで TextDisplay 用文字列へ整形します。
     *
     * @param mobName Mob または取得元の表示名
     * @param result 経験値・金銭を含む抽選結果。1 未満の固定報酬は表示しない
     * @param items 解決済み当選アイテム
     * @return legacy color code を含むリザルト文字列
     */
    static @NotNull String formatResultText(
        @NotNull String mobName,
        @NotNull MobDropResult result,
        @NotNull List<ResolvedDropItem> items
    ) {
        return formatResultText(mobName, result, items, true);
    }

    /**
     * 通常表示は取得元名を含め、統合表示は戦績見出しと重複する取得元名を省きます。
     * @param mobName 取得元表示名
     * @param result 抽選結果
     * @param items 解決済みアイテム
     * @param includeSourceName 取得元名を表示するか
     * @return 報酬本文
     */
    private static @NotNull String formatResultText(
        @NotNull String mobName,
        @NotNull MobDropResult result,
        @NotNull List<ResolvedDropItem> items,
        boolean includeSourceName
    ) {
        StringBuilder text = new StringBuilder(PlayerMsgResource.getMessage(PlayerMsgId.P_5740.getId()));
        if (includeSourceName) {
            text.append('\n').append(PlayerMsgResource.format(PlayerMsgId.P_5741.getId(), mobName));
        }
        if (result.exp() >= 1) {
            text.append('\n').append(PlayerMsgResource.format(PlayerMsgId.P_5742.getId(),
                    String.format(Locale.ROOT, "%,d", result.exp())));
        }
        if (result.money() >= 1) {
            text.append('\n').append(PlayerMsgResource.format(PlayerMsgId.P_5743.getId(),
                    String.format(Locale.ROOT, "%,d", result.money())));
        }
        text.append("\n&8").append(DisplaySeparators.SECTION);
        text.append('\n').append(PlayerMsgResource.getMessage(PlayerMsgId.P_5744.getId()));
        if (items.isEmpty()) {
            text.append('\n').append(PlayerMsgResource.getMessage(PlayerMsgId.P_5745.getId()));
            return text.toString();
        }
        int shownItems = Math.min(items.size(), MAX_RESULT_TEXT_ITEMS);
        for (int index = 0; index < shownItems; index++) {
            ResolvedDropItem item = items.get(index);
            text.append('\n').append(PlayerMsgResource.format(PlayerMsgId.P_5746.getId(),
                    ColorCodeUtil.toLegacyText(item.model().getName(),
                            PlayerMsgResource.getMessage(PlayerMsgId.P_5748.getId())),
                    item.amount(), formatDropRate(item.dropRate())));
        }
        int hiddenItems = items.size() - shownItems;
        if (hiddenItems > 0) {
            text.append('\n').append(PlayerMsgResource.format(PlayerMsgId.P_5747.getId(), hiddenItems));
        }
        return text.toString();
    }

    /**
     * 当選者には通常・レアドロップを、他のプレイヤーにはレアドロップだけを通知します。
     *
     * @param recipient ドロップ受取プレイヤー
     * @param mobCategory 撃破 Mob カテゴリ。採集など Mob 以外は {@code null}
     * @param items 解決済み当選アイテム
     */
    private void announceDropLogs(
        @NotNull AstPlayer recipient,
        @Nullable MobCategory mobCategory,
        @NotNull List<ResolvedDropItem> items
    ) {
        Player recipientPlayer = recipient.getBukkit();
        UUID recipientId = recipientPlayer.getUniqueId();
        for (ResolvedDropItem item : items) {
            boolean rareDrop = isRareDrop(mobCategory, item.dropRate());
            String itemName = ColorCodeUtil.toLegacyText(item.model().getName(), item.model().getId());
            if (rareDrop) {
                Player player = recipient.getBukkit();
                Location location = player.getLocation();
                player.playSound(location, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.4F, 0.55F);
                player.playSound(location, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.2F, 0.75F);
                Bukkit.getScheduler().runTaskLater(plugin, () -> player.playSound(
                    location,
                    Sound.BLOCK_AMETHYST_BLOCK_RESONATE,
                    1.0F,
                    1.35F
                ), 2L);
            }
            for (Player viewer : plugin.getServer().getOnlinePlayers()) {
                if (!playerSettingService.isDropLogDisplayEnabled(viewer.getUniqueId())) {
                    continue;
                }
                boolean isRecipient = recipientId.equals(viewer.getUniqueId());
                if (!isRecipient && !rareDrop) {
                    continue;
                }
                if (rareDrop) {
                    sendDropLogMessage(viewer, recipientPlayer, item, itemName, true, !isRecipient);
                    if (!isRecipient) {
                        viewer.playSound(viewer.getLocation(), Sound.BLOCK_GRAVEL_PLACE, 0.8F, 0.75F);
                    }
                } else {
                    sendDropLogMessage(viewer, recipientPlayer, item, itemName, false, false);
                }
            }
        }
    }

    /**
     * ドロップ通知を送信し、アイテム名に表示用 ItemStack の説明ホバーを付けます。
     * レアドロップでは獲得本人に名前なしの通知を送り、他プレイヤー向けには獲得者名を含めます。
     * ランダムステータス範囲行は通知受信者のロード済み設定に従って表示します。
     *
     * @param viewer 通知の受信プレイヤー
     * @param dropRecipient アイテムを獲得したプレイヤー
     * @param item 通知する解決済みアイテム
     * @param itemName 表示名とカラーコード
     * @param rareDrop レアドロップなら {@code true}
     * @param showDropRecipient 通知に獲得者名を含めるなら {@code true}
     */
    private void sendDropLogMessage(
        @NotNull Player viewer,
        @NotNull Player dropRecipient,
        @NotNull ResolvedDropItem item,
        @NotNull String itemName,
        boolean rareDrop,
        boolean showDropRecipient
    ) {
        PlayerMsgId messageId = rareDrop
            ? showDropRecipient ? PlayerMsgId.P_5733 : PlayerMsgId.P_5728
            : PlayerMsgId.P_5732;
        Component message;
        if (showDropRecipient) {
            message = PlayerMsgResource.formatPlainComponent(
                messageId.getId(),
                dropRecipient.getName(),
                DROP_ITEM_TOOLTIP_MARKER,
                item.amount(),
                formatDropRate(item.dropRate())
            );
            message = PlayerMessageService.getInstance().decorateAccountPlayerArguments(
                message,
                dropRecipient.getName()
            );
        } else if (rareDrop) {
            message = PlayerMsgResource.formatPlainComponent(
                messageId.getId(),
                DROP_ITEM_TOOLTIP_MARKER,
                item.amount(),
                formatDropRate(item.dropRate())
            );
        } else {
            message = PlayerMsgResource.formatPlainComponent(
                messageId.getId(),
                DROP_ITEM_TOOLTIP_MARKER,
                item.amount()
            );
        }

        ItemStack tooltip = ItemTagLore.forHover(itemStackFactory.createDisplay(item.model(), item.amount()), item.model());
        if (!playerSettingService.isRandomStatusRangeDisplayEnabled(viewer.getUniqueId())) {
            ItemStackFactory.hideRandomStatusRangeLore(tooltip);
        }
        Component itemNameComponent = LEGACY.deserialize(
            ColorCodeUtil.translateAlternateColorCodes(itemName)
        ).hoverEvent(tooltip.asHoverEvent());
        Component messageWithTooltip = message.replaceText(builder -> builder
            .matchLiteral(DROP_ITEM_TOOLTIP_MARKER)
            .replacement(itemNameComponent));
        PlayerMessageService.getInstance().sendComponent(viewer, messageWithTooltip);
    }

    /**
     * Mob カテゴリ別の閾値に基づいてレアドロップかを判定します。
     *
     * @param mobCategory Mob カテゴリ。レア判定の対象外はnull
     * @param dropRate 設定上のドロップ確率（%）
     * @return レアドロップなら {@code true}
     */
    static boolean isRareDrop(@Nullable MobCategory mobCategory, double dropRate) {
        if (mobCategory == null) return false;
        double threshold = mobCategory == MobCategory.BOSS
            ? BOSS_RARE_DROP_MAX_RATE
            : ENEMY_RARE_DROP_MAX_RATE;
        return dropRate >= 0.0D && dropRate <= threshold;
    }

    /**
     * ドロップ確率を不要な末尾ゼロを除いた表示へ整形します。
     *
     * @param dropRate ドロップ確率（%）
     * @return パーセント記号を含まない表示文字列
     */
    public static @NotNull String formatDropRate(double dropRate) {
        return BigDecimal.valueOf(dropRate).stripTrailingZeros().toPlainString();
    }

    /**
     * 回収演出付きドロップを開始します。装備は演出開始前に BAG slot を予約します。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param item 付与対象アイテム
     * @param index 同時演出のずらし番号
     * @param dropSource インスタンス生成元
     */
    private void spawnCollectingItem(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull ResolvedDropItem item,
        int index,
        @NotNull String dropSource
    ) {
        Player player = recipient.getBukkit();
        World world = deathLocation.getWorld();
        if (world == null || !player.isOnline()) {
            return;
        }

        InventoryService.PreparedInstanceSlotReservation reservation = reserveInstanceSlotOrNotify(recipient, item);
        if (requiresPreparedInstanceSlot(item) && reservation == null) {
            return;
        }
        CompletableFuture<PreparedDropGrant> future = prepareDropAsync(item);
        future.whenComplete((ignored, ex) -> {
            if (ex != null) {
                releaseReservation(reservation);
                Logger.error(LogId.E_5202, ex, item.model().getId());
            }
        });

        Location dropLocation = deathLocation.clone();
        itemDropAnimationService.playCollectingDrop(
            player,
            deathLocation,
            item.model(),
            item.amount(),
            index,
            future,
            () -> grantPreparedItem(recipient, dropLocation, future, dropSource, reservation),
            () -> handleCancelledPreparedItem(recipient, dropLocation, future, dropSource, reservation)
        );
    }

    /**
     * 演出上限を超えたドロップを、同じ容量判定・個体予約契約で付与します。
     *
     * @param recipient 受取プレイヤー
     * @param deathLocation ドロップ発生位置
     * @param item 付与対象アイテム
     * @param dropSource インスタンス生成元
     */
    private void grantWithoutAnimation(
        @NotNull AstPlayer recipient,
        @NotNull Location deathLocation,
        @NotNull ResolvedDropItem item,
        @NotNull String dropSource
    ) {
        InventoryService.PreparedInstanceSlotReservation reservation = reserveInstanceSlotOrNotify(recipient, item);
        if (requiresPreparedInstanceSlot(item) && reservation == null) {
            return;
        }
        CompletableFuture<PreparedDropGrant> future = prepareDropAsync(item);
        future.whenComplete((prepared, ex) -> mainExecutor.execute(() -> {
            if (ex != null) {
                releaseReservation(reservation);
                Logger.error(LogId.E_5202, ex, item.model().getId());
                return;
            }
            if (prepared == null || !recipient.getBukkit().isOnline()) {
                releaseReservation(reservation);
                if (prepared != null && prepared.kind() == PreparedDropKind.STACKED) {
                    dropPreparedItem(deathLocation, prepared);
                }
                return;
            }
            grantPreparedItem(
                recipient,
                deathLocation,
                CompletableFuture.completedFuture(prepared),
                dropSource,
                reservation
            );
        }));
    }

    /**
     * 装備のローカル個体生成前に BAG slot を予約し、空き不足時は取得拒否を通知します。
     *
     * @param recipient 受取プレイヤー
     * @param item 付与対象アイテム
     * @return 装備で予約できた場合の予約。通常スタック品または予約不能時は {@code null}
     */
    private @Nullable InventoryService.PreparedInstanceSlotReservation reserveInstanceSlotOrNotify(
        @NotNull AstPlayer recipient,
        @NotNull ResolvedDropItem item
    ) {
        if (!requiresPreparedInstanceSlot(item)) {
            return null;
        }
        InventoryService.PreparedInstanceSlotReservationResult result =
            inventoryService.reserveBagSlotForPreparedInstance(recipient, item.model());
        if (!result.reserved()) {
            notifyInventoryFullIfKnown(recipient, result.remainingBagSlots());
            return null;
        }
        return result.reservation();
    }

    /**
     * 指定ドロップが個体を生成する装備かを判定します。
     *
     * @param item 判定対象ドロップ
     * @return BAG slot の事前予約が必要な場合 {@code true}
     */
    private boolean requiresPreparedInstanceSlot(@NotNull ResolvedDropItem item) {
        ItemCategory category = ItemCategory.fromApiValue(item.model().getCategory());
        return category == ItemCategory.EQUIPMENT;
    }

    /**
     * ドロップ定義を演出へ渡す準備済み結果へ変換します。
     * 装備個体はここでは生成せず、回収確定時の重要 player-state mutation 内で生成します。
     *
     * @param item 生成対象ドロップ
     * @return 付与可能な準備済みドロップの future
     */
    private @NotNull CompletableFuture<PreparedDropGrant> prepareDropAsync(
        @NotNull ResolvedDropItem item
    ) {
        ItemCategory category = ItemCategory.fromApiValue(item.model().getCategory());
        if (category == ItemCategory.EQUIPMENT) {
            return CompletableFuture.completedFuture(PreparedDropGrant.equipment(item));
        }
        return CompletableFuture.completedFuture(PreparedDropGrant.stacked(item));
    }

    /**
     * 演出または非演出の完了時に、準備済みアイテムをインベントリへ確定付与します。
     *
     * @param recipient 受取プレイヤー
     * @param dropLocation 非容量系の取消・退出時に使用するドロップ位置
     * @param future 準備済みドロップ future
     * @param dropSource 通常スタック品の付与元
     * @param reservation 装備用の事前予約。通常スタック品では {@code null}
     */
    private void grantPreparedItem(
        @NotNull AstPlayer recipient,
        @NotNull Location dropLocation,
        @NotNull CompletableFuture<PreparedDropGrant> future,
        @NotNull String dropSource,
        @Nullable InventoryService.PreparedInstanceSlotReservation reservation
    ) {
        PreparedDropGrant prepared = joinPrepared(future);
        if (prepared == null) {
            releaseReservation(reservation);
            return;
        }
        if (!recipient.getBukkit().isOnline()) {
            releaseReservation(reservation);
            if (prepared.kind() == PreparedDropKind.STACKED) {
                dropPreparedItem(dropLocation, prepared);
            }
            return;
        }

        switch (prepared.kind()) {
            case STACKED -> grantStackedItem(recipient, prepared, dropSource);
            case EQUIPMENT -> grantPreparedInstance(recipient, prepared.item().model(), reservation);
        }
    }

    /**
     * 通常スタック品を付与し、容量不足の残数はワールドへ出さず破棄します。
     *
     * @param recipient 受取プレイヤー
     * @param prepared 準備済み通常スタック品
     * @param dropSource 付与元
     * @return 実際に付与できた数
     */
    private int grantStackedItem(
        @NotNull AstPlayer recipient,
        @NotNull PreparedDropGrant prepared,
        @NotNull String dropSource
    ) {
        return grantStackedItemDiscardingShortfall(
            recipient,
            prepared.item().model(),
            prepared.item().amount(),
            dropSource
        );
    }

    /**
     * 通常スタック品の付与結果を容量通知へ変換し、入りきらない残数を破棄します。
     *
     * @param recipient 受取プレイヤー
     * @param model 追加するアイテム定義
     * @param requested 追加希望数
     * @param dropSource 付与元
     * @return 実際に付与できた数
     */
    int grantStackedItemDiscardingShortfall(
        @NotNull AstPlayer recipient,
        @NotNull ItemModel model,
        int requested,
        @NotNull String dropSource
    ) {
        InventoryService.NormalInventoryGrantResult result = inventoryService.addItemToNormalInventoryWithCapacityResult(
            recipient,
            model,
            requested,
            dropSource
        );
        notifyInventoryCapacity(recipient, result);
        return Math.max(0, result.grantedAmount());
    }

    /**
     * 装備個体と予約済み inventory entry をローカルで作り、同じ player-state snapshot で確定します。
     * SQL ACK 前は Bukkit inventory を更新せず、保存失敗時は両方のキャッシュを操作前へ戻します。
     *
     * @param recipient 受取プレイヤー
     * @param model 装備ドロップ定義
     * @param reservation 事前予約した BAG slot
     * @return SQL ACK 完了後に true となる future
     */
    @NotNull CompletableFuture<Boolean> grantPreparedInstance(
        @NotNull AstPlayer recipient,
        @NotNull ItemModel model,
        @Nullable InventoryService.PreparedInstanceSlotReservation reservation
    ) {
        if (reservation == null) {
            return CompletableFuture.completedFuture(false);
        }

        UUID accountId = recipient.getAccount().getUuid();
        CompletableFuture<Integer> committed = inventoryService.executeCriticalPlayerMutation(accountId, () -> {
            InventoryService.InventoryStateSnapshot inventoryBefore = inventoryService.snapshotState(accountId);
            if (inventoryBefore == null) {
                throw new IllegalStateException("mob drop inventory state is unavailable: " + accountId);
            }
            Runnable equipmentRollback = itemService.captureEquipmentStateRollback(accountId);
            try {
                EquipmentInstance instance = itemService.createLocalEquipmentInstance(
                    model, accountId);
                UUID instanceId = instance == null
                    ? null
                    : parseUuidOrNull(instance.getEquipmentInstanceId());
                if (instanceId == null) {
                    throw new IllegalStateException(
                        "failed to create local mob drop equipment: " + model.getId());
                }

                InventoryService.PreparedInstanceReservationCompletion completion =
                    inventoryService.completePreparedInstanceReservationStateOnly(
                        accountId,
                        model,
                        InventoryInstanceType.EQUIPMENT,
                        instanceId,
                        reservation
                    );
                if (!completion.completed()) {
                    throw new IllegalStateException(
                        "mob drop slot reservation is no longer available: " + accountId);
                }
                return new InventorySaveCoordinator.CriticalMutation<>(
                    completion.remainingBagSlots(),
                    () -> {
                        inventoryService.restoreState(inventoryBefore);
                        equipmentRollback.run();
                    }
                );
            } catch (RuntimeException | Error failure) {
                inventoryService.restoreState(inventoryBefore);
                equipmentRollback.run();
                throw failure;
            }
        });

        committed.whenComplete((remainingBagSlots, failure) -> mainExecutor.execute(() -> {
            releaseReservation(reservation);
            if (failure != null) {
                Logger.error(LogId.E_5202, failure, model.getId());
                if (recipient.getBukkit().isOnline()) {
                    PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_5731);
                    GuiSound.DENY.play(recipient.getBukkit());
                }
                return;
            }
            if (recipient.getBukkit().isOnline()) {
                inventoryService.refreshNormalInventoryGrantUi(recipient);
                notifyInventoryCapacityAfterReservedInstance(recipient, remainingBagSlots);
            }
        }));
        return committed.thenApply(ignored -> true);
    }

    /**
     * 表示消失・会場終了で回収演出が取消されても、オンラインの確定受取人へ準備完了後に付与します。
     * オフライン時は予約を解除し、通常スタック品だけをワールドへ戻します。
     *
     * @param recipient 抽選時に確定した受取人
     * @param dropLocation world-drop fallback の位置
     * @param future 準備済みドロップ future
     * @param dropSource インベントリ付与元
     * @param reservation 装備用の事前予約。通常スタック品では {@code null}
     */
    private void handleCancelledPreparedItem(
        @NotNull AstPlayer recipient,
        @NotNull Location dropLocation,
        @NotNull CompletableFuture<PreparedDropGrant> future,
        @NotNull String dropSource,
        @Nullable InventoryService.PreparedInstanceSlotReservation reservation
    ) {
        future.thenAccept(prepared ->
            mainExecutor.execute(() -> {
                if (recipient.getBukkit().isOnline()) {
                    grantPreparedItem(recipient, dropLocation, CompletableFuture.completedFuture(prepared), dropSource, reservation);
                    return;
                }
                releaseReservation(reservation);
                if (prepared.kind() == PreparedDropKind.STACKED) {
                    dropPreparedItem(dropLocation, prepared);
                }
            })
        ).exceptionally(ex -> {
            releaseReservation(reservation);
            return null;
        });
    }

    /**
     * 通常スタック品の付与結果から、満杯または残り3枠の容量通知を送ります。
     *
     * @param recipient 受取プレイヤー
     * @param result state lock 内で確定した付与結果
     */
    private void notifyInventoryCapacity(
        @NotNull AstPlayer recipient,
        @NotNull InventoryService.NormalInventoryGrantResult result
    ) {
        if (result.hasShortfall() && result.remainingBagSlots() == 0) {
            notifyInventoryFullIfKnown(recipient, result.remainingBagSlots());
            return;
        }
        if (result.consumedNewBagSlot() && result.remainingBagSlots() == 3) {
            notifyInventoryLow(recipient, result.remainingBagSlots());
        }
    }

    /**
     * 予約済み個体の確定追加後、実際に残り3枠になった場合だけ容量低下を通知します。
     *
     * @param recipient 受取プレイヤー
     * @param remainingBagSlots state lock 内で確定した付与後の BAG 空き slot 数
     */
    private void notifyInventoryCapacityAfterReservedInstance(
        @NotNull AstPlayer recipient,
        int remainingBagSlots
    ) {
        if (remainingBagSlots == 3) {
            notifyInventoryLow(recipient, remainingBagSlots);
        }
    }

    /**
     * BAG が満杯であることを通知します。state 未登録を示す値では通知しません。
     *
     * @param recipient 受取プレイヤー
     * @param remainingBagSlots 判定時の残り BAG slot 数
     */
    private void notifyInventoryFullIfKnown(@NotNull AstPlayer recipient, int remainingBagSlots) {
        if (remainingBagSlots != 0) {
            return;
        }
        Player player = recipient.getBukkit();
        if (!player.isOnline()) {
            return;
        }
        PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_5241);
        GuiSound.DENY.play(player);
    }

    /**
     * BAG の空き枠が少なくなったことを通知します。
     *
     * @param recipient 受取プレイヤー
     * @param remainingBagSlots 通知する残り BAG slot 数
     */
    private void notifyInventoryLow(@NotNull AstPlayer recipient, int remainingBagSlots) {
        Player player = recipient.getBukkit();
        if (!player.isOnline()) {
            return;
        }
        PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_5244, remainingBagSlots);
        GuiSound.DENY.play(player);
    }

    /**
     * 個体生成に使用しなかった BAG slot 予約を安全に解除します。
     *
     * @param reservation 解除対象。通常スタック品では {@code null}
     */
    private void releaseReservation(@Nullable InventoryService.PreparedInstanceSlotReservation reservation) {
        if (reservation != null) {
            inventoryService.releasePreparedInstanceReservation(reservation);
        }
    }

    private int dropPreparedItem(@NotNull Location location, @NotNull PreparedDropGrant prepared) {
        return switch (prepared.kind()) {
            case STACKED -> dropStackedItem(location, prepared.item().model(), prepared.item().amount());
            case EQUIPMENT -> 0;
        };
    }

    private int dropStackedItem(@NotNull Location location, @NotNull ItemModel model, int amount) {
        World world = location.getWorld();
        if (world == null) {
            return 0;
        }

        int dropped = 0;
        int remaining = Math.max(0, amount);
        int maxStack = Math.max(1, model.getMaxStack());
        while (remaining > 0) {
            int stackAmount = Math.min(maxStack, remaining);
            ItemStack stack = itemStackFactory.create(model, stackAmount);
            world.dropItemNaturally(location, itemStackFactory.asDisplayStack(stack));
            dropped += stackAmount;
            remaining -= stackAmount;
        }
        return dropped;
    }

    private @Nullable PreparedDropGrant joinPrepared(@NotNull CompletableFuture<PreparedDropGrant> future) {
        try {
            return future.join();
        } catch (RuntimeException ex) {
            Logger.error(LogId.E_5202, ex, "mob_drop_prepare");
            return null;
        }
    }

    private @Nullable UUID parseUuidOrNull(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private enum PreparedDropKind {
        STACKED,
        EQUIPMENT
    }

    /**
     * 表示名を解決済みのドロップアイテム。
     *
     * @param model アイテムモデル
     * @param amount 数量
     * @param dropRate 設定上のドロップ確率（%）
     */
    private record ResolvedDropItem(@NotNull ItemModel model, int amount, double dropRate) {
        private ResolvedDropItem {
            amount = Math.max(1, amount);
            dropRate = Math.max(0.0D, Math.min(100.0D, dropRate));
        }
    }

    private record PreparedDropGrant(
        @NotNull PreparedDropKind kind,
        @NotNull ResolvedDropItem item
    ) {
        private static @NotNull PreparedDropGrant stacked(@NotNull ResolvedDropItem item) {
            return new PreparedDropGrant(PreparedDropKind.STACKED, item);
        }

        private static @NotNull PreparedDropGrant equipment(@NotNull ResolvedDropItem item) {
            return new PreparedDropGrant(PreparedDropKind.EQUIPMENT, item);
        }
    }
}
