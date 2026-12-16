package dev.astralrecord.server.feature.inventory.item;

import dev.astralrecord.server.ServerExceptions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** ネクサスの聖典の登録・解除・合成画面と、手に持った聖典の右クリック導線を提供する。 */
public final class NexusScriptureMenus {
    private static final int PREVIOUS = 45, BACK = 49, NEXT = 53, PAGE_SIZE = 28;
    private static final Tag<Boolean> NEXUS_SCREEN = Tag.Transient("astralrecord.nexus_screen");
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();

    private enum Action {
        REGISTER, UNREGISTER, FUSE
    }

    private record Choice(UUID instanceId, String itemId, ItemStack icon, List<String> origins) {}
    private record Page<T>(List<T> entries, int index, int total) {}

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    public NexusScriptureMenus(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!event.isCancelled() && event.getHand() == PlayerHand.MAIN && openHeld(event.getPlayer())) {
                event.setCancelled(true);
            }
        });
    }

    /** ワールド上のブロック指定右クリック時にも、手に持った聖典を開けるようにする。 */
    public void registerBlockInteraction() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerBlockInteractEvent.class, event -> {
            if (!event.isCancelled() && !event.isBlockingItemUse() && event.getHand() == PlayerHand.MAIN
                    && openHeld(event.getPlayer())) {
                event.setBlockingItemUse(true);
                event.setCancelled(true);
            }
        });
    }

    public void openFusion(Player player) {
        Session session = sessions.get(player);
        if (!available(player, session)) return;
        var origin = BedrockInventoryBridge.page(player.getOpenInventory());
        inventory.readLocal(player, view -> {
            if (!available(player, session) || BedrockInventoryBridge.page(player.getOpenInventory()) != origin) return;
            showFuseBaseList(player, session, view, inventory.definitions(session), 0);
        }, failure -> send(player, session, "inventory_loading"));
    }

    private boolean openHeld(Player player) {
        if (player.getOpenInventory() != null) return false;
        Session session = sessions.gameplay(player);
        if (!available(player, session)) return false;
        int held = player.getHeldSlot();
        var item = session.character.hotbar().get(held + 1);
        if (item == null || item.instanceId() == null || !NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(item.id())) {
            return false;
        }
        if (!item.matches(player.getInventory().getItemStack(held))) return false;
        UUID scriptureId = item.instanceId();
        inventory.readLocal(player, view -> {
            if (!available(player, session) || player.getOpenInventory() != null) return;
            showMenu(player, session, view, inventory.definitions(session), scriptureId);
        }, failure -> send(player, session, "inventory_loading"));
        return true;
    }

    private void showMenu(Player player, Session session, View view, MasterData.Snapshot masters, UUID scriptureId) {
        var scripture = ownedScripture(view, scriptureId);
        if (scripture == null) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5998");
            return;
        }
        var menu = menu(InventoryType.CHEST_6_ROW, "ネクサスの聖典");
        frame(menu);
        menu.setItemStack(4, scriptureIcon(player, session, masters, scripture));
        menu.button(20, control(Material.BOOK, "&eスキルブックを登録",
                styled("&7聖典に通常のスキルブックを登録します。")),
                () -> {
                    GuiSound.SELECT.play(player);
                    showRegisterList(player, session, view, masters, scriptureId, 0);
                });
        menu.button(22, control(Material.WRITABLE_BOOK, "&e登録を解除",
                styled("&7登録中のスキルブックをバッグへ戻します。")),
                () -> {
                    GuiSound.SELECT.play(player);
                    showUnregisterList(player, session, view, masters, scriptureId, 0);
                });
        var orbMaster = masters.item(NexusScriptureGrant.ORB_ID);
        ItemStack fuseIcon = orbMaster == null
                ? control(Material.AMETHYST_SHARD, "&eネクサスのオーブで合成")
                : append(item(player, session, masters, orbMaster, 1, null)
                        .withCustomName(styled("&eネクサスのオーブで合成")),
                        styled("&7起源が重ならない別の聖典と合成します。"));
        menu.button(24, fuseIcon, () -> {
            GuiSound.SELECT.play(player);
            showFuseDonorList(player, session, view, masters, scriptureId, false, 0);
        });
        menu.button(BACK, closeButton(session), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        show(player, menu);
    }

    private void showRegisterList(Player player, Session session, View view, MasterData.Snapshot masters,
                                  UUID scriptureId, int requestedPage) {
        var scripture = ownedScripture(view, scriptureId);
        if (scripture == null) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5998");
            return;
        }
        var choices = new ArrayList<Choice>();
        for (var entry : inventoryEntries(view)) {
            if (!"EQUIPMENT".equals(entry.instanceType()) || entry.instanceId() == null) continue;
            if (NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(entry.itemId())) continue;
            var instance = view.equipmentInstance(entry.instanceId());
            if (instance == null || isProtected(instance)) continue;
            var master = masters.item(entry.itemId());
            if (!isRegistrableSkillbook(master)) continue;
            choices.add(new Choice(entry.instanceId(), entry.itemId(),
                    item(player, session, masters, master, 1, instance), List.of()));
        }
        showChoicePage(player, session, view, masters, scriptureId, Action.REGISTER, choices, requestedPage,
                false, "登録するスキルブック", () -> {
                    GuiSound.SELECT.play(player);
                    showMenu(player, session, view, masters, scriptureId);
                },
                choice -> {
                    GuiSound.SELECT.play(player);
                    showConfirm(player, session, view, masters, scriptureId, choice, Action.REGISTER, false);
                });
    }

    private void showUnregisterList(Player player, Session session, View view, MasterData.Snapshot masters,
                                    UUID scriptureId, int requestedPage) {
        var scripture = ownedScripture(view, scriptureId);
        if (scripture == null) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5998");
            return;
        }
        var choices = new ArrayList<Choice>();
        for (JsonElement element : array(scripture, "nexusRegisteredBooks")) {
            if (!(element instanceof JsonObject book)) continue;
            UUID bookId = parseUuid(text(book, "equipmentInstanceId"));
            String itemId = text(book, "itemId");
            if (bookId == null || itemId.isEmpty()) continue;
            var master = masters.item(itemId);
            var instance = view.equipmentInstance(bookId);
            ItemStack icon = master != null
                    ? item(player, session, masters, master, 1, instance)
                    : control(Material.BOOK, itemId);
            choices.add(new Choice(bookId, itemId, icon, List.of()));
        }
        showChoicePage(player, session, view, masters, scriptureId, Action.UNREGISTER, choices, requestedPage,
                false, "解除するスキルブック", () -> {
                    GuiSound.SELECT.play(player);
                    showMenu(player, session, view, masters, scriptureId);
                },
                choice -> {
                    GuiSound.SELECT.play(player);
                    showConfirm(player, session, view, masters, scriptureId, choice, Action.UNREGISTER, false);
                });
    }

    private void showFuseBaseList(Player player, Session session, View view, MasterData.Snapshot masters,
                                  int requestedPage) {
        var choices = new ArrayList<Choice>();
        for (var entry : inventoryEntries(view)) {
            if (!"EQUIPMENT".equals(entry.instanceType()) || entry.instanceId() == null) continue;
            if (!NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(entry.itemId())) continue;
            var instance = view.equipmentInstance(entry.instanceId());
            if (instance == null) continue;
            var origins = origins(instance);
            if (origins.isEmpty()) continue;
            choices.add(new Choice(entry.instanceId(), entry.itemId(),
                    scriptureIcon(player, session, masters, instance), origins));
        }
        showChoicePage(player, session, view, masters, null, Action.FUSE, choices, requestedPage,
                true, "残す聖典を選ぶ", () -> {
                    GuiSound.CLOSE.play(player);
                    player.closeInventory();
                },
                choice -> {
                    GuiSound.SELECT.play(player);
                    showFuseDonorList(player, session, view, masters, choice.instanceId(), true, 0);
                });
    }

    private void showFuseDonorList(Player player, Session session, View view, MasterData.Snapshot masters,
                                   UUID baseId, boolean fromOrb, int requestedPage) {
        var base = ownedScripture(view, baseId);
        if (base == null) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5998");
            return;
        }
        var baseOrigins = origins(base);
        var choices = new ArrayList<Choice>();
        for (var entry : inventoryEntries(view)) {
            if (!"EQUIPMENT".equals(entry.instanceType()) || entry.instanceId() == null) continue;
            if (!NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(entry.itemId())) continue;
            if (baseId.equals(entry.instanceId())) continue;
            var donor = view.equipmentInstance(entry.instanceId());
            if (donor == null || isProtected(donor)) continue;
            var donorOrigins = origins(donor);
            if (!canFuse(baseId, baseOrigins, entry.instanceId(), donorOrigins)) continue;
            choices.add(new Choice(entry.instanceId(), entry.itemId(),
                    scriptureIcon(player, session, masters, donor), donorOrigins));
        }
        Runnable back = () -> {
            GuiSound.SELECT.play(player);
            if (fromOrb) showFuseBaseList(player, session, view, masters, 0);
            else showMenu(player, session, view, masters, baseId);
        };
        showChoicePage(player, session, view, masters, baseId, Action.FUSE, choices, requestedPage,
                fromOrb, "素材にする聖典を選ぶ", back,
                choice -> {
                    GuiSound.SELECT.play(player);
                    showConfirm(player, session, view, masters, baseId, choice, Action.FUSE, fromOrb);
                });
    }

    private void showChoicePage(Player player, Session session, View view, MasterData.Snapshot masters,
                                UUID scriptureId, Action action, List<Choice> choices, int requestedPage,
                                boolean fromOrb, String title, Runnable backAction,
                                java.util.function.Consumer<Choice> onSelect) {
        var menu = menu(InventoryType.CHEST_6_ROW, title);
        frame(menu);
        var page = page(choices, requestedPage, PAGE_SIZE);
        if (choices.isEmpty()) {
            menu.setItemStack(22, control(Material.BARRIER, "&c選べる本がありません"));
        } else {
            for (int index = 0; index < page.entries().size(); index++) {
                int slot = (index / 7 + 1) * 9 + index % 7 + 1;
                Choice choice = page.entries().get(index);
                menu.button(slot, choice.icon(), () -> onSelect.accept(choice));
            }
        }
        navigation(player, menu, session, page, next -> {
            switch (action) {
                case REGISTER -> showRegisterList(player, session, view, masters, scriptureId, next);
                case UNREGISTER -> showUnregisterList(player, session, view, masters, scriptureId, next);
                case FUSE -> {
                    if (scriptureId == null) showFuseBaseList(player, session, view, masters, next);
                    else showFuseDonorList(player, session, view, masters, scriptureId, fromOrb, next);
                }
            }
        });
        menu.button(BACK, scriptureId == null ? closeButton(session) : backButton(session), backAction);
        show(player, menu);
    }

    private void showConfirm(Player player, Session session, View view, MasterData.Snapshot masters,
                             UUID scriptureId, Choice choice, Action action, boolean fromOrb) {
        var base = ownedScripture(view, scriptureId);
        if (base == null) {
            GuiSound.DENY.play(player);
            send(player, session, "P_5998");
            return;
        }
        String title = switch (action) {
            case REGISTER -> "スキルブックを登録";
            case UNREGISTER -> "登録を解除";
            case FUSE -> "聖典の合成を確認";
        };
        var menu = menu(InventoryType.CHEST_6_ROW, title);
        frame(menu);
        menu.setItemStack(20, scriptureIcon(player, session, masters, base));
        menu.setItemStack(24, choice.icon());
        ItemStack confirm = InventoryMenusPaperArt.icon("confirm", control(Material.LIME_CONCRETE, "&a確定"));
        if (action == Action.FUSE) {
            var donor = ownedScripture(view, choice.instanceId());
            if (donor == null || isProtected(donor)) {
                GuiSound.DENY.play(player);
                send(player, session, "P_5998");
                return;
            }
            var merged = new ArrayList<>(origins(base));
            merged.addAll(origins(donor));
            confirm = confirm.withLore(
                    styled("&7合成後の起源: &f" + String.join("、", merged.stream()
                            .map(NexusScriptureGrant::originName).toList())),
                    styled("&7登録枠: &f" + merged.size()),
                    styled("&e右側の聖典とネクサスのオーブ1個を消費します"));
        }
        menu.button(31, confirm, () -> {
            GuiSound.CONFIRM.play(player);
            submit(player, session, scriptureId, choice.instanceId(), action);
        });
        menu.button(BACK, backButton(session), () -> {
            GuiSound.CANCEL.play(player);
            switch (action) {
                case REGISTER -> showRegisterList(player, session, view, masters, scriptureId, 0);
                case UNREGISTER -> showUnregisterList(player, session, view, masters, scriptureId, 0);
                case FUSE -> showFuseDonorList(player, session, view, masters, scriptureId, fromOrb, 0);
            }
        });
        show(player, menu);
    }

    private void submit(Player player, Session session, UUID scriptureId, UUID bookId, Action action) {
        if (!available(player, session)) return;
        UUID account = session.character.accountId();
        long generation = session.characterGeneration;
        if (!pending.add(account)) return;
        player.closeInventory();
        inventory.external.submit(player, account, true, saved -> {
            var scripture = ownedScripture(saved, scriptureId);
            if (scripture == null) throw new LocalRejection("NOT_ELIGIBLE");
            UUID returnInventoryId = null;
            Integer returnSlotIndex = null;
            if (action == Action.UNREGISTER) {
                var target = NexusScriptureGrant.firstEmptyBagSlot(saved);
                if (target == null) throw new LocalRejection("INVENTORY_FULL");
                returnInventoryId = target.inventoryId();
                returnSlotIndex = target.slotIndex();
            } else {
                var targetBook = ownedEntry(saved, bookId);
                if (targetBook == null) throw new LocalRejection("NOT_ELIGIBLE");
            }
            UUID operationId = UUID.randomUUID();
            UUID finalReturnInventory = returnInventoryId;
            Integer finalReturnSlot = returnSlotIndex;
            return new dev.astralrecord.server.feature.inventory.ExternalInventoryActions.Request() {
                @Override
                public JsonObject submit() throws IOException {
                    return api.applyEquipmentNexusOperation(operationId, account, scriptureId, bookId,
                            action.name(), finalReturnInventory, finalReturnSlot);
                }

                @Override
                public JsonObject findReceipt() throws IOException {
                    return api.findEquipmentNexusOperation(operationId, account);
                }
            };
        }).whenComplete((receipt, failure) -> {
            pending.remove(account);
            if (failure != null && !(failure instanceof LocalRejection)
                    && !(failure.getCause() instanceof LocalRejection)) {
                ServerExceptions.report("NexusScriptureMenus#submit", failure);
            }
            sessions.onTick(player, session, () -> {
                if (!available(player, session) || session.characterGeneration != generation
                        || !account.equals(session.character.accountId())) return;
                if (failure != null) {
                    if (failure instanceof LocalRejection local) {
                        notifyFailure(player, session, local.code);
                        return;
                    }
                    if (failure.getCause() instanceof LocalRejection local) {
                        notifyFailure(player, session, local.code);
                        return;
                    }
                    notifyFailure(player, session, null);
                    return;
                }
                String result = receipt == null ? "" : text(receipt, "result");
                if ("SUCCESS".equals(result)) {
                    GuiSound.SUCCESS.play(player);
                    send(player, session, "P_6002");
                } else {
                    notifyFailure(player, session, result);
                }
            });
        });
    }

    private void notifyFailure(Player player, Session session, String code) {
        GuiSound.DENY.play(player);
        String reason = switch (code == null ? "" : code) {
            case "CAPACITY_FULL" -> "登録枠の上限に達しています。";
            case "DUPLICATE_ORIGIN" -> "同じ起源を持つ聖典は合成できません。";
            case "DUPLICATE_SKILL" -> "同じスキルがすでに登録されています。";
            case "INVENTORY_FULL" -> "返却するスキルブックの空き枠がありません。";
            case "PAYMENT_UNAVAILABLE" -> "ネクサスのオーブを所持していません。";
            case "OPERATION_CONFLICT" -> "別の操作が競合しています。時間をおいて再度お試しください。";
            default -> "編集できる状態か、所持品を確認してください。";
        };
        send(player, session, "P_6003", Component.text(reason));
    }

    private static final class LocalRejection extends IOException {
        final String code;
        LocalRejection(String code) {
            super(code);
            this.code = code;
        }
    }

    private static List<Entry> inventoryEntries(View view) {
        var entries = new ArrayList<Entry>();
        var bag = view.container("BAG");
        if (bag != null && bag.enabled()) entries.addAll(bag.rows());
        var hotbar = view.container("HOTBAR");
        if (hotbar != null && hotbar.enabled()) {
            for (var row : hotbar.rows()) {
                if (row.slot() != null && row.slot() >= 1 && row.slot() <= 9) entries.add(row);
            }
        }
        return entries;
    }

    private static Entry ownedEntry(View view, UUID instanceId) {
        for (var entry : inventoryEntries(view)) {
            if (instanceId.equals(entry.instanceId())) return entry;
        }
        return null;
    }

    private static JsonObject ownedScripture(View view, UUID scriptureId) {
        var entry = ownedEntry(view, scriptureId);
        if (entry == null || !NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(entry.itemId())) return null;
        return view.equipmentInstance(scriptureId);
    }

    private static boolean isRegistrableSkillbook(JsonObject master) {
        if (master == null || !(master.get("equipment") instanceof JsonObject gear)) return false;
        if (!"SKILLBOOK".equalsIgnoreCase(text(gear, "slot"))) return false;
        return array(gear, "usableSkills").size() == 1;
    }

    private static boolean canFuse(UUID baseId, List<String> baseOrigins, UUID donorId, List<String> donorOrigins) {
        if (baseId.equals(donorId) || baseOrigins.isEmpty() || donorOrigins.isEmpty()) return false;
        if (baseOrigins.size() + donorOrigins.size() > NexusScriptureGrant.MAX_ORIGINS) return false;
        if (!Collections.disjoint(baseOrigins, donorOrigins)) return false;
        var combined = new ArrayList<>(baseOrigins);
        combined.addAll(donorOrigins);
        return NexusScriptureGrant.encodedOriginsJsonLength(combined) <= 100;
    }

    private static List<String> origins(JsonObject instance) {
        var list = new ArrayList<String>();
        for (JsonElement element : array(instance, "nexusOrigins")) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String value = element.getAsString().strip();
                if (!value.isEmpty()) list.add(value);
            }
        }
        return list;
    }

    private static boolean isProtected(JsonObject instance) {
        return instance.get("isProtected") instanceof JsonPrimitive primitive
                && primitive.isBoolean() && primitive.getAsBoolean();
    }

    private ItemStack scriptureIcon(Player player, Session session, MasterData.Snapshot masters, JsonObject instance) {
        var master = masters.item(NexusScriptureGrant.ITEM_ID);
        return master == null
                ? control(Material.ENCHANTED_BOOK, "&6ネクサスの聖典")
                : item(player, session, masters, master, 1, instance);
    }

    private ItemStack item(Player player, Session session, MasterData.Snapshot masters, JsonObject master,
                           long count, JsonObject instance) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        return ItemAppearance.displayStack(master, text(master, "id"), text(master, "name"),
                count, instance != null, session.guiPackReady && !bedrock, bedrock, instance,
                masters::item, masters::characterClass);
    }

    private boolean available(Player player, Session session) {
        return session != null && sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.transferring && !session.reloading
                && session.character != null && session.character.gameplay();
    }

    private void send(Player player, Session session, String key, Object... arguments) {
        api.messages().sendSystem(player, session.language, key, Arrays.stream(arguments)
                .map(v -> v instanceof Component component ? component : Component.text(String.valueOf(v)))
                .toArray(Component[]::new));
    }

    private Component message(Session session, String key, Object... arguments) {
        return api.messages().component(session.language, key, Arrays.stream(arguments)
                .map(v -> v instanceof Component component ? component : Component.text(String.valueOf(v)))
                .toArray(Component[]::new));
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

    private void pageButton(Player player, ActionMenu menu, Session session, int slot, String role,
                            boolean enabled, Runnable select) {
        var name = message(session, enabled ? "trash_" + role : "gui_page_disabled");
        var base = ItemStack.of(Material.PLAYER_HEAD).withCustomName(enabled ? name.color(NamedTextColor.YELLOW) : name);
        if (!enabled) base = base.withLore(message(session, "gui_page_disabled_help"));
        var icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", ActionMenu.control(base));
        if (enabled) menu.button(slot, icon, () -> {
            GuiSound.PAGE.play(player);
            select.run();
        });
        else menu.button(slot, icon, () -> GuiSound.DENY.play(player));
    }

    private ItemStack backButton(Session session) {
        var base = ItemStack.of(Material.ARROW).withCustomName(styled("&e戻る"))
                .withLore(message(session, "gui_back_help"));
        return InventoryMenusPaperArt.navigation("back", ActionMenu.control(base));
    }

    private ItemStack closeButton(Session session) {
        return InventoryMenusPaperArt.navigation("close",
                control(Material.BARRIER, "&c閉じる"));
    }

    private static ActionMenu menu(InventoryType type, String title) {
        var menu = new ActionMenu(type, Component.text(title, NamedTextColor.DARK_PURPLE));
        menu.setTag(NEXUS_SCREEN, Boolean.TRUE);
        var slots = new ItemStack[menu.getSize()];
        Arrays.fill(slots, InventoryMenusPaperArt.icon("panel", control(Material.GRAY_STAINED_GLASS_PANE, " ")));
        menu.copyContents(slots);
        return menu;
    }

    private static void frame(ActionMenu menu) {
        var border = InventoryMenusPaperArt.icon("frame", control(Material.BLACK_STAINED_GLASS_PANE, " "));
        for (int slot = 0; slot < menu.getSize(); slot++) {
            int row = slot / 9;
            int column = slot % 9;
            if (row == 0 || row == 5 || column == 0 || column == 8) menu.setItemStack(slot, border);
        }
    }

    private static void show(Player player, ActionMenu menu) {
        var current = player.getOpenInventory();
        boolean viewing = current instanceof ActionMenu display
                && Boolean.TRUE.equals(BedrockInventoryBridge.logical(display).getTag(NEXUS_SCREEN));
        if (current instanceof ActionMenu display && display == BedrockInventoryBridge.logical(display)
                && display.refreshFrom(menu)) {
            return;
        }
        if (BedrockInventoryBridge.open(player, menu) != null && !viewing) GuiSound.OPEN.play(player);
    }

    private static ItemStack control(Material material, String name, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(styled(name)).withLore(lore));
    }

    private static ItemStack append(ItemStack item, Component... additions) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        for (var addition : additions) lore.add(addition.decoration(TextDecoration.ITALIC, false));
        return item.withLore(lore);
    }

    private static Component styled(String text) {
        return COLORS.deserialize(text.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }

    private static JsonArray array(JsonObject object, String key) {
        return object != null && object.get(key) instanceof JsonArray value ? value : new JsonArray();
    }

    private static String text(JsonObject object, String key) {
        return object != null && object.get(key) instanceof JsonPrimitive primitive && primitive.isString()
                ? primitive.getAsString() : "";
    }

    private static UUID parseUuid(String value) {
        try {
            return value == null || value.isBlank() ? null : UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
