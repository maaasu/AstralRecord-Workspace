package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Slot;
import dev.astralrecord.server.feature.skill.disk.CastDiskMenu;
import dev.astralrecord.server.feature.skill.disk.CastDiskSettings;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

/** 所持しているスキルキャストディスクから、指定武器とアクティブ枠を使う。 */
public final class SkillDisks {
    private record Held(Session session, UUID account, int slot, CharacterState.Item item) {}

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final SkillActions skills;
    private final ConcurrentHashMap<Player, UUID> pending = new ConcurrentHashMap<>();

    public SkillDisks(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory, SkillActions skills) {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.inventory = inventory;
        this.skills = skills;
    }

    public void register(EventNode<Event> events) {
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!event.isCancelled() && event.getHand() == PlayerHand.MAIN && use(event.getPlayer())) event.setCancelled(true);
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            if (!event.isCancelled() && !event.isBlockingItemUse() && event.getHand() == PlayerHand.MAIN && use(event.getPlayer())) {
                event.setBlockingItemUse(true);
                event.setCancelled(true);
            }
        });
    }

    public boolean attack(Player player) {
        var held = held(player);
        if (held == null || player.getOpenInventory() != null) return false;
        var loadout = skills.loadout(player);
        if (loadout == null) {
            message(player, held, "skill_loading");
            return true;
        }
        var settings = CastDiskSettings.read(held.item().metadata());
        if (!settings.complete(loadout.activeSlotCount())) {
            open(player, held, loadout);
            return true;
        }
        var instance = held.item().instance();
        if (instance == null || !(instance.get("durabilityValue") instanceof com.google.gson.JsonPrimitive durability)
                || !durability.isNumber() || durability.getAsInt() <= 0) {
            message(player, held, "skill_disk_no_durability");
            return true;
        }
        if (!canUse(player, held)) {
            message(player, held, "skill_disk_unavailable");
            return true;
        }
        var operation = UUID.randomUUID();
        if (pending.putIfAbsent(player, operation) != null) return true;
        boolean started = false;
        try {
            started = skills.castFromDisk(player, settings.actionSlotIndex(), settings.weaponHotbarSlot(),
                    () -> sameDisk(player, held) && canUse(player, held),
                    result -> {
                        try {
                            if (result == SkillCasting.Result.ACCEPTED) consume(player, held);
                        } finally {
                            pending.remove(player, operation);
                        }
                    });
        } finally {
            if (!started) pending.remove(player, operation);
        }
        return true;
    }

    private boolean canUse(Player player, Held held) {
        var session = held.session();
        return !session.inventoryOperationPending() && !session.inventory.blocked()
                && api.hasCharacterRuntime(player.getUuid(), held.account(), session.leaseId);
    }

    private boolean use(Player player) {
        var held = held(player);
        if (held == null || player.getOpenInventory() != null) return false;
        var loadout = skills.loadout(player);
        if (loadout == null) message(player, held, "skill_loading");
        else open(player, held, loadout);
        return true;
    }

    private Held held(Player player) {
        if (player.isDead()) return null;
        var session = sessions.get(player);
        if (session == null || session.joining || session.transferring || session.reloading) return null;
        var character = session.character;
        if (character == null || !character.gameplay()) return null;
        int slot = player.getHeldSlot();
        var item = character.hotbar().get(slot + 1);
        if (item == null || item.instanceId() == null || !CastDiskSettings.isSkillDisk(masters.snapshot().item(item.id()))
                || !item.matches(player.getItemInMainHand())) return null;
        return new Held(session, character.accountId(), slot, item);
    }

    public boolean isHeld(Player player) { return held(player) != null; }

    private boolean sameDisk(Player player, Held expected) {
        var held = held(player);
        return held != null && held.session() == expected.session() && held.account().equals(expected.account())
                && held.slot() == expected.slot() && held.item().instanceId().equals(expected.item().instanceId())
                && Objects.equals(held.item().metadata(), expected.item().metadata());
    }

    private void open(Player player, Held held, SkillLoadout loadout) {
        CastDiskSettings settings = CastDiskSettings.read(held.item().metadata());
        var denied = skills.skillDisplayDenial(player);
        boolean themed = skills.skillIconsReady(player);
        var tooltips = skills.skillTooltips(player);
        CastDiskMenu.open(player, settings, loadout.activeSlotCount(),
                index -> actionIcon(loadout, index, denied, themed, tooltips),
                change -> saveSettings(player, held, loadout, change));
    }

    private ItemStack actionIcon(SkillLoadout loadout, int index,
                                 Function<SkillDefinition, Component> denied, boolean themed, SkillGuiIcons.Tooltip tooltips) {
        String binding = loadout.selectedPreset().active().get(index);
        if (binding == null) return ItemStack.AIR;
        if (SkillLoadout.NORMAL_ATTACK.equals(binding))
            return SkillGuiIcons.tooltip(SkillGuiIcons.normalAttack(Material.IRON_SWORD, themed), binding, tooltips);
        var learned = loadout.learned(binding);
        var master = learned == null ? null : masters.snapshot().skill(learned.id());
        if (master == null) return SkillGuiIcons.skill(binding,
                ItemStack.of(Material.BOOK).withCustomName(Component.text(learned == null ? "未習得スキル" : "未登録のスキル")),
                learned != null, Component.text("スキルの情報を確認できません"), themed);
        var definition = new SkillDefinition(master);
        var icon = SkillGuiIcons.skill(definition.id(),
                ItemAppearance.from(master).stack(1, true).withCustomName(definition.name()), true, denied.apply(definition), themed);
        return SkillGuiIcons.tooltip(icon, definition.id(), tooltips);
    }

    private void saveSettings(Player player, Held held, SkillLoadout loadout, CastDiskSettings change) {
        var session = held.session();
        if (!sameDisk(player, held) || skills.loadout(player) != loadout || !canUse(player, held)
                || pending.containsKey(player) || change.equals(CastDiskSettings.read(held.item().metadata()))) return;
        try {
            var view = session.inventory.view();
            var row = findRow(held, view);
            inventory.mutateLocal(player, view,
                    current -> InventoryStore.configureSkillDisk(current, row, change, loadout.activeSlotCount()));
        } catch (IOException | RuntimeException failed) {
            ServerExceptions.report("SkillDisks#saveSettings", failed);
            message(player, held, "skill_save_failed");
        }
        var updated = held(player);
        if (updated != null && updated.session() == session && updated.account().equals(held.account())
                && updated.slot() == held.slot() && updated.item().instanceId().equals(held.item().instanceId())
                && skills.loadout(player) == loadout) open(player, updated, loadout);
        else player.closeInventory();
    }

    private void consume(Player player, Held held) {
        try {
            var view = held.session().inventory.view();
            var row = findRow(held, view);
            inventory.mutateLocal(player, view, current -> InventoryStore.wearSkillDisk(current, row));
        } catch (IOException | RuntimeException failed) {
            ServerExceptions.report("SkillDisks#consume", failed);
            message(player, held, "skill_disk_unavailable");
        }
    }

    private static InventoryStore.Entry findRow(Held held, InventoryStore.View view) throws IOException {
        var row = view == null ? null : view.entryAt(new Slot("HOTBAR", held.slot() + 1));
        if (row == null || !held.account().equals(view.accountId()) || !held.item().instanceId().equals(row.instanceId())
                || !Objects.equals(held.item().metadata(), row.metadata())) {
            throw new IOException("キャストディスクの所持行が変わりました");
        }
        return row;
    }

    public void forget(Player player) { pending.remove(player); }

    private void message(Player player, Held held, String key) {
        player.sendMessage(api.messages().withSystemPrefix(held.session().language,
                api.messages().component(held.session().language, key).colorIfAbsent(NamedTextColor.RED)));
    }
}
