package io.github.maaasu.astralRecord.shared.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * 統合版のメニューページを、同じチェストビューの上段へ表示します。
 * 表示枠の生成と内容の変更は Bukkit のメインスレッドで行います。
 */
public final class BedrockMenuInventory {
    private static final int DISPLAY_SIZE = 54;
    private static final Component TITLE = Component.text("AstralRecord メニュー", NamedTextColor.DARK_AQUA);

    private BedrockMenuInventory() {
    }

    /**
     * 統合版で同じチェスト内に表示できる論理ページの印です。
     * プレイヤーごとに用意し、下段を通常の所持品と同様に扱うチェスト型 GUI に指定します。
     */
    public interface Page extends InventoryHolder {
    }

    /**
     * 統合版の実表示枠から、現在表示している論理ページを取得します。
     *
     * @param inventory 実表示枠または通常のインベントリ
     * @return 論理ページ。実表示枠以外は入力をそのまま返します
     */
    public static @Nullable Inventory page(@Nullable Inventory inventory) {
        return inventory != null && inventory.getHolder(false) instanceof DisplayHolder display ? display.page : inventory;
    }

    /**
     * 表示中の論理ページの holder を取得します。
     *
     * @param inventory 実表示枠または通常のインベントリ
     * @return 論理ページまたは通常のインベントリの holder。取得対象がなければ null
     */
    public static @Nullable InventoryHolder holder(@Nullable Inventory inventory) {
        if (inventory == null) {
            return null;
        }
        InventoryHolder holder = inventory.getHolder();
        return holder instanceof DisplayHolder display ? display.page.getHolder() : holder;
    }

    /**
     * スナップショット指定を保ち、表示中の論理ページの holder を取得します。
     *
     * @param inventory 実表示枠または通常のインベントリ
     * @param useSnapshot Bukkit の holder スナップショットを取得するか
     * @return 論理ページまたは通常のインベントリの holder。取得対象がなければ null
     */
    public static @Nullable InventoryHolder holder(@Nullable Inventory inventory, boolean useSnapshot) {
        if (inventory == null) {
            return null;
        }
        InventoryHolder holder = inventory.getHolder(useSnapshot);
        return holder instanceof DisplayHolder display ? display.page.getHolder(useSnapshot) : holder;
    }

    /**
     * 指定ページが実際に表示されている間だけ、描画先となる上段を取得します。
     * 非同期処理の完了後に描画する場合は、要求時の論理ページを渡します。
     *
     * @param player 対象プレイヤー
     * @param inventory 表示を確認する論理ページまたは上段
     * @return 実際の上段。別のページを表示中の場合やページが null の場合は null
     */
    public static @Nullable Inventory displayed(@NotNull Player player, @Nullable Inventory inventory) {
        if (inventory == null) {
            return null;
        }
        Inventory displayed = player.getOpenInventory().getTopInventory();
        return displayed == inventory || page(displayed) == inventory ? displayed : null;
    }

    /**
     * 一人のプレイヤーの今回の表示用に枠を新規作成し、最初の論理ページを描画します。
     *
     * @param page 同一ビュー内表示に対応する最初の論理ページ
     * @return ページが描画された実表示枠
     */
    static @NotNull Inventory createDisplay(@NotNull Inventory page) {
        DisplayHolder display = new DisplayHolder(page);
        Inventory inventory = Bukkit.createInventory(display, DISPLAY_SIZE, TITLE);
        display.inventory = inventory;
        copyContents(page, inventory);
        return inventory;
    }

    /**
     * 遷移元が実表示枠ならその場でページを切り替え、表示中の内容を前の論理ページに保存します。
     * 同じ論理ページが指定された場合は現在の描画を保ちます。別ページへ移る際にカーソル上の
     * アイテムがある場合は、呼び出し元で通常の close によるカーソル返却を行います。
     *
     * @param player 対象プレイヤー
     * @param source 継続して開かれている上段
     * @param target 同一ビュー内表示に対応する論理ページ
     * @return 遷移元の枠で表示を処理した場合は true
     */
    static boolean changePage(@NotNull Player player, @NotNull Inventory source, @NotNull Inventory target) {
        if (!(source.getHolder() instanceof DisplayHolder display)) {
            return false;
        }
        Inventory previous = display.page;
        if (previous == target) {
            return true;
        }
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && !cursor.getType().isAir()) {
            return false;
        }
        copyContents(source, previous);
        copyContents(target, source);
        display.page = target;
        Bukkit.getPluginManager().callEvent(new BedrockMenuPageChangeEvent(player, source, previous));
        return true;
    }

    /**
     * 実表示枠を閉じた時点の内容を、表示していた論理ページに保存します。
     *
     * @param inventory Bukkit の close イベントが示す上段
     */
    public static void saveDisplayedContents(@NotNull Inventory inventory) {
        if (inventory.getHolder(false) instanceof DisplayHolder display) {
            copyContents(inventory, display.page);
        }
    }

    /**
     * 渡し先の枠数に合わせて内容を複製し、空き枠や余剰枠も上書きします。
     *
     * @param source 複製元
     * @param destination 複製先
     */
    private static void copyContents(@NotNull Inventory source, @NotNull Inventory destination) {
        ItemStack[] items = Arrays.copyOf(source.getContents(), destination.getSize());
        for (int slot = 0; slot < items.length; slot++) {
            if (items[slot] != null) {
                items[slot] = items[slot].clone();
            }
        }
        destination.setContents(items);
    }

    /** 開いている一つのビューに、現在の論理ページを関連付けます。 */
    private static final class DisplayHolder implements InventoryHolder {
        private Inventory inventory;
        private volatile Inventory page;

        /** @param page 最初に描画する論理ページ */
        private DisplayHolder(@NotNull Inventory page) {
            this.page = page;
        }

        /** @return この holder が所属する実表示枠 */
        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }
}
