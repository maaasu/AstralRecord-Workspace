package io.github.maaasu.astralRecord.feature.mail.gui;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.RewardDisplayFormatter;
import io.github.maaasu.astralRecord.feature.mail.model.MailEntry;
import io.github.maaasu.astralRecord.feature.mail.model.MailFilter;
import io.github.maaasu.astralRecord.feature.mail.model.MailReward;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.gui.BedrockMenuInventory;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import io.github.maaasu.astralRecord.shared.gui.HeadTextureItemStackSupport;
import io.github.maaasu.astralRecord.shared.gui.hotbar.HotbarShortcutGuiHolder;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationDestination;
import io.github.maaasu.astralRecord.shared.gui.paging.PagedGuiView;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * メール一覧 GUI を描画します。
 */
public final class MailGuiView {
    public static final int SIZE = PagedGuiView.SIZE;
    public static final int CONTENT_SLOT_COUNT = PagedGuiView.CONTENT_SLOT_COUNT;
    public static final int PREVIOUS_SLOT = PagedGuiView.PREVIOUS_SLOT;
    public static final int BACK_SLOT = PagedGuiView.BACK_SLOT;
    public static final int NEXT_SLOT = PagedGuiView.NEXT_SLOT;
    public static final int FILTER_SLOT = 47;

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

    private final PagedGuiView pagedGuiView = new PagedGuiView();
    private final NamespacedKey mailIdKey;
    private final ItemService itemService;

    public MailGuiView(@NotNull AstralRecord plugin, @NotNull ItemService itemService) {
        this.mailIdKey = new NamespacedKey(plugin, "mail_id");
        this.itemService = itemService;
    }

    /**
     * メール一覧の指定ページをメインスレッドで開きます。
     *
     * @param player 表示先のプレイヤー
     * @param mails フィルター適用後のメール全件
     * @param filter 現在のフィルター
     * @param pageIndex 表示するページ番号（0始まり）
     */
    public void open(
        @NotNull Player player,
        @NotNull List<MailEntry> mails,
        @NotNull MailFilter filter,
        int pageIndex
    ) {
        int normalizedPage = pagedGuiView.normalizePage(pageIndex, mails.size());
        int totalPages = pagedGuiView.totalPages(mails.size());
        Inventory inventory = Bukkit.createInventory(
            new Holder(normalizedPage, filter, List.copyOf(mails)),
            SIZE,
            PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_7303.getId(),
                Integer.toString(normalizedPage + 1), Integer.toString(totalPages)).color(NamedTextColor.AQUA)
        );
        render(inventory, mails, filter, normalizedPage);
        io.github.maaasu.astralRecord.shared.gui.GuiOpenSupport.open(player, inventory);
    }

    public boolean isInventory(@Nullable Inventory inventory) {
        return BedrockMenuInventory.holder(inventory) instanceof Holder;
    }

    public int getPageIndex(@Nullable Inventory inventory) {
        if (BedrockMenuInventory.holder(inventory) instanceof Holder holder) {
            return holder.pageIndex();
        }
        return 0;
    }

    public @NotNull MailFilter getFilter(@Nullable Inventory inventory) {
        if (BedrockMenuInventory.holder(inventory) instanceof Holder holder) {
            return holder.filter();
        }
        return MailFilter.ALL;
    }

    public @NotNull List<MailEntry> getMails(@Nullable Inventory inventory) {
        if (BedrockMenuInventory.holder(inventory) instanceof Holder holder) {
            return holder.mails();
        }
        return List.of();
    }

    public @Nullable String getMailId(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType() == Material.AIR || !itemStack.hasItemMeta()) {
            return null;
        }
        return itemStack.getItemMeta().getPersistentDataContainer().get(mailIdKey, PersistentDataType.STRING);
    }

    public boolean hasPreviousPage(int pageIndex) {
        return pagedGuiView.hasPreviousPage(pageIndex);
    }

    public boolean hasNextPage(@NotNull List<MailEntry> mails, int pageIndex) {
        return pagedGuiView.hasNextPage(pageIndex, mails.size());
    }

    /**
     * メール全件を保持したまま、表示ページの最大45件だけアイコンと説明文を生成します。
     *
     * @param inventory 主スレッドで更新する描画先
     * @param mails フィルター適用後のメール全件
     * @param filter 現在のフィルター
     * @param pageIndex 補正済みページ番号
     */
    private void render(
        @NotNull Inventory inventory,
        @NotNull List<MailEntry> mails,
        @NotNull MailFilter filter,
        int pageIndex
    ) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        pagedGuiView.render(inventory, mails, pageIndex, mail -> createMailItem(mail, now));
        inventory.setItem(FILTER_SLOT, createFilterItem(filter));
    }

    /**
     * メール一覧の表示アイテムを作ります。ヘッドのテクスチャはメール指定値を優先し、
     * 省略時は添付アイテムのマスタから補います。
     *
     * @param mail 表示するメール
     * @param now メール API と同じ UTC の基準日時
     * @return 一覧用アイテム
     */
    private @NotNull ItemStack createMailItem(@NotNull MailEntry mail, @NotNull LocalDateTime now) {
        Material material = Material.matchMaterial(mail.icon());
        if (material == null || !material.isItem()) {
            material = Material.PAPER;
        }
        ItemStack itemStack = new ItemStack(material);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) {
            return itemStack;
        }

        String title = ColorCodeUtil.toPlainText(mail.title(), "");
        Component name = mail.read() ? Component.text(title, NamedTextColor.GRAY)
            : Component.text(title, NamedTextColor.GOLD, TextDecoration.BOLD);
        meta.displayName(GuiItems.noItalic(name));
        meta.lore(createMailLore(mail, now, itemService::findLoadedById).stream().map(GuiItems::noItalic).toList());
        meta.getPersistentDataContainer().set(mailIdKey, PersistentDataType.STRING, mail.id());
        meta.addItemFlags(ItemFlag.values());
        if (!mail.read()) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        }
        itemStack.setItemMeta(meta);
        if (material == Material.PLAYER_HEAD && !HeadTextureItemStackSupport.apply(itemStack, mail.iconTexture())) {
            for (var reward : mail.rewards()) {
                ItemModel model = itemService.findLoadedById(reward.itemId());
                if (model != null && "PLAYER_HEAD".equalsIgnoreCase(model.getIcon())
                    && HeadTextureItemStackSupport.apply(itemStack, model.getIconTexture())) {
                    break;
                }
            }
        }
        return SkillLore.style(itemStack, null);
    }

    /**
     * 一覧アイテムの説明文をスキル GUI の書式で組み立てます。
     *
     * @param mail 表示するメール
     * @param now メール API と同じ UTC の基準日時
     * @param findItem 読み込み済みの添付アイテム定義を調べる関数
     * @return 整形済みの説明行
     */
    static @NotNull List<Component> createMailLore(
        @NotNull MailEntry mail, @NotNull LocalDateTime now, @NotNull Function<String, ItemModel> findItem
    ) {
        List<Component> lore = new ArrayList<>();
        SkillLore.section(lore, label(PlayerMsgId.P_7305), NamedTextColor.AQUA);
        Component state = mail.read() ? Component.text(MailFilter.READ.getDisplayNameJa(), NamedTextColor.DARK_GRAY)
            : SkillLore.value(MailFilter.UNREAD.getDisplayNameJa());
        lore.add(SkillLore.row(label(PlayerMsgId.P_7306), state));
        lore.add(SkillLore.row(label(PlayerMsgId.P_7307), Component.text(DATE_FORMATTER.format(mail.publishFrom()))));
        if (mail.publishTo() != null) {
            Component deadline = Component.text(DATE_FORMATTER.format(mail.publishTo()));
            if (!mail.publishTo().isAfter(now.plusDays(3))) {
                deadline = deadline.color(NamedTextColor.RED);
            }
            lore.add(SkillLore.row(label(PlayerMsgId.P_7308), deadline));
        }

        if (!ColorCodeUtil.toPlainText(mail.body(), "").isBlank()) {
            lore.add(Component.empty());
            SkillLore.section(lore, label(PlayerMsgId.P_7309), NamedTextColor.GOLD);
            for (String line : mail.body().split("\\R")) {
                Component body = ColorCodeUtil.toComponent(line, "");
                lore.add(body.equals(Component.empty()) ? body : SkillLore.body(body));
            }
        }
        if (!mail.rewards().isEmpty() || mail.currencyClaimed()) {
            lore.add(Component.empty());
            SkillLore.section(lore, label(PlayerMsgId.P_7310), NamedTextColor.GREEN);
            for (MailReward reward : mail.rewards()) {
                boolean received = mail.read() && mail.receiveOnRead() && reward.amount() > 0;
                lore.add(createRewardRow(reward, findItem.apply(reward.itemId()), received));
            }
            if (mail.currencyClaimed()) {
                lore.add(SkillLore.note(label(PlayerMsgId.P_7320)));
            }
        }

        lore.add(Component.empty());
        SkillLore.section(lore, label(PlayerMsgId.P_7311), NamedTextColor.GRAY);
        boolean grantsOnRead = mail.receiveOnRead() && !mail.rewards().isEmpty();
        lore.add(SkillLore.note(label(grantsOnRead ? PlayerMsgId.P_7313 : PlayerMsgId.P_7312)));
        lore.add(SkillLore.note(label(PlayerMsgId.P_7314)));
        return SkillLore.finish(lore);
    }

    /**
     * 共通フォーマッターの名称と数量を、素材字形を持つ1行に組み直します。
     *
     * @param reward 添付報酬
     * @param model 読み込み済みの報酬定義。未解決時は汎用名で表示する
     * @param received この報酬を受け取り済みか
     * @return 素材字形の情報を持つ説明行
     */
    private static @NotNull Component createRewardRow(
        @NotNull MailReward reward, @Nullable ItemModel model, boolean received
    ) {
        Component bullet = RewardDisplayFormatter.rewardBullet(model, label(PlayerMsgId.P_7315), reward.amount());
        // 先頭の箇条書きと名前側のアイテム参照を外し、素材行側だけで字形を選びます。
        Component value = Component.empty().children(bullet.children().stream().map(part -> part.insertion(null)).toList());
        if (received) {
            value = value.append(Component.text(label(PlayerMsgId.P_7316), NamedTextColor.GREEN));
        }
        return SkillLore.materialRow(reward.itemId(), "", value);
    }

    /**
     * 現在の選択を表示するメールフィルターアイテムを作ります。
     *
     * @param filter 選択中のフィルター
     * @return 装飾済みのフィルターアイテム
     */
    private @NotNull ItemStack createFilterItem(@NotNull MailFilter filter) {
        ItemStack itemStack = GuiItems.create(Material.HOPPER,
            Component.text(label(PlayerMsgId.P_7317), NamedTextColor.AQUA), createFilterLore(filter));
        return SkillLore.style(itemStack, null);
    }

    /**
     * 現在のフィルターと切り替え操作を同じ説明文に表示します。
     *
     * @param filter 選択中のフィルター
     * @return 整形済みの説明行
     */
    static @NotNull List<Component> createFilterLore(@NotNull MailFilter filter) {
        return SkillLore.finish(List.of(
            SkillLore.row(label(PlayerMsgId.P_7318), SkillLore.value(filter.getDisplayNameJa())),
            SkillLore.note(label(PlayerMsgId.P_7319))
        ));
    }

    /**
     * GUI 用の表示文をプレイヤーメッセージリソースから取得します。
     *
     * @param id 表示文の ID
     * @return 対応する表示文
     */
    private static @NotNull String label(@NotNull PlayerMsgId id) {
        return PlayerMsgResource.getMessage(id.getId());
    }

    public record Holder(
        int pageIndex,
        @NotNull MailFilter filter,
        @NotNull List<MailEntry> mails
    ) implements HotbarShortcutGuiHolder, BedrockMenuInventory.Page {
        /** @return 画面履歴に記録するメール一覧の表示情報 */
        @Override
        public @NotNull GuiNavigationDestination getNavigationDestination() {
            return new GuiNavigationDestination(Material.CHEST, label(PlayerMsgId.P_7304));
        }

        @Override
        public int getBackSlot() {
            return BACK_SLOT;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return Bukkit.createInventory(this, SIZE);
        }
    }
}
