package dev.astralrecord.server.feature.inventory.orb;

import dev.astralrecord.server.ServerExceptions;

import com.google.gson.JsonObject;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.orb.OrbRules.Orb;
import dev.astralrecord.server.feature.inventory.orb.OrbRules.Plan;
import dev.astralrecord.server.feature.inventory.orb.OrbRules.RuneChoice;
import dev.astralrecord.server.feature.inventory.orb.OrbRules.Target;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

/** 所持オーブから装備を選び、消費と結果を同じ接続のメモリ状態へ反映する。 */
public final class OrbActions {
    private static final int PREVIOUS = 45, INFO = 49, NEXT = 53, MAX_BATCH = 10;
    private static final Tag<Controls> CONTROLS = Tag.Transient("astralrecord.orb_controls");
    private static final Tag<GuiQuantityMode> QTY_MODE = Tag.Transient("astralrecord.orb_qty_mode");
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final BiConsumer<Player, UUID> revivePet;
    private final BiConsumer<Player, String> guideUse;
    private final Consumer<Player> openNexusFusion;

    public OrbActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this(api, sessions, inventory, (player, entry) -> {}, (player, orb) -> {}, player -> {});
    }

    public OrbActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory,
               BiConsumer<Player, UUID> revivePet, BiConsumer<Player, String> guideUse) {
        this(api, sessions, inventory, revivePet, guideUse, player -> {});
    }

    public OrbActions(AstralApi api, PlayerSessions sessions, InventoryActions inventory,
               BiConsumer<Player, UUID> revivePet, BiConsumer<Player, String> guideUse,
               Consumer<Player> openNexusFusion) {
        this.revivePet = revivePet;
        this.guideUse = guideUse;
        this.openNexusFusion = openNexusFusion;
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
    }

    private record Controls(Player owner, Map<Integer, Consumer<Click>> buttons) {}
    private record Page<T>(List<T> entries, int index, int total) {}
    private record ListedOrb(Orb orb, long quantity, UUID storageEntry) {}
    private record Selection(View view, MasterData.Snapshot masters, Orb orb, int page, int amount, int boost) {}
    private record Applied(Plan plan, OrbRules.Mutation result) {}

    public void open(Player player, String orbItemId) {
        Session session = sessions.get(player);
        if (!available(player, session)) return;
        var origin = BedrockInventoryBridge.page(player.getOpenInventory());
        inventory.readLocal(player, view -> {
            if (!available(player, session) || BedrockInventoryBridge.page(player.getOpenInventory()) != origin) return;
            var definitions = inventory.definitions(session);
            if (orbItemId == null) showOwned(player, session, view, definitions, false, 0);
            else start(player, session, view, definitions, orbItemId);
        }, failure -> send(player, session, "inventory_loading"));
    }

    /** 統合版の共通ウィンドウでも、現在表示されているオーブ画面の操作だけを受け取る。 */
    public boolean click(InventoryPreClickEvent event) {
        Player player = event.getPlayer();
        if (!(player.getOpenInventory() instanceof ActionMenu display)) return false;
        var menu = BedrockInventoryBridge.logical(display);
        var controls = menu.getTag(CONTROLS);
        if (controls == null || controls.owner() != player) return false;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || !available(player, sessions.get(player))) return true;
        if (event.getInventory() != display) {
            if (event.getInventory() == player.getInventory()
                    && (event.getClick() instanceof Click.Left || event.getClick() instanceof Click.Right))
                inventory.menus.clickNative(player, event.getSlot());
            return true;
        }
        var action = controls.buttons().get(event.getSlot());
        if (action != null) action.accept(event.getClick());
        return true;
    }

    private boolean available(Player player, Session session) {
        return session != null && sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.transferring && !session.reloading
                && session.character != null && session.character.gameplay();
    }

    private void start(Player player, Session session, View view, MasterData.Snapshot definitions, String itemId) {
        var orb = OrbRules.from(definitions.item(itemId));
        if (orb == null || OrbPayments.owned(view, itemId) == 0) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5289");
            return;
        }
        if (orb.type() == OrbRules.Type.ENHANCE_BOOST) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5997");
            return;
        }
        if (orb.type() == OrbRules.Type.PET_REVIVE) {
            view.entries().stream().filter(row -> itemId.equals(row.itemId()) && "BAG".equals(row.container()))
                    .findFirst().ifPresentOrElse(row -> {
                        GuiSound.SELECT.play(player);
                        revivePet.accept(player, row.id());
                    }, () -> {
                        GuiSound.DENY.play(player);
                        send(player, session, "pet_revive_bag");
                    });
            return;
        }
        if (orb.type() == OrbRules.Type.NEXUS_FUSION) {
            if (viewingOwn(player)) GuiSound.SELECT.play(player);
            openNexusFusion.accept(player);
            return;
        }
        if (!orb.type().equipment()) {
            GuiSound.DENY.play(player);
            send(player, session, "orb_unsupported_effect");
            return;
        }
        var selection = new Selection(view, definitions, orb, 0, 1, 0);
        if (targets(player, selection).isEmpty()) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5288");
        } else {
            if (viewingOwn(player)) GuiSound.SELECT.play(player);
            showTargets(player, session, selection);
        }
    }

    private void showOwned(Player player, Session session, View view, MasterData.Snapshot definitions,
                           boolean storage, int requestedPage) {
        boolean remote = OrbPayments.hasRemoteToken(view);
        String title = storage ? "ストレージ内のオーブ" : "インベントリ内のオーブ";
        var menu = menu(player, InventoryType.CHEST_6_ROW, title);
        var frame = InventoryMenusPaperArt.icon("frame", control(Material.BLACK_STAINED_GLASS_PANE, " "));
        for (int slot = 0; slot < menu.getSize(); slot++) {
            int row = slot / 9;
            int column = slot % 9;
            menu.setItemStack(slot, row == 0 || row == 5 || column == 0 || column == 8 ? frame : ItemStack.AIR);
        }
        List<ListedOrb> entries = storage ? storageOrbs(view, definitions) : ownedOrbs(view, definitions);
        var page = page(entries, requestedPage, 28);
        for (int index = 0; index < page.entries().size(); index++) {
            var entry = page.entries().get(index);
            int slot = (index / 7 + 1) * 9 + index % 7 + 1;
            var shown = item(player, session, entry.orb().master(), entry.quantity(), null);
            var quantity = Component.text("所持数: " + entry.quantity(), NamedTextColor.AQUA);
            var guide = storage ? message(session, "P_5991") : entry.orb().type() == OrbRules.Type.ENHANCE_BOOST
                    ? message(session, "P_5997") : Component.text("クリックで使用", NamedTextColor.GOLD);
            shown = storage ? append(shown, quantity, guide, message(session, "P_5996")) : append(shown, quantity, guide);
            if (storage) button(menu, slot, shown,
                    click -> withdraw(player, session, view, definitions, entry, page.index(), click));
            else left(menu, slot, shown, () -> start(player, session, view, definitions, entry.orb().id()));
        }
        if (storage) {
            var mode = quantityMode(player);
            button(menu, 47, mode.button(api.messages(), session.language, true), click -> {
                player.setTag(QTY_MODE, quantityMode(player).next());
                GuiSound.TOGGLE.play(player);
                showOwned(player, session, view, definitions, true, page.index());
            });
        }
        menu.setItemStack(INFO, InventoryMenusPaperArt.icon("inventory", control(Material.CHEST, title,
                Component.text("ページ: " + (page.index() + 1) + " / " + page.total(), NamedTextColor.GRAY))));
        if (remote) {
            var toggle = message(session, storage ? "P_5990" : "P_5989");
            var toggleIcon = ActionMenu.control(ItemStack.of(storage ? Material.CHEST : Material.ENDER_CHEST)
                    .withCustomName(toggle));
            left(menu, 51, InventoryMenusPaperArt.icon(storage ? "inventory" : "storage", toggleIcon),
                    () -> {
                        GuiSound.TOGGLE.play(player);
                        showOwned(player, session, view, definitions, !storage, 0);
                    });
        }
        navigation(player, menu, session, page, next -> showOwned(player, session, view, definitions, storage, next));
        show(player, menu);
    }

    private static List<ListedOrb> ownedOrbs(View view, MasterData.Snapshot definitions) {
        var byId = new LinkedHashMap<String, ListedOrb>();
        for (var row : view.entries()) {
            if (!OrbPayments.isNormal(row)) continue;
            var orb = OrbRules.from(definitions.item(row.itemId()));
            if (orb == null) continue;
            var entry = new ListedOrb(orb, row.quantity(), null);
            byId.merge(orb.id(), entry, (previous, added) ->
                    new ListedOrb(previous.orb(), OrbPayments.saturatedAdd(previous.quantity(), added.quantity()), null));
        }
        return List.copyOf(byId.values());
    }

    private static List<ListedOrb> storageOrbs(View view, MasterData.Snapshot definitions) {
        var storage = view.container("STORAGE");
        if (storage == null || !storage.enabled() || !OrbPayments.hasRemoteToken(view)) return List.of();
        var entries = new ArrayList<ListedOrb>();
        var rows = storage.rows().stream().sorted(Comparator
                .comparing(InventoryStore.Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(InventoryStore.Entry::id)).toList();
        for (var row : rows) {
            if (!OrbPayments.isNormal(row)) continue;
            var orb = OrbRules.from(definitions.item(row.itemId()));
            if (orb != null) entries.add(new ListedOrb(orb, row.quantity(), row.id()));
        }
        return List.copyOf(entries);
    }

    private static GuiQuantityMode quantityMode(Player player) {
        GuiQuantityMode mode = player.getTag(QTY_MODE);
        return mode == null ? GuiQuantityMode.ONE : mode;
    }

    private void withdraw(Player player, Session session, View view, MasterData.Snapshot definitions,
                          ListedOrb entry, int currentPage, Click click) {
        GuiQuantityMode mode = quantityMode(player);
        var amount = switch (click) {
            case Click.Left ignored -> switch (mode) {
                case ONE -> StorageService.Amount.ONE;
                case HALF -> StorageService.Amount.HALF;
                case STACK -> StorageService.Amount.STACK;
                case ALL -> StorageService.Amount.ALL;
            };
            case Click.Right ignored -> StorageService.Amount.HALF;
            case Click.LeftShift ignored -> StorageService.Amount.STACK;
            case Click.RightShift ignored -> StorageService.Amount.ALL;
            default -> null;
        };
        if (amount == null) return;
        if (!OrbPayments.hasRemoteToken(view)) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5993");
            return;
        }
        try {
            var shown = StorageService.view(view, definitions);
            var moved = StorageService.transfer(shown, UUID.randomUUID(), StorageService.Kind.STORAGE,
                    entry.storageEntry(), amount);
            var updated = inventory.mutateLocal(player, view, current -> moved.inventory());
            inventory.requestSave(player);
            GuiSound.SELECT.play(player);
            send(player, session, "P_5995", moved.moved());
            showOwned(player, session, updated, definitions, true, currentPage);
        } catch (StorageService.MoveRejected denied) {
            GuiSound.DENY.play(player);
            send(player, session, denied.reason() == StorageService.Reason.NO_SPACE ? "P_5992" : "P_5289");
        } catch (IOException unavailable) {
            ServerExceptions.report("OrbActions#withdraw", unavailable);
            GuiSound.DENY.play(player);
            send(player, session, "P_5290");
            open(player, null);
        }
    }

    private void showTargets(Player player, Session session, Selection selection) {
        var page = page(targets(player, selection), selection.page(), 45);
        var menu = menu(player, InventoryType.CHEST_6_ROW, "オーブ対象一覧");
        for (int slot = 0; slot < page.entries().size(); slot++) {
            Plan chosen = page.entries().get(slot);
            Target target = chosen.target();
            var icon = item(player, session, target.master(), 1, target.instance());
            if (target.equipped()) icon = append(icon, Component.text("装備中", NamedTextColor.GREEN));
            icon = switch (selection.orb().type()) {
                case ENHANCE -> append(icon, Component.text("次の強化値: +" + chosen.value(), NamedTextColor.YELLOW),
                        message(session, "P_6005", percent(chosen.baseRate()), percent(chosen.rate()), chosen.boosts()),
                        Component.text("失敗時: " + failureDescription(chosen), NamedTextColor.RED));
                case REPAIR -> append(icon, Component.text("耐久値を " + chosen.value() + " 回復", NamedTextColor.GREEN));
                case TRANSCENDENCE -> append(icon, Component.text("状態変化: " + chosen.transitionName(), NamedTextColor.LIGHT_PURPLE));
                default -> icon;
            };
            left(menu, slot, icon, () -> selectTarget(player, session, selection, chosen));
        }
        long owned = OrbPayments.owned(selection.view(), selection.orb().id());
        var orbIcon = append(item(player, session, selection.orb().master(), owned, null),
                Component.text("所持数: " + owned, NamedTextColor.AQUA),
                Component.text("使用数: " + selection.amount(), NamedTextColor.YELLOW),
                Component.text("クリックしてオーブ一覧へ", NamedTextColor.GRAY));
        left(menu, INFO, orbIcon, () -> {
            GuiSound.SELECT.play(player);
            showOwned(player, session, selection.view(), selection.masters(), false, 0);
        });
        if (selection.orb().type().batch()) {
            int max = (int) Math.clamp(owned, 1, MAX_BATCH);
            if (selection.amount() > 1) left(menu, 48,
                    InventoryMenusPaperArt.icon("decrease", control(Material.RED_CONCRETE, "使用数を減らす")),
                    () -> {
                        GuiSound.TOGGLE.play(player);
                        showTargets(player, session, new Selection(selection.view(), selection.masters(), selection.orb(),
                                page.index(), selection.amount() - 1, selection.boost()));
                    });
            if (selection.amount() < max) left(menu, 50,
                    InventoryMenusPaperArt.icon("increase", control(Material.LIME_CONCRETE, "使用数を増やす")),
                    () -> {
                        GuiSound.TOGGLE.play(player);
                        showTargets(player, session, new Selection(selection.view(), selection.masters(), selection.orb(),
                                page.index(), selection.amount() + 1, selection.boost()));
                    });
        }
        long available = OrbPayments.owned(selection.view(), OrbRules.BOOST_ITEM);
        JsonObject blackstone = selection.masters().item(OrbRules.BOOST_ITEM);
        if (selection.orb().type() == OrbRules.Type.ENHANCE && available > 0 && blackstone != null) {
            int upper = (int) Math.min(available, OrbRules.MAX_BOOST);
            var boost = append(item(player, session, blackstone, selection.boost(), null),
                    message(session, "P_5999"), message(session, "P_6000", selection.boost(), available),
                    message(session, "P_6001"));
            left(menu, 51,
                    InventoryMenusPaperArt.icon("decrease", control(Material.RED_CONCRETE,
                            api.messages().text(session.language, "orb_boost_decrease"),
                            message(session, "orb_boost_decrease_help"))),
                    () -> {
                        if (selection.boost() > 0) {
                            GuiSound.TOGGLE.play(player);
                            showTargets(player, session, new Selection(selection.view(),
                                    selection.masters(), selection.orb(), page.index(), selection.amount(),
                                    selection.boost() - 1));
                        } else {
                            GuiSound.DENY.play(player);
                        }
                    });
            button(menu, 52, boost, click -> {
                int selected = switch (click) {
                    case Click.Left ignored -> Math.min(upper, selection.boost() + 1);
                    case Click.Right ignored -> Math.max(0, selection.boost() - 1);
                    case Click.LeftShift ignored -> upper;
                    case Click.RightShift ignored -> 0;
                    default -> selection.boost();
                };
                if (selected != selection.boost()) {
                    GuiSound.TOGGLE.play(player);
                    showTargets(player, session, new Selection(selection.view(),
                            selection.masters(), selection.orb(), page.index(), selection.amount(), selected));
                } else {
                    GuiSound.DENY.play(player);
                }
            });
        }
        navigation(player, menu, session, page, next -> showTargets(player, session, new Selection(selection.view(),
                selection.masters(), selection.orb(), next, selection.amount(), selection.boost())));
        show(player, menu);
    }

    private List<Plan> targets(Player player, Selection selection) {
        var owned = new LinkedHashMap<UUID, Boolean>();
        var view = selection.view();
        view.equipped().forEach(slot -> owned.put(slot.instanceId(), true));
        var held = view.entryAt(new InventoryStore.Slot("HOTBAR", player.getHeldSlot() + 1));
        if (held != null && "EQUIPMENT".equals(held.instanceType()) && held.instanceId() != null)
            owned.put(held.instanceId(), true);
        for (var row : view.entries()) {
            if ("EQUIPMENT".equals(row.instanceType()) && row.instanceId() != null) owned.putIfAbsent(row.instanceId(), false);
        }
        var result = new ArrayList<Plan>();
        int boost = (int) Math.min(selection.boost(), OrbPayments.owned(view, OrbRules.BOOST_ITEM));
        for (var entry : owned.entrySet()) {
            var instance = view.equipmentInstance(entry.getKey());
            String id = OrbRules.text(instance, "itemId");
            if (id.isBlank()) continue;
            var master = selection.masters().item(id);
            if (master == null) continue;
            var target = new Target(entry.getKey(), master, instance, entry.getValue());
            var plan = OrbRules.plan(selection.orb(), target, selection.masters(), boost);
            if (plan != null) result.add(plan);
        }
        return result;
    }

    private void selectTarget(Player player, Session session, Selection selection, Plan plan) {
        switch (selection.orb().type()) {
            case TRANSCENDENCE -> {
                GuiSound.SELECT.play(player);
                confirmTransition(player, session, selection, plan);
            }
            case RUNE_ATTACH, RUNE_DETACH -> {
                GuiSound.SELECT.play(player);
                showRunes(player, session, selection, plan, 0);
            }
            default -> execute(player, session, selection, plan.target(), null);
        }
    }

    private void confirmTransition(Player player, Session session, Selection selection, Plan plan) {
        var menu = menu(player, InventoryType.CHEST_3_ROW, "オーブ使用確認");
        var target = plan.target();
        menu.setItemStack(11, item(player, session, target.master(), 1, target.instance()));
        var costs = plan.materials().entrySet().stream()
                .map(row -> {
                    var master = selection.masters().item(row.getKey());
                    var owned = OrbPayments.owned(selection.view(), row.getKey());
                    long required = Math.addExact(row.getValue(), row.getKey().equalsIgnoreCase(plan.orb().id()) ? 1L : 0L);
                    String name = master == null ? row.getKey() : OrbRules.text(master, "name");
                    return styled(name).append(Component.text(" " + owned + " / " + required,
                            owned < required ? NamedTextColor.RED : NamedTextColor.GRAY));
                }).toArray(Component[]::new);
        menu.setItemStack(13, control(Material.CHEST, "必要素材", costs));
        View view = selection.view();
        long gold = OrbPayments.gold(view);
        boolean hasGold = gold >= plan.gold();
        var denial = OrbPayments.transitionPaymentDenial(view, plan);
        menu.setItemStack(4, control(Material.GOLD_INGOT, "必要ゴールド",
                Component.text(gold + " / " + plan.gold(), hasGold ? NamedTextColor.GRAY : NamedTextColor.RED)));
        var confirm = denial == null
                ? InventoryMenusPaperArt.icon("confirm", control(Material.LIME_CONCRETE, plan.transitionName() + "へ状態変化"))
                : InventoryMenusPaperArt.icon("cancel", ActionMenu.control(ItemStack.of(Material.RED_CONCRETE)
                        .withCustomName("P_5299".equals(denial.key())
                                ? message(session, denial.key(), denial.gold()) : message(session, denial.key()))));
        left(menu, 15, confirm, () -> {
            if (denial == null) GuiSound.CONFIRM.play(player);
            execute(player, session, selection, target, null);
        });
        left(menu, 22, back(session, Material.CHEST, "オーブ対象一覧"), () -> {
            GuiSound.SELECT.play(player);
            showTargets(player, session, selection);
        });
        show(player, menu);
    }

    private void showRunes(Player player, Session session, Selection selection, Plan plan, int requestedPage) {
        boolean attach = selection.orb().type() == OrbRules.Type.RUNE_ATTACH;
        var target = plan.target();
        var menu = menu(player, InventoryType.CHEST_6_ROW, attach ? "ルーン装着" : "ルーン脱着");
        List<RuneChoice> choices;
        if (attach) {
            var runes = new LinkedHashMap<String, RuneChoice>();
            for (var row : selection.view().entries()) {
                if (!OrbPayments.isNormal(row) || runes.containsKey(row.itemId())) continue;
                var master = selection.masters().item(row.itemId());
                if (OrbRules.canAttach(target, master))
                    runes.put(row.itemId(), new RuneChoice(row.itemId(), null, master));
            }
            choices = List.copyOf(runes.values());
        } else choices = OrbRules.attachedRunes(target, selection.masters());
        var page = page(choices, requestedPage, 45);
        for (int index = 0; index < page.entries().size(); index++) {
            RuneChoice chosen = page.entries().get(index);
            var icon = item(player, session, chosen.master(), 1, null);
            left(menu, index, icon, () -> {
                GuiSound.SELECT.play(player);
                confirmRune(player, session, selection, plan, chosen, page.index());
            });
        }
        left(menu, INFO, back(session, Material.CHEST, "オーブ対象一覧"), () -> {
            GuiSound.SELECT.play(player);
            showTargets(player, session, selection);
        });
        navigation(player, menu, session, page, next -> showRunes(player, session, selection, plan, next));
        show(player, menu);
    }

    private void confirmRune(Player player, Session session, Selection selection, Plan plan, RuneChoice rune, int page) {
        boolean attach = rune.slot() == null;
        var target = plan.target();
        var menu = menu(player, InventoryType.CHEST_3_ROW, attach ? "ルーン装着" : "ルーン脱着");
        menu.setItemStack(10, item(player, session, target.master(), 1, target.instance()));
        menu.setItemStack(13, item(player, session, rune.master(), 1, null));
        left(menu, 16, InventoryMenusPaperArt.icon("confirm",
                        control(Material.LIME_CONCRETE, attach ? "装着する" : "取り外す")),
                () -> {
                    GuiSound.CONFIRM.play(player);
                    execute(player, session, selection, target, rune);
                });
        left(menu, 25, back(session, Material.AMETHYST_SHARD, "ルーン一覧"), () -> {
            GuiSound.SELECT.play(player);
            showRunes(player, session, selection, plan, page);
        });
        show(player, menu);
    }

    private void execute(Player player, Session session, Selection selection, Target target, RuneChoice rune) {
        if (inventory.definitions(session) != selection.masters()) {
            GuiSound.DENY.play(player);
            send(player, session, "P_6007");
            open(player, selection.orb().id());
            return;
        }
        var operations = new ArrayList<Applied>();
        View updated;
        try {
            updated = inventory.mutateLocal(player, selection.view(),
                    current -> use(current, selection, target, rune, operations));
        } catch (OrbPayments.Rejected declined) {
            GuiSound.DENY.play(player);
            if (declined.key().equals("P_5299")) send(player, session, declined.key(), declined.gold());
            else send(player, session, declined.key());
            return;
        } catch (IOException stale) {
            ServerExceptions.report("OrbActions#execute", stale);
            GuiSound.DENY.play(player);
            send(player, session, "P_5290");
            open(player, selection.orb().id());
            return;
        } catch (RuntimeException unexpected) {
            ServerExceptions.report("OrbActions#execute", unexpected);
            GuiSound.DENY.play(player);
            send(player, session, "orb_operation_error");
            return;
        }
        boolean allFailed = !operations.isEmpty() && operations.stream()
                .allMatch(op -> op.plan().orb().type() == OrbRules.Type.ENHANCE && !op.result().enhancementSucceeded());
        (allFailed ? GuiSound.DENY : GuiSound.SUCCESS).play(player);
        notifyUse(player, session, selection, updated, operations);
        if (operations.stream().anyMatch(OrbActions::advancesWeaponGuide))
            guideUse.accept(player, selection.orb().id());
        long remaining = OrbPayments.owned(updated, selection.orb().id());
        var refreshed = new Selection(updated, selection.masters(), selection.orb(), selection.page(),
                (int) Math.clamp(selection.amount(), 1, Math.max(1L, remaining)), selection.boost());
        if (remaining > 0 && !targets(player, refreshed).isEmpty()) showTargets(player, session, refreshed);
        else showOwned(player, session, updated, selection.masters(), false, 0);
    }

    private static boolean advancesWeaponGuide(Applied operation) {
        var plan = operation.plan();
        var weapon = plan.target().master().getAsJsonObject("equipment");
        return switch (plan.orb().id()) {
            case "40a00003" -> "20a00001".equals(plan.target().master().get("id").getAsString())
                    && operation.result().enhancementSucceeded()
                    && OrbRules.number(operation.result().equipment(), "enhanceLevel") == 1;
            case "40a00011" -> plan.value() > 0 && weapon != null
                    && "WEAPON".equalsIgnoreCase(weapon.get("slot").getAsString());
            default -> false;
        };
    }

    private static View use(View view, Selection selection, Target shown, RuneChoice rune, List<Applied> operations)
            throws IOException {
        View updated = view;
        for (int attempt = 0; attempt < selection.amount(); attempt++) {
            var instance = updated.equipmentInstance(shown.id());
            if (instance == null) break;
            var target = new Target(shown.id(), shown.master(), instance, shown.equipped());
            int boost = (int) Math.min(selection.boost(), OrbPayments.owned(updated, OrbRules.BOOST_ITEM));
            var plan = OrbRules.plan(selection.orb(), target, selection.masters(), boost);
            if (plan == null) break;
            var mutation = OrbRules.apply(plan, rune, ThreadLocalRandom.current());
            if (mutation == null) break;
            try {
                updated = OrbPayments.apply(updated, plan, rune, mutation);
                operations.add(new Applied(plan, mutation));
            } catch (OrbPayments.Rejected noPayment) {
                if (operations.isEmpty()) throw noPayment;
                break;
            }
        }
        if (operations.isEmpty()) throw new IOException("オーブの対象条件が変わりました");
        return updated;
    }

    private void notifyUse(Player player, Session session, Selection selection, View updated, List<Applied> operations) {
        long gold = operations.stream().mapToLong(use -> use.plan().gold()).reduce(0, OrbPayments::saturatedAdd);
        int boosts = operations.stream().mapToInt(use -> use.plan().boosts()).sum();
        if (selection.amount() > 1) {
            long failed = operations.stream().filter(use -> use.plan().orb().type() == OrbRules.Type.ENHANCE
                    && !use.result().enhancementSucceeded()).count();
            send(player, session, "P_5297", styled(selection.orb().name()), operations.size(), operations.size() - failed,
                    failed, OrbPayments.owned(updated, selection.orb().id()), gold);
        } else {
            if (gold > 0) send(player, session, "P_5298", gold);
            var use = operations.getFirst();
            var plan = use.plan();
            var result = use.result().equipment();
            var name = styled(plan.target().name());
            switch (selection.orb().type()) {
                case ENHANCE -> {
                    int level = OrbRules.number(result, "enhanceLevel");
                    if (use.result().enhancementSucceeded()) send(player, session, "P_5257", name, level, percent(plan.rate()));
                    else if (plan.failAction().isEmpty() || plan.failAction().equals("NONE"))
                        send(player, session, "P_5258", name, percent(plan.rate()));
                    else send(player, session, "P_5259", name, level, percent(plan.rate()));
                }
                case REPAIR -> send(player, session, "P_5292", name, OrbRules.number(result, "durabilityValue"),
                        OrbRules.number(result, "durabilityMax"));
                case TRANSCENDENCE -> send(player, session, "P_5287", name, styled(plan.transitionName()));
                case ENCHANT -> send(player, session, switch (selection.orb().enchantOperation()) {
                    case "REROLL_VALUE_RANDOM" -> "P_5317";
                    case "REMOVE_RANDOM" -> "P_5318";
                    case "LOCK_FIRST" -> "P_5319";
                    default -> "P_5293";
                }, name);
                default -> {}
            }
        }
        if (boosts > 0) send(player, session, "P_6006", boosts);
    }

    private Component message(Session session, String key, Object... arguments) {
        return api.messages().component(session.language, key, components(arguments));
    }

    private void send(Player player, Session session, String key, Object... arguments) {
        api.messages().sendSystem(player, session.language, key, components(arguments));
    }

    private static Component[] components(Object[] arguments) {
        return Arrays.stream(arguments).map(value -> value instanceof Component component
                ? component : Component.text(String.valueOf(value))).toArray(Component[]::new);
    }

    private static String percent(BigDecimal rate) {
        return rate.movePointRight(2).stripTrailingZeros().toPlainString();
    }

    private static String failureDescription(Plan plan) {
        return switch (plan.failAction()) {
            case "DECREASE_ONE" -> "強化値が1下がる";
            case "SET_LEVEL" -> "強化値が +" + OrbRules.number(plan.detail(), "failTargetLevel") + " になる";
            default -> "変化なし";
        };
    }

    private static <T> Page<T> page(List<T> entries, int requested, int size) {
        int total = Math.max(1, Math.ceilDiv(entries.size(), size));
        int index = Math.clamp(requested, 0, total - 1);
        int first = index * size;
        return new Page<>(entries.subList(first, Math.min(entries.size(), first + size)), index, total);
    }

    private void navigation(Player player, ActionMenu menu, Session session, Page<?> page, IntConsumer select) {
        pageButton(player, menu, session, PREVIOUS, "previous", page.index() > 0, () -> select.accept(page.index() - 1));
        pageButton(player, menu, session, NEXT, "next", page.index() + 1 < page.total(), () -> select.accept(page.index() + 1));
    }

    private void pageButton(Player player, ActionMenu menu, Session session, int slot, String role, boolean enabled, Runnable select) {
        var name = message(session, enabled ? "trash_" + role : "gui_page_disabled");
        var base = ItemStack.of(Material.PLAYER_HEAD).withCustomName(enabled ? name.color(NamedTextColor.YELLOW) : name);
        if (!enabled) base = base.withLore(message(session, "gui_page_disabled_help"));
        var icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", ActionMenu.control(base));
        if (enabled) left(menu, slot, icon, () -> {
            GuiSound.PAGE.play(player);
            select.run();
        });
        else left(menu, slot, icon, () -> GuiSound.DENY.play(player));
    }

    private ItemStack back(Session session, Material destination, String screen) {
        var base = ItemStack.of(destination).withCustomName(message(session, "gui_back_to", screen))
                .withLore(message(session, "gui_back_help"));
        return InventoryMenusPaperArt.navigation("back", ActionMenu.control(base));
    }

    private static ActionMenu menu(Player player, InventoryType type, String title) {
        var menu = new ActionMenu(type, Component.text(title, NamedTextColor.DARK_PURPLE));
        menu.setTag(CONTROLS, new Controls(player, new HashMap<>()));
        var slots = new ItemStack[menu.getSize()];
        Arrays.fill(slots, InventoryMenusPaperArt.icon("panel", control(Material.GRAY_STAINED_GLASS_PANE, " ")));
        menu.copyContents(slots);
        return menu;
    }

    private static boolean viewingOwn(Player player) {
        return player.getOpenInventory() instanceof ActionMenu display
                && BedrockInventoryBridge.logical(display).hasTag(CONTROLS);
    }

    private static void show(Player player, ActionMenu menu) {
        var current = player.getOpenInventory();
        if (current instanceof ActionMenu display && display == BedrockInventoryBridge.logical(display)
                && display.hasTag(CONTROLS) && display.getTitle().equals(menu.getTitle())
                && display.getInventoryType() == menu.getInventoryType()) {
            display.setTag(CONTROLS, menu.getTag(CONTROLS));
            display.copyContents(menu.getItemStacks());
        } else {
            boolean fresh = !viewingOwn(player);
            if (BedrockInventoryBridge.open(player, menu) != null && fresh) GuiSound.OPEN.play(player);
        }
    }

    private static void left(ActionMenu menu, int slot, ItemStack item, Runnable action) {
        button(menu, slot, item, click -> { if (click instanceof Click.Left) action.run(); });
    }

    private static void button(ActionMenu menu, int slot, ItemStack item, Consumer<Click> action) {
        menu.setItemStack(slot, item);
        menu.getTag(CONTROLS).buttons().put(slot, action);
    }

    private static ItemStack control(Material material, String name, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(styled(name)).withLore(lore));
    }

    private ItemStack item(Player player, Session session, JsonObject master, long count, JsonObject instance) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        var masters = inventory.definitions(session);
        return ItemAppearance.displayStack(master, OrbRules.text(master, "id"), OrbRules.text(master, "name"),
                count, instance != null, session.guiPackReady && !bedrock, bedrock, instance,
                masters::item, masters::characterClass);
    }

    private static ItemStack append(ItemStack item, Component... additions) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        for (var addition : additions) lore.add(addition.decoration(TextDecoration.ITALIC, false));
        return item.withLore(lore);
    }

    private static Component styled(String text) {
        return COLORS.deserialize(text.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }
}
