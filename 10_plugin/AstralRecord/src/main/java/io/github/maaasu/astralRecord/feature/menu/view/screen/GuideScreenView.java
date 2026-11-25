package io.github.maaasu.astralRecord.feature.menu.view.screen;

import io.github.maaasu.astralRecord.feature.currency.model.GoldDenomination;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideStep;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.guide.service.GuideCompletionRewardService;
import io.github.maaasu.astralRecord.feature.item.view.ItemLoreReference;
import io.github.maaasu.astralRecord.feature.menu.view.MenuInventoryHolder;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import io.github.maaasu.astralRecord.shared.gui.GuiResourcePackIcons;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** チャプター一覧と詳細の表示を担当します。 */
public final class GuideScreenView extends BaseMenuScreenView {
    public static final int REWARD_SLOT = 51;
    public static final int TUTORIAL_ACTION_SLOT = 22;
    public static final int ALL_GUIDES_SLOT = 45;
    public static final int FIRST_CHAPTER_SLOT = 20;
    public static final String CHAPTER_LIST = "$chapters";
    public static final String TUTORIAL_PREFIX = "$tutorial:";
    public static final String TUTORIAL_LOADING = TUTORIAL_PREFIX + "loading";
    public static final String TUTORIAL_LOAD_FAILED = TUTORIAL_PREFIX + "load_failed";
    public static final String TUTORIAL_UNAVAILABLE = TUTORIAL_PREFIX + "unavailable";
    public static final String TUTORIAL_COMPLETE = TUTORIAL_PREFIX + "complete";

    private static final String CHAPTER_TITLE = "グラスボアを1体倒そう";
    private static final int SUMMARY_SLOT = 4;
    private static final int FIRST_STEP_SLOT = 28;

    /** 第1章専用パネル以降の、ガイドマスターに沿って表示する章です。 */
    public enum DetailChapter {
        SECOND(2, GuideEntry.SECOND_CHAPTER_ID, 24),
        THIRD(3, GuideEntry.THIRD_CHAPTER_ID, 31);

        private final int number;
        private final String guideId;
        private final int listSlot;
        private final String contentPrefix;

        /** 章の表示番号、マスター ID、一覧内のスロットを保持します。 */
        DetailChapter(int number, String guideId, int listSlot) {
            this.number = number;
            this.guideId = guideId;
            this.listSlot = listSlot;
            this.contentPrefix = "$chapter" + number + ":";
        }

        /** @return 画面に表示する章番号 */
        public int number() {
            return number;
        }

        /** @return 章のガイドマスター ID */
        public String guideId() {
            return guideId;
        }

        /** @return 手順が変わっても同じ章として扱う履歴用 ID */
        public String navigationContentId() {
            return contentPrefix;
        }

        /** @return 章一覧で該当するボタンの物理スロット */
        public int listSlot() {
            return listSlot;
        }

        /**
         * 次の手順を含む画面 ID を返します。
         * @param next 次の手順。章完了時は null
         * @return この章と手順、または章完了を表す画面 ID
         */
        public String contentId(@Nullable GuideStep next) {
            return contentPrefix + (next == null ? "complete" : next.id());
        }

        /**
         * 画面 ID が第2章または第3章の詳細を表すか判定します。
         * @param contentId 表示中の画面 ID
         * @return 対応する章。該当しない場合は null
         */
        public static @Nullable DetailChapter fromContentId(@Nullable String contentId) {
            if (contentId == null) return null;
            for (DetailChapter chapter : values()) {
                if (contentId.startsWith(chapter.contentPrefix)) return chapter;
            }
            return null;
        }

        /**
         * 章一覧のスロットから詳細画面の章を特定します。
         * @param slot クリックした物理スロット
         * @return 対応する章。該当しない場合は null
         */
        public static @Nullable DetailChapter fromListSlot(int slot) {
            for (DetailChapter chapter : values()) {
                if (slot == chapter.listSlot) return chapter;
            }
            return null;
        }
    }

    public static @NotNull String title(boolean overview, @NotNull String contentId, int completed, @Nullable GuideEntry chapter) {
        if (completed < 0) return overview ? "チャプター一覧" : "第1章";
        if (overview) return "第1章 " + CHAPTER_TITLE + " " + completed + "/6";
        if (TUTORIAL_COMPLETE.equals(contentId)) return "第1章 6/6 チャプター完了";
        for (int i = 0; chapter != null && i < chapter.steps().size(); i++) {
            if (contentId.equals(TUTORIAL_PREFIX + chapter.steps().get(i).id())) {
                return "第1章 " + completed + "/6 ▶ " + (i + 1) + " " + stepLabel(contentId);
            }
        }
        return "第1章";
    }

    private static String stepLabel(String contentId) {
        return switch (contentId) {
            case TUTORIAL_PREFIX + "open_menu" -> "メニューを開く";
            case TUTORIAL_PREFIX + "receive_welcome_mail" -> "メールを開く";
            case TUTORIAL_PREFIX + "open_initial_bundle" -> "支給箱を開ける";
            case TUTORIAL_PREFIX + "buy_starter_weapon" -> "ミナで武器を買う";
            case TUTORIAL_PREFIX + "equip_starter_weapon" -> "武器を装備する";
            case TUTORIAL_PREFIX + "defeat_grassboar" -> "グラスボアを倒す";
            default -> "進行を確認";
        };
    }

    public void renderChapter(@NotNull Inventory inventory, boolean overview, @NotNull String contentId,
                              @Nullable GuideEntry chapter, @NotNull GuideService service, @Nullable UUID accountId,
                              int completed, @NotNull GuideCompletionRewardService rewards) {
        resetChapter(inventory);
        inventory.setItem(BACK_SLOT, backItem());
        if (completed < 0 || chapter == null) {
            inventory.setItem(TUTORIAL_ACTION_SLOT, action(contentId));
            return;
        }
        boolean complete = TUTORIAL_COMPLETE.equals(contentId);
        String status = complete ? "チャプター完了" : "達成した手順 " + completed + "/6";
        ItemStack book = GuiResourcePackIcons.apply(item(Material.KNOWLEDGE_BOOK,
            "第1章 " + CHAPTER_TITLE, NamedTextColor.GOLD, status,
            overview ? "選ぶと手順を表示" : "番号は手順の順番です"), "guide");

        inventory.setItem(overview ? TUTORIAL_ACTION_SLOT : SUMMARY_SLOT, book);
        if (!overview) {
            ItemStack actionIcon = action(contentId);
            chapter.steps().stream().filter(step -> contentId.equals(TUTORIAL_PREFIX + step.id())).findFirst()
                .ifPresent(step -> applyStepDetails(actionIcon, step, service));
            inventory.setItem(TUTORIAL_ACTION_SLOT, actionIcon);
            inventory.setItem(ALL_GUIDES_SLOT, GuiResourcePackIcons.apply(item(
                Material.KNOWLEDGE_BOOK, "チャプター一覧", NamedTextColor.AQUA, "一覧に戻る"), "guide"));
            for (int i = 0; i < chapter.steps().size(); i++) {
                GuideStep step = chapter.steps().get(i);
                boolean done = service.isStepCompleted(accountId, chapter.id(), step.id());
                boolean current = contentId.equals(TUTORIAL_PREFIX + step.id());
                String state = done ? "✓ 完了" : current ? "▶ 現在" : "◇ 今後";
                String label = stepLabel(TUTORIAL_PREFIX + step.id());
                ItemStack marker = item(done ? Material.LIME_DYE : current ? Material.NETHER_STAR : Material.GRAY_DYE,
                    state + " " + (i + 1) + ". " + label,
                    done ? NamedTextColor.GREEN : current ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                    current ? "選ぶと次の操作へ" : done ? "達成済みの手順" : "このあと行う手順");
                marker.setAmount(i + 1);
                inventory.setItem(FIRST_STEP_SLOT + i, marker);
            }
        }
        drawReward(inventory, REWARD_SLOT, chapter, service, accountId, rewards);
    }

    /**
     * 第1章、第2章と解放済みの第3章を一覧に描画します。
     * @param inventory 一覧インベントリ
     * @param first 第1章
     * @param second 第2章
     * @param third 第3章。未解放または定義なしの場合は null
     * @param service 保存済み手順と参照テキストを解決するサービス
     * @param accountId 表示対象のアカウント ID
     * @param rewards 保存済みの章報酬状態
     */
    public void renderChapterList(Inventory inventory, GuideEntry first, GuideEntry second,
                                  @Nullable GuideEntry third, GuideService service, UUID accountId,
                                  GuideCompletionRewardService rewards) {
        resetChapter(inventory);
        inventory.setItem(BACK_SLOT, backItem());
        inventory.setItem(FIRST_CHAPTER_SLOT, chapterBook(1, first, service, accountId, "選ぶと手順を表示"));
        drawReward(inventory, rewardListSlot(FIRST_CHAPTER_SLOT), first, service, accountId, rewards);
        inventory.setItem(DetailChapter.SECOND.listSlot(), chapterBook(DetailChapter.SECOND.number(),
            second, service, accountId, "選ぶと手順を表示"));
        drawReward(inventory, rewardListSlot(DetailChapter.SECOND.listSlot()), second, service, accountId, rewards);
        if (third != null) {
            inventory.setItem(DetailChapter.THIRD.listSlot(), chapterBook(DetailChapter.THIRD.number(),
                third, service, accountId, "選ぶと手順を表示"));
            drawReward(inventory, rewardListSlot(DetailChapter.THIRD.listSlot()), third, service, accountId, rewards);
        }
    }

    /**
     * 章の詳細と、その時点の案内アクションを描画します。
     * @param inventory 詳細インベントリ
     * @param number 表示する章番号
     * @param chapter 表示するガイドマスター
     * @param service 保存済み手順と参照テキストを解決するサービス
     * @param accountId 表示対象のアカウント ID
     * @param next 次の手順。完了時は null
     * @param rewards 保存済みの章報酬状態
     */
    public void renderChapterDetail(Inventory inventory, int number, GuideEntry chapter, GuideService service,
                                    UUID accountId, @Nullable GuideStep next, GuideCompletionRewardService rewards) {
        resetChapter(inventory);
        inventory.setItem(BACK_SLOT, backItem());
        inventory.setItem(ALL_GUIDES_SLOT, GuiResourcePackIcons.apply(item(
            Material.KNOWLEDGE_BOOK, "チャプター一覧", NamedTextColor.AQUA, "一覧に戻る"), "guide"));
        inventory.setItem(SUMMARY_SLOT, chapterBook(number, chapter, service, accountId, null));
        if (next == null) {
            inventory.setItem(TUTORIAL_ACTION_SLOT, item(Material.EMERALD, "チャプター完了", NamedTextColor.GREEN));
        } else {
            inventory.setItem(TUTORIAL_ACTION_SLOT, createItem(Material.COMPASS,
                ColorCodeUtil.toComponent(service.resolveText(next.text()), "次の手順", NamedTextColor.GOLD),
                stepDetails(next, service)));
        }
        for (int i = 0; i < chapter.steps().size(); i++) {
            GuideStep step = chapter.steps().get(i);
            boolean done = service.isStepCompleted(accountId, chapter.id(), step.id());
            boolean current = step.equals(next);
            String state = done ? "✓ 完了" : current ? "▶ 現在" : "◇ 今後";
            String label = ColorCodeUtil.toPlainText(service.resolveText(step.text()), "手順");
            ItemStack marker = item(done ? Material.LIME_DYE : current ? Material.NETHER_STAR : Material.GRAY_DYE,
                state + " " + (i + 1) + ". " + label,
                done ? NamedTextColor.GREEN : current ? NamedTextColor.GOLD : NamedTextColor.GRAY);
            marker.setAmount(i + 1);
            inventory.setItem(FIRST_STEP_SLOT + i, marker);
        }
        drawReward(inventory, REWARD_SLOT, chapter, service, accountId, rewards);
    }

    private List<Component> stepDetails(GuideStep step, GuideService service) {
        List<Component> details = new ArrayList<>();
        for (String line : step.details()) details.add(service.resolveGuiText(line, NamedTextColor.GRAY));
        if (step.action() != null && !step.action().description().isBlank()) {
            details.add(service.resolveGuiText(step.action().description(), NamedTextColor.AQUA));
        }
        return details;
    }

    private void applyStepDetails(ItemStack icon, GuideStep step, GuideService service) {
        List<Component> details = stepDetails(step, service);
        if (details.isEmpty()) return;
        ItemMeta meta = icon.getItemMeta();
        if (meta == null) return;
        meta.lore(details.stream().map(GuiItems::noItalic).toList());
        icon.setItemMeta(meta);
    }

    /** 章名、マスターの説明と保存済みの進行度を一覧と詳細で共通表示します。 */
    private ItemStack chapterBook(int number, GuideEntry chapter, GuideService service, UUID accountId,
                                  @Nullable String hint) {
        String chapterName = ColorCodeUtil.toPlainText(service.resolveText(chapter.title()), "チャプター");
        int completed = service.completedStepCount(accountId, chapter);
        int total = chapter.steps().size();
        List<Component> lore = new ArrayList<>();
        if (chapter.summary() != null && !chapter.summary().isBlank()) {
            lore.add(service.resolveGuiText(chapter.summary(), NamedTextColor.GRAY));
        }
        lore.add(Component.text(completed == total ? "チャプター完了" : "達成した手順 " + completed + "/" + total,
            completed == total ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        if (hint != null) lore.add(Component.text(hint, NamedTextColor.GRAY));
        Material icon = MaterialNameResolver.match(chapter.iconMaterial());
        return createItem(icon == null ? Material.WRITABLE_BOOK : icon,
            Component.text("第" + number + "章 " + chapterName, NamedTextColor.GOLD, TextDecoration.BOLD), lore);
    }

    private void resetChapter(Inventory inventory) {
        inventory.clear();
        if (inventory.getHolder() instanceof MenuInventoryHolder holder) {
            holder.displayedGuideRewards().clear();
        }
    }

    /** 達成前から報酬の内容を表示し、保存済みの達成状態に応じて請求を案内します。 */
    public void drawReward(Inventory inventory, int slot, GuideEntry chapter, GuideService service,
                           @Nullable UUID accountId, GuideCompletionRewardService rewards) {
        if (inventory.getHolder() instanceof MenuInventoryHolder holder) {
            if (chapter.rewards().configured()) {
                holder.displayedGuideRewards().put(chapter.id(), chapter.rewards());
            } else {
                holder.displayedGuideRewards().remove(chapter.id());
            }
        }
        if (!chapter.rewards().configured()) {
            inventory.setItem(slot, null);
            return;
        }
        var status = accountId == null ? null : rewards.getCachedStatus(accountId, chapter.id());
        boolean claimed = status != null && status.claimed();
        boolean claimable = rewards.canClaim(accountId, chapter.id());
        boolean complete = service.isGuideCompleted(accountId, chapter);
        List<Component> lore = new ArrayList<>();
        if (chapter.rewards().gold() > 0) {
            lore.add(ItemLoreReference.name(GoldDenomination.GOLD.itemId(),
                Component.text(chapter.rewards().gold() + " ゴールド", NamedTextColor.GOLD)));
        }
        for (var entry : chapter.rewards().items()) {
            lore.add(service.resolveGuiText("{item:" + entry.itemId() + "}", NamedTextColor.WHITE)
                .append(Component.text(" ×" + entry.amount(), NamedTextColor.GRAY)));
        }
        lore.add(Component.empty());
        String statusText;
        if (claimed) {
            statusText = "受取済み";
        } else if (claimable) {
            statusText = "選ぶと報酬がメールに届きます";
        } else if (!complete) {
            statusText = "チャプター完了後に受け取れます";
        } else if (status == null) {
            statusText = "受取状況は未確認です。画面を開き直すと再確認できます";
        } else {
            statusText = "現在この報酬を受け取れません";
        }
        lore.add(Component.text(statusText, claimable ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        inventory.setItem(slot, createItem(Material.CHEST,
            Component.text(claimable ? "達成報酬を受け取る" : "達成報酬", NamedTextColor.GOLD, TextDecoration.BOLD), lore));
    }

    private static int rewardListSlot(int chapterSlot) {
        return chapterSlot + 9;
    }

    /** クリックされた表示枠に対応する報酬のガイド ID を返します。 */
    public static @Nullable String rewardGuideId(int slot, @Nullable String contentId) {
        if (CHAPTER_LIST.equals(contentId)) {
            if (slot == rewardListSlot(FIRST_CHAPTER_SLOT)) return GuideEntry.FIRST_CHAPTER_ID;
            DetailChapter chapter = DetailChapter.fromListSlot(slot - 9);
            return chapter == null ? null : chapter.guideId();
        }
        if (slot != REWARD_SLOT || TUTORIAL_LOADING.equals(contentId) || TUTORIAL_LOAD_FAILED.equals(contentId)
            || TUTORIAL_UNAVAILABLE.equals(contentId)) return null;
        DetailChapter chapter = DetailChapter.fromContentId(contentId);
        return chapter == null ? GuideEntry.FIRST_CHAPTER_ID : chapter.guideId();
    }

    /**
     * Java版パネルのボタン名や帯を、対応する操作スロットに割り当てます。
     *
     * @param rawSlot 選択されたスロット番号
     * @param contentId 表示中の手順。章一覧の場合は {@code null}
     * @return 対応する操作スロット番号。割り当てがない場合は元の番号
     */
    public static int panelControlSlot(int rawSlot, @Nullable String contentId) {
        if (rawSlot < 0 || rawSlot >= SIZE || CHAPTER_LIST.equals(contentId)
            || DetailChapter.fromContentId(contentId) != null) return rawSlot;
        boolean overview = contentId == null;
        if (!overview && (TUTORIAL_LOADING.equals(contentId) || TUTORIAL_LOAD_FAILED.equals(contentId)
            || TUTORIAL_UNAVAILABLE.equals(contentId))) return rawSlot;
        int row = rawSlot / 9;
        int column = rawSlot % 9;
        if (column >= 1 && column <= 7 && (overview ? row <= 3 : row == 2)) return TUTORIAL_ACTION_SLOT;
        if (rawSlot == 50) return BACK_SLOT;
        if (!overview && rawSlot == 46) return ALL_GUIDES_SLOT;
        return rawSlot;
    }

    public static boolean isCurrentStepSlot(int slot, @Nullable GuideEntry chapter, @NotNull String contentId) {
        int index = slot - FIRST_STEP_SLOT;
        return chapter != null && index >= 0 && index < chapter.steps().size()
            && contentId.equals(TUTORIAL_PREFIX + chapter.steps().get(index).id());
    }

    /**
     * 章詳細の選択枠が現在の手順を指しているか判定します。
     * @param slot 選択されたスロット番号
     * @param chapter 表示中のガイドマスター
     * @param next 現在の手順
     * @return 現在の手順を表示する枠の場合 true
     */
    public static boolean isDetailStepSlot(int slot, GuideEntry chapter, GuideStep next) {
        int index = chapter.steps().indexOf(next);
        return index >= 0 && slot == FIRST_STEP_SLOT + index;
    }

    private @NotNull ItemStack action(@NotNull String contentId) {
        return switch (contentId) {
            case TUTORIAL_PREFIX + "open_menu" -> item(Material.COMPASS, "メニューを開く", NamedTextColor.GOLD,
                "案内具で開く画面へ移動");
            case TUTORIAL_PREFIX + "receive_welcome_mail" -> item(Material.PAPER, "メールを開く", NamedTextColor.GOLD,
                "「初ログイン記念の贈り物」を", "選んで受け取ろう");
            case TUTORIAL_PREFIX + "open_initial_bundle" -> item(Material.BUNDLE, "支給箱を開ける", NamedTextColor.GOLD,
                "持ち物の初ログインバンドルを", "ホットバーに入れて手に持とう", "画面を閉じて使うと開封");
            case TUTORIAL_PREFIX + "buy_starter_weapon" -> item(Material.GOLD_INGOT, "雑貨商ミナへ", NamedTextColor.GOLD,
                "選ぶとミナの場所を表示", "簡素な武器は20ゴールド");
            case TUTORIAL_PREFIX + "equip_starter_weapon" -> item(Material.WOODEN_SWORD, "装備を開く", NamedTextColor.GOLD,
                "下のバッグにある", "「簡素な武器」を選ぼう");
            case TUTORIAL_PREFIX + "defeat_grassboar" -> item(Material.STONE_SWORD, "グラスボアの場所", NamedTextColor.GOLD,
                "選ぶと狩り場を案内", "グラスボアを1体倒そう");
            case TUTORIAL_COMPLETE -> item(Material.EMERALD, "チャプター完了", NamedTextColor.GREEN,
                "第1章の6手順を達成しました");
            case TUTORIAL_LOADING -> item(Material.CLOCK, "読み込み中", NamedTextColor.GRAY, "進行を確認しています");
            case TUTORIAL_LOAD_FAILED -> item(Material.PAPER, "読み込みに失敗", NamedTextColor.RED, "選ぶと再読み込み");
            default -> item(Material.BOOK, "第1章を表示できません", NamedTextColor.GRAY, "案内データを確認できません");
        };
    }

    private @NotNull ItemStack item(Material material, String title, NamedTextColor color, String... lore) {
        return createItem(material, Component.text(title, color, TextDecoration.BOLD),
            Arrays.stream(lore).<Component>map(line -> Component.text(line, NamedTextColor.GRAY)).toList());
    }
}
