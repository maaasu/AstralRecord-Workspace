package io.github.maaasu.astralRecord.feature.item.gui;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.model.NexusScripture;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.service.NexusScriptureService;
import io.github.maaasu.astralRecord.feature.item.service.NexusScriptureService.Action;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 聖典の登録、解除、ネクサスのオーブによる合成を操作する画面です。 */
public final class NexusScriptureGui implements Listener {
    private static final int PAGE_SIZE = 45;
    private final AstralRecord plugin;
    private final InventoryService inventory;
    private final ItemService items;
    private final ItemStackFactory stacks;
    private final NexusScriptureService service;
    private final Set<UUID> pending = new HashSet<>();

    public NexusScriptureGui(AstralRecord plugin, InventoryService inventory, ItemService items,
                             ItemStackFactory stacks, NexusScriptureService service) {
        this.plugin = plugin;
        this.inventory = inventory;
        this.items = items;
        this.stacks = stacks;
        this.service = service;
    }

    public void openScripture(Player player, AstPlayer owner, UUID scripture) {
        UUID accountId = owner.getAccount().getUuid();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (isCurrent(player, owner, accountId)) showMenu(player, owner, scripture);
        });
    }

    public void openFusion(Player player, AstPlayer owner) {
        UUID accountId = owner.getAccount().getUuid();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (isCurrent(player, owner, accountId)) showList(player, owner, null, Action.FUSE, 0);
        });
    }

    private void showMenu(Player player, AstPlayer owner, UUID scripture) {
        if (!isCurrent(player, owner)) return;
        EquipmentInstance book = ownedScripture(owner, scripture);
        if (book == null) {
            PlayerMessageService.getInstance().send(player, PlayerMsgId.P_5998);
            return;
        }
        Screen screen = new Screen(owner, "ネクサスの聖典");
        screen.inventory.setItem(4, display(book));
        screen.button(20, icon(Material.BOOK, "スキルブックを登録"), () -> showList(player, owner, scripture, Action.REGISTER, 0));
        screen.button(22, icon(Material.WRITABLE_BOOK, "登録を解除"), () -> showList(player, owner, scripture, Action.UNREGISTER, 0));
        ItemModel orb = items.findLoadedById(NexusScripture.ORB_ID);
        ItemStack fuse = orb == null ? new ItemStack(Material.AMETHYST_SHARD) : stacks.create(orb, 1);
        fuse.editMeta(meta -> meta.displayName(label("ネクサスのオーブで合成")));
        screen.button(24, fuse, () -> showList(player, owner, scripture, Action.FUSE, 0));
        player.openInventory(screen.inventory);
    }

    private void showList(Player player, AstPlayer owner, UUID scripture, Action action, int page) {
        if (!isCurrent(player, owner)) return;
        EquipmentInstance base = scripture == null ? null : ownedScripture(owner, scripture);
        if (scripture != null && base == null) return;
        String title = switch (action) {
            case REGISTER -> "登録するスキルブック";
            case UNREGISTER -> "解除するスキルブック";
            case FUSE -> base == null ? "残す聖典を選ぶ" : "素材にする聖典を選ぶ";
        };
        Screen screen = new Screen(owner, title);
        List<Choice> choices = new ArrayList<>();
        if (action == Action.UNREGISTER && base != null) {
            for (var book : base.getNexusRegisteredBooks()) {
                ItemModel item = items.findLoadedById(book.getItemId());
                if (item != null) choices.add(new Choice(UUID.fromString(book.getEquipmentInstanceId()), stacks.create(item, 1)));
            }
        } else {
            for (EquipmentInstance book : inventory.getInventorySkillbooks(owner.getAccount().getUuid())) {
                boolean nexus = NexusScripture.ITEM_ID.equals(book.getItemId());
                if (action == Action.REGISTER && !nexus && !book.isProtected()
                    || action == Action.FUSE && nexus && !book.getNexusOrigins().isEmpty()
                    && (base == null || !book.isProtected() && canFuse(base, book))) {
                    choices.add(new Choice(UUID.fromString(book.getEquipmentInstanceId()), display(book)));
                }
            }
        }
        if (choices.isEmpty()) screen.inventory.setItem(22, icon(Material.BARRIER, "選べる本がありません"));
        int first = page * PAGE_SIZE;
        for (int index = first; index < Math.min(first + PAGE_SIZE, choices.size()); index++) {
            Choice choice = choices.get(index);
            screen.button(index - first, choice.icon(), () -> {
                if (base == null) showList(player, owner, choice.id(), action, 0);
                else showConfirm(player, owner, base, choice, action);
            });
        }
        if (page > 0) screen.button(45, icon(Material.ARROW, "前のページ"), () -> showList(player, owner, scripture, action, page - 1));
        if (first + PAGE_SIZE < choices.size()) {
            screen.button(53, icon(Material.ARROW, "次のページ"), () -> showList(player, owner, scripture, action, page + 1));
        }
        screen.button(49, icon(Material.BARRIER, "戻る"), () -> {
            if (scripture == null) player.closeInventory();
            else showMenu(player, owner, scripture);
        });
        player.openInventory(screen.inventory);
    }

    private void showConfirm(Player player, AstPlayer owner, EquipmentInstance base, Choice choice, Action action) {
        UUID scripture = UUID.fromString(base.getEquipmentInstanceId());
        Screen screen = new Screen(owner, switch (action) {
            case REGISTER -> "スキルブックを登録";
            case UNREGISTER -> "登録を解除";
            case FUSE -> "聖典の合成を確認";
        });
        screen.inventory.setItem(11, display(base));
        screen.inventory.setItem(15, choice.icon());
        ItemStack confirm = icon(Material.LIME_DYE, "確定");
        if (action == Action.FUSE) {
            EquipmentInstance donor = ownedScripture(owner, choice.id());
            if (donor == null || !canFuse(base, donor)) return;
            var merged = new ArrayList<>(base.getNexusOrigins());
            merged.addAll(donor.getNexusOrigins());
            confirm.lore(List.of(label("合成後の起源  " + merged.stream().map(NexusScripture::originName)
                .collect(Collectors.joining("、"))), label("登録枠  " + merged.size()),
                label("右側の聖典とネクサスのオーブ1個を消費します")));
        }
        screen.button(31, confirm, () -> submit(player, owner, scripture, choice.id(), action));
        screen.button(49, icon(Material.BARRIER, "戻る"), () -> showList(player, owner, scripture, action, 0));
        player.openInventory(screen.inventory);
    }

    private void submit(Player player, AstPlayer owner, UUID scripture, UUID book, Action action) {
        UUID account = owner.getAccount().getUuid();
        if (!isCurrent(player, owner) || !pending.add(account)) return;
        player.closeInventory();
        service.execute(owner, scripture, action, book).whenComplete((result, failure) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                pending.remove(account);
                if (!isCurrent(player, owner, account)) return;
                boolean success = failure == null && "SUCCESS".equals(result);
                if (success) {
                    inventory.applyCommittedEquipmentExchangeToGui(owner);
                    PlayerMessageService.getInstance().send(player, PlayerMsgId.P_6002);
                } else {
                    String reason = switch (result == null ? "" : result) {
                        case "CAPACITY_FULL" -> "登録枠の上限に達しています。";
                        case "DUPLICATE_ORIGIN" -> "同じ起源を持つ聖典は合成できません。";
                        case "DUPLICATE_SKILL" -> "同じスキルがすでに登録されています。";
                        case "INVENTORY_FULL" -> "返却するスキルブックの空き枠がありません。";
                        case "PAYMENT_UNAVAILABLE" -> "ネクサスのオーブを所持していません。";
                        default -> "編集できる状態か、所持品を確認してください。";
                    };
                    PlayerMessageService.getInstance().send(player, PlayerMsgId.P_6003, reason);
                }
            });
        });
    }

    private EquipmentInstance ownedScripture(AstPlayer owner, UUID id) {
        return inventory.getInventorySkillbooks(owner.getAccount().getUuid()).stream()
            .filter(book -> NexusScripture.ITEM_ID.equals(book.getItemId())
                && id.toString().equalsIgnoreCase(book.getEquipmentInstanceId()))
            .findFirst().orElse(null);
    }

    private static boolean canFuse(EquipmentInstance base, EquipmentInstance donor) {
        return !base.getEquipmentInstanceId().equals(donor.getEquipmentInstanceId())
            && !base.getNexusOrigins().isEmpty()
            && base.getNexusOrigins().size() + donor.getNexusOrigins().size() <= NexusScripture.MAX_ORIGINS
            && Collections.disjoint(base.getNexusOrigins(), donor.getNexusOrigins());
    }

    private ItemStack display(EquipmentInstance book) {
        ItemModel item = items.findLoadedById(book.getItemId());
        return item == null ? icon(Material.BOOK, book.getItemId()) : stacks.create(item, book, 1);
    }

    private static boolean isCurrent(Player player, AstPlayer owner) {
        return player.isOnline() && AstPlayerCache.get(player) == owner && AccountModeGuard.isGameplayPlayer(owner);
    }

    private static boolean isCurrent(Player player, AstPlayer owner, UUID accountId) {
        return isCurrent(player, owner) && accountId.equals(owner.getAccount().getUuid());
    }

    private static ItemStack icon(Material material, String name) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> meta.displayName(label(name)));
        return item;
    }

    private static Component label(String name) {
        return Component.text(name, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Screen screen)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !isCurrent(player, screen.owner, screen.accountId)) return;
        if (!event.getClick().isLeftClick() || event.isShiftClick()) return;
        Runnable action = screen.actions.get(event.getRawSlot());
        if (action != null) Bukkit.getScheduler().runTask(plugin, () -> {
            if (isCurrent(player, screen.owner, screen.accountId) && player.getOpenInventory().getTopInventory().equals(screen.inventory)
                && !pending.contains(screen.accountId)) {
                action.run();
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Screen) event.setCancelled(true);
    }

    private record Choice(UUID id, ItemStack icon) {
    }

    private static final class Screen implements InventoryHolder {
        final AstPlayer owner;
        final UUID accountId;
        final Inventory inventory;
        final Map<Integer, Runnable> actions = new HashMap<>();

        Screen(AstPlayer owner, String title) {
            this.owner = owner;
            this.accountId = owner.getAccount().getUuid();
            this.inventory = Bukkit.createInventory(this, 54, Component.text(title));
        }

        void button(int slot, ItemStack icon, Runnable action) {
            inventory.setItem(slot, icon);
            actions.put(slot, action);
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }
}
