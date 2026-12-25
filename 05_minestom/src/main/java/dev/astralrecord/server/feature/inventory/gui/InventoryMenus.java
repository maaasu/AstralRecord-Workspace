package dev.astralrecord.server.feature.inventory.gui;

import static dev.astralrecord.server.feature.inventory.gui.InventoryMenusLayout.*;
import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Slot;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.orb.OrbPayments;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.PlayerInventoryOverlay;
import dev.astralrecord.server.shared.gui.StatusSheetKit;
import dev.astralrecord.server.feature.world.stellaseed.StellaItemData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

public final class InventoryMenus {
    public record Data(
            InventoryStore.View view,
            MasterData.Snapshot masters,
            String language,
            String accountDisplayName) {
        Data(InventoryStore.View view, MasterData.Snapshot masters, String language) {
            this(view, masters, language, null);
        }
    }

    public sealed interface Change permits Move, ApplyPreset {}

    public record Move(Slot from, Slot to) implements Change {}

    public record ApplyPreset(UUID id) implements Change {}

    /** 保存が成功した場合、操作開始時の画面と保持枠が現在も一致するときだけ選択する。 */
    public record HeldSlotAfterSave(
            AbstractInventory screen, AbstractInventory page, byte previousSlot, byte targetSlot) {
        public void apply(Player player) {
            if (player.getOpenInventory() == screen
                    && BedrockInventoryBridge.page(screen) == page
                    && player.getHeldSlot() == previousSlot
                    && targetSlot != previousSlot) {
                player.setHeldItemSlot(targetSlot);
            }
        }
    }

    @FunctionalInterface
    public interface SelectHeldSlot {
        boolean select(Player player, byte slot);
    }

    @FunctionalInterface
    public interface Dispatch {
        void run(
                Player player,
                AbstractInventory expectedScreen,
                InventoryStore.View shown,
                Change change,
                HeldSlotAfterSave heldSlotAfterSave,
                Consumer<Data> render);
    }

    private enum Screen {
        MAIN,
        EQUIPMENT,
        PRESETS,
        CONFIRM
    }

    private static final Tag<String> PROJECTED = Tag.String("astralrecord.projected_item");
    private static final Tag<String> PROJECTED_INSTANCE = Tag.String("astralrecord.instance");
    private static final Tag<Boolean> NATIVE_BAG = Tag.Boolean("astralrecord.bag_display");
    private static final String EMPTY_HOTBAR_MODEL = "astralrecord:hotbar_empty_slot";
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.legacyAmpersand();
    private static final int PRESETS_PER_PAGE = 27;
    // 装備画面の空き枠・未実装枠に使う gui-icons.json の役割名。
    private static final String MAIN_HAND_ICON = "equipment_slot_main_hand";
    private static final String PET_ICON = "equipment_slot_pet";
    private static final String LOCKED_ICON = "equipment_slot_locked";

    private record Styled(ItemStack base, ItemStack rendered) {}

    private static final class State {
        final Data data;
        final Map<Slot, Stack> cells = new HashMap<>();
        final Map<Slot, InventoryStore.Entry> entries = new HashMap<>();
        final Map<Slot, ItemStack> icons = new HashMap<>();
        final Map<Stack, Styled> equipment = new HashMap<>();
        boolean javaPack, bedrock;
        ActionMenu menu, logicalMenu;
        Screen screen;
        int row, presetPage, preferredHotbar;
        boolean pending;

        State(Data data, boolean javaPack, boolean bedrock) {
            this.data = data;
            this.javaPack = javaPack;
            this.bedrock = bedrock;
            for (var entry : data.view().entries()) {
                if (!"BAG".equals(entry.container()) && !"HOTBAR".equals(entry.container()))
                    continue;
                Integer index = entry.slot();
                if (index == null || index < 1) continue;
                Slot slot = new Slot(entry.container(), index);
                entries.put(slot, entry);
                cells.put(
                        slot,
                        new Stack(entry.itemId(), entry.quantity(), entry.instanceId() != null, entry.instanceId()));
            }
            for (var entry : data.view().equipped()) {
                cells.put(entry.slot(), new Stack(entry.itemId(), 1, true, entry.instanceId()));
            }
        }

        // 操作対象の行と所持版は常に新しくし、不変な描画結果だけを引き継ぐ。
        void reuse(State previous) {
            var view = data.view();
            var prior = previous.data.view();
            if (data.masters() != previous.data.masters() || javaPack != previous.javaPack || bedrock != previous.bedrock
                    || !Objects.equals(data.language(), previous.data.language())
                    || !view.accountId().equals(prior.accountId()) || !view.playerId().equals(prior.playerId())) return;
            if (view.sameEquipmentRequirements(prior)) {
                previous.icons.forEach((slot, icon) -> {
                    Stack stack = cells.get(slot);
                    if (stack != null && stack.equals(previous.cells.get(slot))
                            && view.sameEquipmentInstance(prior, stack.instanceId())) icons.put(slot, icon);
                });
            }
            cells.forEach((slot, stack) -> {
                if ("BAG".equals(slot.type())) return;
                var cached = previous.equipment.get(stack);
                if (cached != null && view.sameEquipmentInstance(prior, stack.instanceId())) equipment.put(stack, cached);
            });
        }
    }

    private final Dispatch dispatch;
    private final SelectHeldSlot selectHeldSlot;
    private final Predicate<Player> javaGuiPack;
    private volatile Predicate<Player> hotbarEmptySlotPack = player -> false;
    private final BiConsumer<Player, String> navigate;
    private final Consumer<Player> mainOpened;
    private final Function<Player, ItemStack> equippedPet;
    private Function<Data, List<Component>> currencyDetails = data -> List.of();
    private BiFunction<Player, String, List<Component>> warpDetails;
    private final MessageCatalog messages;
    private final Map<Player, State> states = new ConcurrentHashMap<>();
    private static final Set<String> NAVIGABLE = Set.of(
            "status", "settings", "quest", "mail", "trash", "guide", "party", "currency", "skill", "players",
            "adventure", "item_protection", "warp");

    public InventoryMenus(
            Path root,
            Dispatch dispatch,
            SelectHeldSlot selectHeldSlot,
            Predicate<Player> javaGuiPack,
            BiConsumer<Player, String> navigate)
            throws IOException {
        this(root, dispatch, selectHeldSlot, javaGuiPack, navigate, player -> {}, player -> null);
    }

    public InventoryMenus(
            Path root,
            Dispatch dispatch,
            SelectHeldSlot selectHeldSlot,
            Predicate<Player> javaGuiPack,
            BiConsumer<Player, String> navigate,
            Consumer<Player> mainOpened,
            Function<Player, ItemStack> equippedPet)
            throws IOException {
        this.mainOpened = mainOpened;
        this.equippedPet = equippedPet;
        this.dispatch = dispatch;
        this.selectHeldSlot = selectHeldSlot;
        this.javaGuiPack = javaGuiPack;
        this.navigate = navigate;
        messages = MessageCatalog.load(root);
    }

    public void openMain(Player player) {
        open(player, Screen.MAIN);
    }

    /** @return メインメニューのボタンが、押すと画面を開ける（未実装の案内でない）場合 true */
    public static boolean mainAvailable(String role) {
        return "close".equals(role) || "equipment".equals(role) || NAVIGABLE.contains(role);
    }

    public Runnable returnToCurrent(Player player) {
        State state = states.get(player);
        if (!displaying(player, state)) return null;
        Screen screen = state.screen == Screen.CONFIRM ? Screen.PRESETS : state.screen;
        return () -> open(player, screen);
    }

    public void currencyDetails(Function<Data, List<Component>> details) {
        currencyDetails = details;
    }

    public void warpDetails(BiFunction<Player, String, List<Component>> details) {
        warpDetails = details;
    }

    /** Java 版の空きホットバー手元非表示モデルを含む配布パックが適用済みかを判定する。 */
    public void enableHotbarEmptySlotPack(Predicate<Player> ready) {
        hotbarEmptySlotPack = ready == null ? player -> false : ready;
    }

    // Paper の /inventory は通常所持品を再表示し、別のコンテナを開かない。
    public void refreshInventory(Player player) {
        AbstractInventory current = player.getOpenInventory();
        dispatch.run(
                player,
                current,
                null,
                null,
                null,
                data -> {
                    if (player.isOnline() && player.getOpenInventory() == current)
                        projectBag(player, data);
                });
    }

    public void openBag(Player player) {
        refreshInventory(player);
    }

    public void openEquipment(Player player) {
        open(player, Screen.EQUIPMENT);
    }

    public void openPresets(Player player) {
        open(player, Screen.PRESETS);
    }

    private void open(Player player, Screen screen) {
        AbstractInventory previous = player.getOpenInventory();
        AbstractInventory previousPage = BedrockInventoryBridge.page(previous);
        dispatch.run(
                player,
                previous,
                null,
                null,
                null,
                data -> {
                    if (!player.isOnline()
                            || player.getOpenInventory() != previous
                            || BedrockInventoryBridge.page(previous) != previousPage) return;
                    State current = replaceData(player, data);
                    boolean fresh = !displaying(player, current);
                    draw(player, current, screen);
                    if (fresh && displaying(player, current)) GuiSound.OPEN.play(player);
                    if (screen == Screen.MAIN && displaying(player, current)) mainOpened.accept(player);
                });
    }

    /** 初回参加の接続キューで作成し、反映するまで states からは参照させない。 */
    public final class PreparedBag {
        private final State state;
        private final boolean javaPack;
        private final boolean bedrock;
        private final CharacterState.Projection projection;
        private byte renderedHeld;
        private boolean renderedEmptySlotPack;

        public PreparedBag(Data data, CharacterState character, boolean javaPack, boolean bedrock) {
            this.javaPack = javaPack;
            this.bedrock = bedrock;
            state = new State(data, javaPack, bedrock);
            projection = character.new Projection((item, stack) ->
                    styled(state, stack, new Stack(item.id(), item.quantity(), item.instanceId() != null, item.instanceId())));
            // 拡張枠の判定はプレイヤーの現在の効果を参照するため、tick 上の renderNative に任せる。
            for (int index = 1; index <= COLUMNS * ROWS; index++) {
                Slot cell = bag(index);
                if (state.cells.containsKey(cell))
                    state.icons.put(cell, createIcon(state, cell, javaPack, bedrock));
            }
        }

        public boolean matches(Player player, String language) {
            return javaPack == javaGuiPack.test(player) && bedrock == BedrockInventoryBridge.isBedrock(player)
                    && Objects.equals(language, state.data.language());
        }

        public void apply(Player player, boolean switched) {
            projection.apply(player, switched);
        }

        public void render(Player player) {
            renderedHeld = player.getHeldSlot();
            renderedEmptySlotPack = !bedrock && hotbarEmptySlotPack.test(player);
            renderNative(player, state);
        }

        public void publish(Player player) {
            // 完了前のパック変更では themeChanged による同期再描画を起こさない。
            // GUI テーマを使わない場合も、空き枠のモデルだけ切り替わることがある。
            if (renderedHeld != player.getHeldSlot()
                    || (!bedrock && renderedEmptySlotPack != hotbarEmptySlotPack.test(player)))
                renderEmptyHotbar(player, state);
            states.put(player, state);
        }
    }

    /** キャラクター復元、操作後、画面復旧時に、現在の所持状態を表示する。 */
    public void projectBag(Player player, Data data) {
        State previous = states.get(player);
        State next = replaceData(player, data);
        if (displaying(player, previous))
            redraw(player, previous, next, previous.screen == Screen.CONFIRM ? Screen.PRESETS : previous.screen);
    }

    private static boolean displaying(Player player, State state) {
        return state != null && state.menu != null && player.getOpenInventory() == state.menu
                && BedrockInventoryBridge.logical(state.menu) == state.logicalMenu;
    }

    private void redraw(Player player, State previous, State next, Screen screen) {
        next.screen = previous.screen;
        next.menu = previous.menu;
        next.logicalMenu = previous.logicalMenu;
        draw(player, next, screen);
    }

    private State replaceData(Player player, Data data) {
        State next = new State(data, javaGuiPack.test(player), BedrockInventoryBridge.isBedrock(player));
        State previous = states.put(player, next);
        if (previous != null) {
            next.reuse(previous);
            next.row = Math.min(previous.row, maxRow(data.view().bagCapacity()));
            next.presetPage = previous.presetPage;
            if (previous.preferredHotbar > 0 && !next.cells.containsKey(hotbar(previous.preferredHotbar)))
                next.preferredHotbar = previous.preferredHotbar;
        }
        styleOwnedEquipment(player, next);
        renderNative(player, next);
        return next;
    }

    public boolean useMainMenuTool(Player player, boolean offhand) {
        State s = states.get(player);
        if (s == null || s.pending) return false;
        Stack stack = s.cells.get(offhand ? offhand(s.cells) : hotbar(player.getHeldSlot() + 1));
        if (stack == null || stack.itemId() == null) return false;
        JsonObject m = s.data.masters().item(stack.itemId());
        if (m == null || !m.has("equipment") || !m.get("equipment").isJsonObject()) return false;
        var gear = m.getAsJsonObject("equipment");
        if (!"TOOL".equalsIgnoreCase(field(gear, "slot"))
                || !"MAIN_MENU".equalsIgnoreCase(field(gear, "tag"))) return false;
        openMain(player);
        return true;
    }

    public void forget(Player player) {
        states.remove(player);
    }

    public void invalidate(Player player) {
        State old = states.remove(player);
        if (old != null && old.menu != null && player.getOpenInventory() == old.menu
                && BedrockInventoryBridge.logical(old.menu) == old.logicalMenu)
            player.closeInventory();
        for (int slot = 0; slot <= 40; slot++) {
            if (Boolean.TRUE.equals(player.getInventory().getItemStack(slot).getTag(NATIVE_BAG)))
                player.getInventory().setItemStack(slot, ItemStack.AIR);
        }
    }

    public void themeChanged(Player p) {
        State s = states.get(p);
        if (s == null) return;
        s.icons.clear();
        s.equipment.clear();
        s.javaPack = javaGuiPack.test(p);
        s.bedrock = BedrockInventoryBridge.isBedrock(p);
        styleOwnedEquipment(p, s);
        renderNative(p, s);
        if (s.menu != null
                && p.getOpenInventory() == s.menu
                && BedrockInventoryBridge.logical(s.menu) == s.logicalMenu
                && (s.screen == Screen.MAIN || s.screen == Screen.EQUIPMENT)) draw(p, s, s.screen);
    }

    public void refreshMainHand(Player p) {
        State s = states.get(p);
        if (s == null) return;
        renderEmptyHotbar(p, s);
        if (s.menu != null
                && p.getOpenInventory() == s.menu
                && BedrockInventoryBridge.logical(s.menu) == s.logicalMenu
                && s.screen == Screen.EQUIPMENT) {
            Slot hand = hotbar(p.getHeldSlot() + 1);
            ItemStack item =
                    s.cells.containsKey(hand)
                            ? stack(p, s, hand)
                            : emptyEquipment(s, "main_hand", Material.ITEM_FRAME, MAIN_HAND_ICON);
            s.logicalMenu.setItemStack(MAIN_HAND, item);
            if (s.menu != s.logicalMenu) s.menu.setItemStack(MAIN_HAND, item);
        }
    }

    private void styleOwnedEquipment(Player player, State state) {
        for (int n = 1; n <= 9; n++) styleOwned(player, state, n - 1, hotbar(n));
        styleOwned(player, state, PlayerInventoryUtils.HELMET_SLOT, new Slot("HEAD", 0));
        styleOwned(player, state, PlayerInventoryUtils.CHESTPLATE_SLOT, new Slot("CHEST", 0));
        styleOwned(player, state, PlayerInventoryUtils.LEGGINGS_SLOT, new Slot("LEGS", 0));
        styleOwned(player, state, PlayerInventoryUtils.BOOTS_SLOT, new Slot("FEET", 0));
        styleOwned(player, state, PlayerInventoryUtils.OFFHAND_SLOT, offhand(state.cells));
    }

    private void styleOwned(Player player, State state, int index, Slot slot) {
        Stack stack = state.cells.get(slot);
        if (stack == null || stack.itemId() == null) return;
        ItemStack current = player.getInventory().getItemStack(index);
        String instanceId = stack.instanceId() == null ? null : stack.instanceId().toString();
        if (!stack.itemId().equals(current.getTag(PROJECTED))
                || !Objects.equals(instanceId, current.getTag(PROJECTED_INSTANCE))) return;
        ItemStack rendered = styled(state, current, stack);
        if (!rendered.equals(current)) player.getInventory().setItemStack(index, rendered);
    }

    private static ItemStack styled(State state, ItemStack current, Stack stack) {
        // CharacterState.apply は説明文のないベースを再設定する。入力が同じときだけ装飾済みの値へ戻す。
        var cached = state.equipment.get(stack);
        if (cached != null && (current.equals(cached.base()) || current.equals(cached.rendered())))
            return cached.rendered();
        JsonObject master = itemMaster(state, stack.itemId());
        if (master == null) return current;
        ItemStack rendered = ItemAppearance.withTooltip(current, master, stack.itemId(), field(master, "name"),
                state.javaPack, state.bedrock, instance(state, stack),
                id -> itemMaster(state, id),
                state.data.masters() == null ? null : state.data.masters()::characterClass);
        state.equipment.put(stack, new Styled(current, rendered));
        return rendered;
    }

    private void renderEmptyHotbar(Player p, State s) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(p);
        boolean hideHeldModel = !bedrock && hotbarEmptySlotPack.test(p);
        for (int n = 1; n <= 9; n++) {
            if (s.cells.containsKey(hotbar(n))) continue;
            ItemStack icon;
            if (hideHeldModel) {
                icon =
                        item(Material.PAPER, msg(s, "hotbar_dummy", "n", n))
                                .withLore(text(msg(s, "hotbar_dummy_help")))
                                .with(DataComponents.ITEM_MODEL, EMPTY_HOTBAR_MODEL);
            } else {
                Material type =
                        n == p.getHeldSlot() + 1
                                ? Material.STONE_BUTTON
                                : bedrock
                                        ? Material.GLOW_LICHEN
                                        : Material.GRAY_STAINED_GLASS_PANE;
                icon =
                        item(type, msg(s, "hotbar_dummy", "n", n))
                                .withLore(text(msg(s, "hotbar_dummy_help")));
            }
            if (s.preferredHotbar == n)
                icon = icon.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            nativeItem(p, n - 1, icon);
        }
    }

    private void renderNative(Player p, State s) {
        renderEmptyHotbar(p, s);
        int capacity = s.data.view().unlockedBagSlots();
        int display = s.data.view().bagCapacity();
        for (int slot = 9; slot <= 35; slot++) {
            Slot db = bagAt(slot, s.row, display);
            ItemStack icon;
            if (slot == UP || slot == DOWN) {
                boolean up = slot == UP;
                int count = up ? s.row : maxRow(display) - s.row;
                String role = count == 0 ? "disabled" : up ? "up" : "down";
                icon =
                        InventoryMenusPaperArt.navigation(
                                        role,
                                        item(
                                                        Material.PLAYER_HEAD,
                                                        (count > 0 ? "&e" : "&8")
                                                                + msg(s, up ? "up" : "down"))
                                                .withLore(
                                                        text(
                                                                (count > 0 ? "&7" : "&8")
                                                                        + msg(
                                                                                s,
                                                                                count > 0
                                                                                        ? "scroll_one"
                                                                                        : "scroll_end"))))
                                .withAmount(Math.clamp(count, 1, 99));
            } else if (slot == INFO) {
                icon = bagInfo(s);
            } else if (db != null && s.cells.containsKey(db)) {
                icon = bagItem(p, s, db);
            } else if (db == null || db.index() > capacity) {
                icon =
                        control(s, Material.BLACK_STAINED_GLASS_PANE, "overflow")
                                .withLore(text(msg(s, "overflow_help")));
            } else {
                icon =
                        item(
                                BedrockInventoryBridge.isBedrock(p)
                                        ? Material.GLOW_LICHEN
                                        : Material.GRAY_STAINED_GLASS_PANE,
                                " ");
            }
            nativeItem(p, slot, icon);
        }
        PlayerInventoryOverlay.refreshBagProjection(p);

        if (!BedrockInventoryBridge.isBedrock(p)) {
            for (int slot = PlayerInventoryUtils.CRAFT_RESULT;
                    slot <= PlayerInventoryUtils.CRAFT_SLOT_4;
                    slot++) {
                ItemStack existing = p.getInventory().getItemStack(slot);
                if (!existing.isAir() && !Boolean.TRUE.equals(existing.getTag(NATIVE_BAG))) return;
            }
            // Paper CraftShortcutView / MenuShortcutAction.defaultForSlot.
            nativeItem(
                    p,
                    PlayerInventoryUtils.CRAFT_SLOT_1,
                    mainItem(p, s, "status", Material.PLAYER_HEAD));
            nativeItem(
                    p,
                    PlayerInventoryUtils.CRAFT_SLOT_2,
                    mainItem(p, s, "skill", Material.ENCHANTING_TABLE));
            nativeItem(
                    p,
                    PlayerInventoryUtils.CRAFT_SLOT_3,
                    mainItem(p, s, "currency", Material.PLAYER_HEAD));
            nativeItem(
                    p,
                    PlayerInventoryUtils.CRAFT_SLOT_4,
                    mainItem(p, s, "equipment", Material.NETHERITE_CHESTPLATE));
            nativeItem(
                    p,
                    PlayerInventoryUtils.CRAFT_RESULT,
                    mainItem(p, s, "menu", Material.PLAYER_HEAD));
        }
    }

    private static List<Component> appendLore(ItemStack stack, Component line) {
        List<Component> lore = new ArrayList<>(stack.get(DataComponents.LORE, List.of()));
        lore.add(line);
        return lore;
    }

    private ItemStack bagItem(Player player, State s, Slot cell) {
        ItemStack icon = stack(player, s, cell);
        return cell.index() > s.data.view().unlockedBagSlots()
                ? icon.withLore(appendLore(icon, text(msg(s, "overflow_item"))))
                : icon;
    }

    private static ItemStack markNative(ItemStack item) {
        return item.withTag(PROJECTED, "bag_display").withTag(NATIVE_BAG, true);
    }

    private static void nativeItem(Player p, int slot, ItemStack item) {
        ItemStack existing = p.getInventory().getItemStack(slot);
        if (!existing.isAir() && !Boolean.TRUE.equals(existing.getTag(NATIVE_BAG))) return;
        ItemStack marked = markNative(item);
        if (!marked.equals(existing)) p.getInventory().setItemStack(slot, marked);
    }

    /** 現在の下段に映るバッグ枠。ナビゲーションや実物のバニラ枠は対象外。 */
    public Integer visibleBagSlot(Player player, int slot) {
        var state = states.get(player);
        if (state == null || state.pending || slot < 9 || slot > 35) return null;
        var shown = player.getInventory().getItemStack(slot);
        if (!shown.isAir() && !Boolean.TRUE.equals(shown.getTag(NATIVE_BAG))) return null;
        Slot bag = bagAt(slot, state.row, state.data.view().bagCapacity());
        return bag == null ? null : bag.index();
    }

    /** 倉庫に渡す版付き所持行を、下段の現在の表示と対応させる。 */
    public InventoryStore.Entry storageSource(Player player, int slot) {
        State state = states.get(player);
        if (state == null || state.pending || slot < 0 || slot > 35 || slot == INFO || slot == UP || slot == DOWN)
            return null;
        ItemStack shown = player.getInventory().getItemStack(slot);
        if (shown.isAir()) return null;

        if (slot < 9) return storageHotbarSource(state, slot, shown);
        if (!Boolean.TRUE.equals(shown.getTag(NATIVE_BAG))) return null;
        Slot cell = bagAt(slot, state.row, state.data.view().bagCapacity());
        InventoryStore.Entry entry = state.entries.get(cell);
        return entry != null && markNative(bagItem(player, state, cell)).equals(shown) ? entry : null;
    }

    /** バッグの保存行と、共有に使用できる表示用アイテム。 */
    public record VisibleBagItem(InventoryStore.Entry entry, ItemStack display) {}

    /**
     * 実際に表示されているバッグ枠を版付きの所持品と照合し、表示用のコピーを返す。
     * @param player バッグを表示しているプレイヤー
     * @return 現在のバッグ枠と一致し、マスターに表示名があるアイテム
     */
    public List<VisibleBagItem> visibleBagItems(Player player) {
        State state = states.get(player);
        if (state == null || state.pending) return List.of();

        List<VisibleBagItem> items = new ArrayList<>();
        for (int slot = 9; slot <= 35; slot++) {
            Slot cell = bagAt(slot, state.row, state.data.view().bagCapacity());
            if (cell == null) continue;
            var entry = storageSource(player, slot);
            if (entry == null || entry.itemId() == null) continue;
            var definition = itemMaster(state, entry.itemId());
            if (definition == null || field(definition, "name").isBlank()) continue;
            items.add(new VisibleBagItem(entry, stack(player, state, cell).without(DataComponents.CUSTOM_DATA)));
        }
        return states.get(player) == state && !state.pending ? List.copyOf(items) : List.of();
    }

    private static InventoryStore.Entry storageHotbarSource(State state, int slot, ItemStack shown) {
        InventoryStore.Entry entry = state.entries.get(hotbar(slot + 1));
        // CharacterState が描画した実アイテムを照合し、空枠表示を除外する。
        if (entry == null || entry.itemId() == null || Boolean.TRUE.equals(shown.getTag(NATIVE_BAG))) return null;
        String instance = entry.instanceId() == null ? null : entry.instanceId().toString();
        return entry.itemId().equals(shown.getTag(PROJECTED))
                        && Objects.equals(instance, shown.getTag(PROJECTED_INSTANCE))
                        && shown.amount() == Math.clamp(entry.quantity(), 1L, shown.maxStackSize())
                ? entry
                : null;
    }

    /** 正規化済みスロットのみを受け取る。クリックパケットのアイテム情報を保存に使わない。 */
    public boolean clickNative(Player p, int slot) {
        State s = states.get(p);
        if (s == null) return false;
        AbstractInventory open = p.getOpenInventory();
        if (slot == UP || slot == DOWN) return scrollBag(p, slot);
        if (s.pending) return false;
        if (open != null
                && (open != s.menu
                        || BedrockInventoryBridge.logical(s.menu) != s.logicalMenu
                        || (s.screen != Screen.EQUIPMENT && s.screen != Screen.MAIN))) return false;
        if (open == null
                && slot >= PlayerInventoryUtils.CRAFT_RESULT
                && slot <= PlayerInventoryUtils.CRAFT_SLOT_4) {
            if (BedrockInventoryBridge.isBedrock(p)
                    || !Boolean.TRUE.equals(p.getInventory().getItemStack(slot).getTag(NATIVE_BAG)))
                return false;
            switch (slot) {
                case PlayerInventoryUtils.CRAFT_RESULT -> openMain(p);
                case PlayerInventoryUtils.CRAFT_SLOT_1 -> navigate.accept(p, "status");
                case PlayerInventoryUtils.CRAFT_SLOT_2 -> navigate.accept(p, "skill");
                case PlayerInventoryUtils.CRAFT_SLOT_3 -> navigate.accept(p, "currency");
                case PlayerInventoryUtils.CRAFT_SLOT_4 -> openEquipment(p);
                default -> {
                    GuiSound.DENY.play(p);
                    tell(p, s, "not_implemented");
                }
            }
            return true;
        }
        if (slot >= 9 && slot <= 35) {
            ItemStack display = p.getInventory().getItemStack(slot);
            if (!display.isAir() && !Boolean.TRUE.equals(display.getTag(NATIVE_BAG))) return false;
            if (slot == INFO) {
                if (open == null) navigate.accept(p, "orb_list");
            } else {
                Slot db = bagAt(slot, s.row, s.data.view().bagCapacity());
                if (db != null) {
                    if ((open == null || s.screen == Screen.EQUIPMENT) && equipPetFromBag(p, s, db)) return true;
                    if (open == null && openOrb(p, s, db)) return true;
                    if (open != null && s.screen == Screen.EQUIPMENT) clickBelowEquipment(p, s, db);
                    else clickSlot(p, s, db);
                }
            }
            return true;
        }
        Slot mapped =
                switch (slot) {
                    case PlayerInventoryUtils.HELMET_SLOT -> new Slot("HEAD", 0);
                    case PlayerInventoryUtils.CHESTPLATE_SLOT -> new Slot("CHEST", 0);
                    case PlayerInventoryUtils.LEGGINGS_SLOT -> new Slot("LEGS", 0);
                    case PlayerInventoryUtils.BOOTS_SLOT -> new Slot("FEET", 0);
                    case PlayerInventoryUtils.OFFHAND_SLOT -> offhand(s.cells);
                    default -> slot >= 0 && slot < 9 ? hotbar(slot + 1) : null;
                };
        if (mapped == null) return false;
        if (open == null && openOrb(p, s, mapped)) return true;
        if (open != null && s.screen == Screen.EQUIPMENT) clickBelowEquipment(p, s, mapped);
        else clickSlot(p, s, mapped);
        return true;
    }

    private boolean equipPetFromBag(Player player, State state, Slot cell) {
        var entry = state.entries.get(cell);
        if (entry == null || !"PET".equals(entry.instanceType())) return false;
        navigate.accept(player, "pet_equip:" + entry.id());
        return true;
    }

    private boolean openOrb(Player player, State state, Slot cell) {
        var entry = state.entries.get(cell);
        if (entry == null || entry.itemId() == null) return false;
        JsonObject master = itemMaster(state, entry.itemId());
        if (master == null || !"orb".equalsIgnoreCase(field(master, "category"))
                || !(master.get("orb") instanceof JsonObject)) return false;
        navigate.accept(player, "orb:" + entry.itemId());
        return true;
    }

    private void draw(Player p, State s, Screen screen) {
        if (s.screen != screen) {
            s.menu = null;
            s.logicalMenu = null;
        }
        s.screen = screen;
        switch (screen) {
            case MAIN -> drawMain(p, s);
            case EQUIPMENT -> drawEquipment(p, s);
            case PRESETS, CONFIRM -> drawPresets(p, s);
        }
    }

    private void scroll(Player p, State s, int delta) {
        int next = Math.clamp(s.row + delta, 0, maxRow(s.data.view().bagCapacity()));
        if (next == s.row) return;
        s.row = next;
        GuiSound.PAGE.play(p);
        renderNative(p, s);
    }

    /** 共通の下段矢印を各画面のアイテム操作より先に処理する。 */
    public boolean scrollBag(Player player, int slot) {
        if (slot != UP && slot != DOWN) return false;
        AbstractInventory open = player.getOpenInventory();
        if (open != null && !(open instanceof ActionMenu)) return false;
        State state = states.get(player);
        if (state == null || !Boolean.TRUE.equals(player.getInventory().getItemStack(slot).getTag(NATIVE_BAG)))
            return false;
        scroll(player, state, slot == UP ? -1 : 1);
        return true;
    }

    private ActionMenu makeMenu(State s, InventoryType size, String titleKey) {
        return new ActionMenu(size, Component.text(msg(s, titleKey)));
    }

    private void show(Player p, State s, ActionMenu page) {
        if ((s.screen == Screen.MAIN || s.screen == Screen.EQUIPMENT)
                && displaying(p, s) && s.logicalMenu.refreshFrom(page)) {
            // 同じ画面の再描画では、統合版でもカーソル付きの物理ウィンドウを開き直さない。
            if (s.menu != s.logicalMenu) BedrockInventoryBridge.refresh(p, s.logicalMenu);
            return;
        }
        s.logicalMenu = page;
        s.menu = BedrockInventoryBridge.open(p, page);
    }

    private void drawMain(Player p, State s) {
        var title = Component.text(msg(s, "main_title"), NamedTextColor.DARK_AQUA);
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        for (var button : MAIN) {
            String role = button.role();
            menu.button(
                    button.slot(),
                    mainItem(p, s, role, button.material()),
                    () -> {
                        if ("close".equals(role)) {
                            GuiSound.CLOSE.play(p);
                            p.closeInventory();
                        } else if ("equipment".equals(role)) {
                            GuiSound.SELECT.play(p);
                            draw(p, s, Screen.EQUIPMENT);
                        } else if (mainAvailable(role)) {
                            GuiSound.SELECT.play(p);
                            if ("warp".equals(role)) p.closeInventory();
                            navigate.accept(p, role);
                        } else {
                            GuiSound.DENY.play(p);
                            tell(p, s, "not_implemented");
                        }
                    });
        }
        show(p, s, menu);
    }

    private ItemStack mainItem(Player p, State s, String role, Material material) {
        String key = "main_" + role;
        ItemStack base = item(material, msg(s, key));
        List<Component> lore = new ArrayList<>();
        if ("warp".equals(role) && warpDetails != null) {
            lore.addAll(warpDetails.apply(p, s.data.language()));
        } else {
            lore.add(text(msg(s, key + "_help")));
        }
        if ("currency".equals(role)) lore.addAll(currencyDetails.apply(s.data));
        if ("equipment".equals(role)) {
            for (String part : List.of("HEAD", "CHEST", "LEGS", "FEET")) {
                Slot pos = new Slot(part, 0);
                lore.add(text("&7" + msg(s, part) + "&8: &f" + itemName(s, pos)));
            }
            lore.add(text(msg(s, "equipment_accessories")));
            lore.add(text(msg(s, "equipment_types_1")));
            lore.add(text(msg(s, "equipment_types_2")));
        }
        base = base.withLore(lore);
        return switch (role) {
            case "status" -> InventoryMenusPaperArt.head(p, base);
            case "currency" -> InventoryMenusPaperArt.navigation(role, base);
            default -> InventoryMenusPaperArt.icon(role, base);
        };
    }

    private String itemName(State s, Slot pos) {
        Stack value = s.cells.get(pos);
        if (value == null || value.itemId() == null) return msg(s, "unequipped");
        var master = s.data.masters().item(value.itemId());
        return master == null ? value.itemId() : field(master, "name");
    }

    private void drawEquipment(Player p, State s) {
        var title = ChestGuiTitle.plain(Component.text(msg(s, "equipment")));
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, title);
        // 専用背景を適用できる Java 接続だけ、装備の並びに合わせた枚絵へ差し替える。
        menu.useEquipmentPanel();
        for (int slot = 0; slot < 54; slot++) {
            Material panel = panel(slot);
            menu.setItemStack(
                    slot,
                    InventoryMenusPaperArt.icon(
                            panel == Material.BLACK_STAINED_GLASS_PANE ? "frame" : "panel",
                            item(panel, " ")));
        }
        String displayName =
                s.data.accountDisplayName() == null ? p.getUsername() : s.data.accountDisplayName();
        ItemStack head =
                item(Material.PLAYER_HEAD, "&a&l" + displayName.replace("#", "&7#"))
                        .withLore(text(msg(s, "player_status_help")));
        menu.button(
                PLAYER_STATUS,
                InventoryMenusPaperArt.head(p, head).with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE),
                () -> {
                    GuiSound.SELECT.play(p);
                    navigate.accept(p, "status_equipment");
                });

        // 表示専用の主手と、操作可能な所持装備を区別する。
        Slot hand = hotbar(p.getHeldSlot() + 1);
        menu.setItemStack(
                MAIN_HAND,
                s.cells.containsKey(hand)
                        ? stack(p, s, hand)
                        : emptyEquipment(s, "main_hand", Material.ITEM_FRAME, MAIN_HAND_ICON));
        for (var cell : EQUIPMENT) {
            Slot pos = cell.slot().equals(accessory(0)) ? offhand(s.cells) : cell.slot();
            if (s.cells.containsKey(pos))
                menu.button(cell.gui(), stack(p, s, pos), () -> clickSlot(p, s, pos));
            else {
                String key =
                        cell.slot().type().equals("ACCESSORY")
                                ? "accessory_" + cell.slot().index()
                                : cell.slot().type();
                menu.setItemStack(cell.gui(), emptyEquipment(s, key, cell.emptyMaterial(), cell.iconRole()));
            }
        }
        menu.button(PET, petItem(p, s), () -> {
            GuiSound.SELECT.play(p);
            navigate.accept(p, s.data.view().equippedPet() == null ? "pet" : "pet_unequip");
        });
        for (var part : FUTURE)
            menu.setItemStack(
                    part.slot(),
                    InventoryMenusPaperArt.icon(LOCKED_ICON,
                                    item(part.material(), "&8" + msg(s, part.key()))
                                            .withLore(text(msg(s, "future_help"))))
                            .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE));
        menu.button(
                NAVIGATION,
                InventoryMenusPaperArt.navigation(
                        "back",
                        item(Material.PLAYER_HEAD, msg(s, "back_to_main"))
                                .withLore(text(msg(s, "back_to_main_help")))),
                () -> {
                    GuiSound.SELECT.play(p);
                    draw(p, s, Screen.MAIN);
                    if (displaying(p, s)) mainOpened.accept(p);
                });
        show(p, s, menu);
    }

    private ItemStack emptyEquipment(State s, String key, Material material, String iconRole) {
        ItemStack base = item(material, "&8" + msg(s, key)).withLore(text("&7" + msg(s, key + "_help")));
        // 統合版は専用アイコンに革の染色が乗って黒く潰れないよう、暗い染色を Java 版だけに付ける。
        ItemStack placeholder = s.bedrock ? base : InventoryMenusPaperArt.placeholder(base);
        return InventoryMenusPaperArt.icon(iconRole, placeholder)
                .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE);
    }

    private ItemStack petItem(Player player, State s) {
        ItemStack profile = equippedPet.apply(player);
        if (profile != null) return profile;
        var entry = s.data.view().equippedPet();
        if (entry != null) {
                var m = entry.itemId() == null ? null : s.data.masters().item(entry.itemId());
                if (m != null) {
                    Material mat = Material.fromKey(field(m, "icon").toLowerCase(Locale.ROOT));
                    if (mat != null)
                        return item(mat, field(m, "name"))
                                .withLore(text(msg(s, "pet_unavailable")));
                }
                return InventoryMenusPaperArt.icon(
                        "processing",
                        item(Material.CLOCK, msg(s, "pet_check"))
                                .withLore(text(msg(s, "pet_unavailable"))));
            }
        return InventoryMenusPaperArt.icon(PET_ICON,
                        item(Material.SADDLE, msg(s, "pet")).withLore(text(msg(s, "pet_help"))))
                .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE);
    }

    private void clickBelowEquipment(Player p, State s, Slot cell) {
        if (s.pending) return;
        if (!s.cells.containsKey(cell)) {
            if ("HOTBAR".equals(cell.type()) && cell.index() <= 9) clickSlot(p, s, cell);
            return;
        }
        var value = s.cells.get(cell);
        var master = value.itemId() == null ? null : s.data.masters().item(value.itemId());
        if (master == null || !master.has("equipment") || !master.get("equipment").isJsonObject()) {
            if ("BAG".equals(cell.type()) || "HOTBAR".equals(cell.type())) clickSlot(p, s, cell);
            return;
        }
        var equipment = master.getAsJsonObject("equipment");
        String type = field(equipment, "slot");
        boolean mainHand = "WEAPON".equalsIgnoreCase(type) || "TOOL".equalsIgnoreCase(type);
        if (denyEquipment(p, s, equipment)) return;
        if (mainHand && "HOTBAR".equals(cell.type()) && cell.index() <= 9) {
            if (selectHeldSlot.select(p, (byte) (cell.index() - 1))) {
                refreshMainHand(p);
                GuiSound.EQUIP.play(p);
            } else GuiSound.DENY.play(p);
            return;
        }
        Slot target =
                quickDestination(
                        master,
                        value,
                        s.cells,
                        s.preferredHotbar,
                        candidate -> canMerge(s, cell, candidate),
                        QuickEquipmentScope.ALL);
        if (target == null) {
            GuiSound.DENY.play(p);
            tell(p, s, "no_destination");
            return;
        }
        change(p, s, new Move(cell, target), mainHand ? target.index() : 0);
    }

    private void clickSlot(Player p, State s, Slot cell) {
        if (states.get(p) != s || s.pending) return;
        boolean occupied = s.cells.containsKey(cell);
        if ("HOTBAR".equals(cell.type()) && cell.index() <= 9 && !occupied) {
            int preferred = s.preferredHotbar == cell.index() ? 0 : cell.index();
            if (preferred > 0 && !selectHeldSlot.select(p, (byte) (preferred - 1))) {
                GuiSound.DENY.play(p);
                return;
            }
            s.preferredHotbar = preferred;
            refreshMainHand(p);
            (preferred > 0 ? GuiSound.SELECT : GuiSound.TOGGLE).play(p);
            return;
        }
        if (!occupied) return;
        if ("BAG".equals(cell.type())) {
            Stack source = s.cells.get(cell);
            if (NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(source.itemId())) {
                Slot target = scriptureHotbarDestination(s.cells, s.preferredHotbar, p.getHeldSlot() + 1);
                if (target != null) change(p, s, new Move(cell, target));
                else GuiSound.DENY.play(p);
                return;
            }
            JsonObject master = itemMaster(s, source.itemId());
            if (isEquipmentGuiOnlyItem(master)) return;
            if (master != null && master.get("equipment") instanceof JsonObject gear
                    && denyEquipment(p, s, gear)) return;
            Slot target =
                    quickDestination(
                            master,
                            source,
                            s.cells,
                            s.preferredHotbar,
                            candidate -> canMerge(s, cell, candidate),
                            QuickEquipmentScope.ARMOR_AND_OFFHAND);
            if (target == null) {
                GuiSound.DENY.play(p);
                tell(
                        p,
                        s,
                        master != null && field(master, "category").equalsIgnoreCase("material")
                                ? "not_quick"
                                : "no_destination");
                return;
            }
            change(p, s, new Move(cell, target));
        } else {
            Slot target = returnTarget(s, cell);
            if (target == null) {
                GuiSound.DENY.play(p);
                tell(p, s, "bag_empty");
                return;
            }
            change(p, s, new Move(cell, target));
        }
    }

    private static boolean isEquipmentGuiOnlyItem(JsonObject master) {
        if (master == null || !field(master, "category").equalsIgnoreCase("EQUIPMENT")) return false;
        if (!(master.get("equipment") instanceof JsonObject equipment)) return false;
        String slot = field(equipment, "slot").toUpperCase(Locale.ROOT);
        return switch (slot) {
            case "SKILLBOOK", "ACCESSORY" -> true;
            default -> false;
        };
    }


    private boolean denyEquipment(Player player, State state, JsonObject gear) {
        var denial = state.data.view().equipmentDenial(gear);
        if (denial == null) return false;
        GuiSound.DENY.play(player);
        messages.sendSystem(player, state.data.language(), denial.key(),
                denial.arguments().stream().map(Component::text).toArray(Component[]::new));
        return true;
    }

    private boolean canMerge(State s, Slot from, Slot to) {
        var source = s.entries.get(from);
        var destination = s.entries.get(to);
        return source != null && destination != null && s.data.view().canMerge(source, destination);
    }

    private Slot returnTarget(State s, Slot from) {
        int capacity = s.data.view().unlockedBagSlots();
        for (int i = 1; i <= capacity; i++) {
            Slot next = bag(i);
            if (canMerge(s, from, next)) return next;
        }
        return firstEmptyBag(s.cells, capacity);
    }

    private void change(Player player, State shown, Change change) {
        change(player, shown, change, 0);
    }

    private void change(Player player, State shown, Change change, int heldAfterSave) {
        if (shown.pending || states.get(player) != shown) return;
        shown.pending = true;
        AbstractInventory expected = player.getOpenInventory();
        AbstractInventory previousPage = BedrockInventoryBridge.page(expected);
        boolean ownScreen =
                shown.menu != null && shown.menu == expected && previousPage == shown.logicalMenu;
        HeldSlotAfterSave selection =
                ownScreen && heldAfterSave > 0
                        ? new HeldSlotAfterSave(
                                expected, previousPage, player.getHeldSlot(), (byte) (heldAfterSave - 1))
                        : null;
        Screen next = shown.screen == Screen.CONFIRM ? Screen.EQUIPMENT : shown.screen;
        dispatch.run(
                player,
                expected,
                shown.data.view(),
                change,
                selection,
                data -> {
                    if (!player.isOnline()) return;
                    State fresh = replaceData(player, data);
                    if (ownScreen
                            && player.getOpenInventory() == expected
                            && BedrockInventoryBridge.page(expected) == previousPage)
                        redraw(player, shown, fresh, next);
                });
    }

    private void drawPresets(Player p, State s) {
        var presets = s.data.view().presets();
        int pages = Math.max(1, Math.ceilDiv(presets.size(), PRESETS_PER_PAGE));
        s.presetPage = Math.clamp(s.presetPage, 0, pages - 1);
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_6_ROW, "presets");
        ItemStack panel =
                InventoryMenusPaperArt.icon("panel", item(Material.GRAY_STAINED_GLASS_PANE, " "));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        for (int i = 0;
                i < PRESETS_PER_PAGE && i + s.presetPage * PRESETS_PER_PAGE < presets.size();
                i++) {
            int index = i + s.presetPage * PRESETS_PER_PAGE;
            var preset = presets.get(index);
            String name =
                    preset.name() == null || preset.name().isBlank()
                            ? msg(s, "preset_name", "n", index + 1)
                            : preset.name();
            boolean active = preset.active();
            ItemStack button =
                    item(active ? Material.WRITABLE_BOOK : Material.BOOK, name)
                            .withLore(text(msg(s, active ? "active" : "wear_help")));
            if (active) menu.setItemStack(i + 9, button);
            else
                menu.button(
                        i + 9,
                        button,
                        () -> {
                            GuiSound.SELECT.play(p);
                            confirmPreset(p, s, preset.id(), name);
                        });
        }
        if (presets.isEmpty()) menu.setItemStack(22, control(s, Material.PAPER, "no_presets"));
        if (s.presetPage > 0)
            menu.button(
                    45,
                    InventoryMenusPaperArt.navigation(
                            "previous", control(s, Material.PLAYER_HEAD, "prev")),
                    () -> {
                        GuiSound.PAGE.play(p);
                        s.presetPage--;
                        drawPresets(p, s);
                    });
        if (s.presetPage + 1 < pages)
            menu.button(
                    53,
                    InventoryMenusPaperArt.navigation(
                            "next", control(s, Material.PLAYER_HEAD, "next")),
                    () -> {
                        GuiSound.PAGE.play(p);
                        s.presetPage++;
                        drawPresets(p, s);
                    });
        menu.button(
                49,
                InventoryMenusPaperArt.navigation("back", control(s, Material.CHEST, "back")),
                () -> {
                    GuiSound.SELECT.play(p);
                    draw(p, s, Screen.EQUIPMENT);
                });
        show(p, s, menu);
    }

    private void confirmPreset(Player p, State s, UUID id, String name) {
        s.screen = Screen.CONFIRM;
        ActionMenu menu = makeMenu(s, InventoryType.CHEST_3_ROW, "confirm_preset");
        ItemStack panel =
                InventoryMenusPaperArt.icon("panel", item(Material.GRAY_STAINED_GLASS_PANE, " "));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        menu.setItemStack(13, item(Material.BOOK, name).withLore(text(msg(s, "wear_help"))));
        menu.button(
                11,
                InventoryMenusPaperArt.icon("confirm", control(s, Material.LIME_CONCRETE, "wear")),
                () -> {
                    GuiSound.CONFIRM.play(p);
                    change(p, s, new ApplyPreset(id));
                });
        menu.button(
                15,
                InventoryMenusPaperArt.navigation("back", control(s, Material.ARROW, "back")),
                () -> {
                    GuiSound.CANCEL.play(p);
                    draw(p, s, Screen.PRESETS);
                });
        show(p, s, menu);
    }

    private ItemStack stack(Player player, State state, Slot slot) {
        return state.icons.computeIfAbsent(slot, key -> createIcon(state, key, state.javaPack, state.bedrock));
    }

    private ItemStack createIcon(State state, Slot slot, boolean javaPack, boolean bedrock) {
        Stack stack = state.cells.get(slot);
        String title = slotTitle(state, slot);
        if (stack == null)
            return item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, title).withLore(text(msg(state, "inventory_empty")));
        JsonObject master = itemMaster(state, stack.itemId());
        String name = master == null ? stack.itemId() : field(master, "name");
        if (name == null) name = title;
        JsonObject instance = instance(state, stack);
        ItemStack display = ItemAppearance.displayStack(master, stack.itemId(), name, stack.quantity(), stack.individual(),
                javaPack, bedrock, instance,
                id -> itemMaster(state, id),
                state.data.masters() == null ? null : state.data.masters()::characterClass);
        if (stack.individual()) {
            display = StellaItemData.decorateItemStack(display, state.data.view().entryAt(slot));
        }
        if (!stack.individual() || master == null || !(master.get("equipment") instanceof JsonObject gear)) return display;
        boolean broken = ItemAppearance.broken(instance);
        var denial = state.data.view().equipmentDenial(gear);
        if (!broken && denial == null) return display;
        String reason = broken ? "equipment_broken" : switch (denial.key()) {
            case "P_5284" -> "equipment_level_unavailable";
            case "P_5285", "P_5286" -> "equipment_class_unavailable";
            default -> "equipment_status_unavailable";
        };
        return ItemAppearance.unavailable(display, master, text(msg(state, reason)), broken);
    }

    private static JsonObject itemMaster(State state, String itemId) {
        return itemId == null || state.data.masters() == null ? null : state.data.masters().item(itemId);
    }

    private static JsonObject instance(State state, Stack stack) {
        return stack.instanceId() == null ? null : state.data.view().equipmentInstance(stack.instanceId());
    }

    private String slotTitle(State s, Slot slot) {
        return switch (slot.type()) {
            case "BAG" -> msg(s, "bag_slot", "n", slot.index());
            case "HOTBAR" ->
                    slot.index() == 10
                            ? msg(s, "accessory_0")
                            : msg(s, "hotbar_slot", "n", slot.index());
            case "ACCESSORY" -> msg(s, "accessory_" + slot.index());
            default -> msg(s, slot.type());
        };
    }

    private ItemStack bagInfo(State s) {
        int capacity = s.data.view().unlockedBagSlots(), display = s.data.view().bagCapacity();
        long used =
                s.cells.keySet().stream()
                        .filter(slot -> slot.type().equals("BAG") && slot.index() <= capacity)
                        .count();
        long outside =
                s.cells.keySet().stream()
                        .filter(slot -> slot.type().equals("BAG") && slot.index() > capacity)
                        .count();
        int rows = Math.max(1, Math.ceilDiv(display, COLUMNS));
        List<Component> lore = new ArrayList<>();
        lore.add(text(msg(s, "capacity", "used", used, "capacity", capacity)));
        if (outside > 0) lore.add(text(msg(s, "overflow_count", "n", outside)));
        lore.add(
                text(
                        msg(
                                s,
                                "visible_rows",
                                "first",
                                s.row + 1,
                                "last",
                                Math.min(rows, s.row + ROWS),
                                "total",
                                rows)));
        lore.add(text(msg(s, "orb_hint")));
        if (OrbPayments.hasRemoteToken(s.data.view())) lore.add(text(msg(s, "P_5994")));
        return InventoryMenusPaperArt.icon(
                "inventory", item(Material.CHEST, msg(s, "bag_info")).withLore(lore));
    }

    private String msg(State s, String key, Object... pairs) {
        return messages.format(s.data.language(), key, pairs);
    }

    private void tell(Player p, State s, String key) {
        messages.sendSystem(p, s.data.language(), key);
    }

    private ItemStack control(State s, Material material, String key) {
        return item(material, msg(s, key));
    }

    private static ItemStack item(Material material, String name) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(text(name)));
    }

    private static Component text(String value) {
        return COLORS.deserialize(value.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }
}
