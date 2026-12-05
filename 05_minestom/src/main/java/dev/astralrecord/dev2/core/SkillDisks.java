package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.feature.skill.disk.CastDiskDurability;
import dev.astralrecord.dev2.feature.skill.disk.CastDiskMenu;
import dev.astralrecord.dev2.feature.skill.disk.CastDiskSettings;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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

/** 所持しているスキルキャストディスクから、指定武器とアクティブ枠を使う。 */
final class SkillDisks {
    private record Held(Session session, UUID account, int slot, CharacterState.Item item) {}

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final SkillActions skills;
    private final ConcurrentHashMap<Player, UUID> pending = new ConcurrentHashMap<>();

    SkillDisks(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory, SkillActions skills) {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.inventory = inventory;
        this.skills = skills;
    }

    void register(EventNode<Event> events) {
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

    boolean attack(Player player) {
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
        if (instance == null || !instance.has("durabilityValue") || instance.get("durabilityValue").getAsInt() <= 0) {
            message(player, held, "skill_disk_no_durability");
            return true;
        }
        var session = held.session();
        if (session.uncertainInventory || !api.hasCharacterRuntime(player.getUuid(), held.account(), session.leaseId)) {
            message(player, held, "skill_disk_unavailable");
            return true;
        }
        var operation = UUID.randomUUID();
        if (pending.putIfAbsent(player, operation) != null) return true;
        var lease = session.leaseId;
        boolean started = false;
        try {
            started = skills.castFromDisk(player, settings.actionSlotIndex(), settings.weaponHotbarSlot(),
                    () -> sameDisk(player, held), result -> {
                        if (result == SkillCasting.Result.ACCEPTED) {
                            session.uncertainInventory = true;
                            sessions.finish(session, () -> consume(player, held, lease, operation));
                        } else pending.remove(player, operation);
                    });
        } finally {
            if (!started) pending.remove(player, operation);
        }
        return true;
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
        if (session == null || session.joining || session.transferring) return null;
        var character = session.character;
        if (character == null || !character.gameplay()) return null;
        int slot = player.getHeldSlot();
        var item = character.hotbar().get(slot + 1);
        if (item == null || item.instanceId() == null || !CastDiskSettings.isSkillDisk(masters.snapshot().item(item.id()))
                || !item.matches(player.getItemInMainHand())) return null;
        return new Held(session, character.accountId(), slot, item);
    }

    boolean isHeld(Player player) { return held(player) != null; }

    private boolean sameDisk(Player player, Held expected) {
        var held = held(player);
        return held != null && held.session() == expected.session() && held.account().equals(expected.account())
                && held.slot() == expected.slot() && held.item().instanceId().equals(expected.item().instanceId())
                && Objects.equals(held.item().metadata(), expected.item().metadata());
    }

    private void open(Player player, Held held, SkillLoadout loadout) {
        CastDiskSettings settings = CastDiskSettings.read(held.item().metadata());
        CastDiskMenu.open(player, settings, loadout.activeSlotCount(), index -> actionIcon(loadout, index),
                change -> saveSettings(player, held, loadout, change));
    }

    private ItemStack actionIcon(SkillLoadout loadout, int index) {
        String binding = loadout.selectedPreset().active().get(index);
        if (SkillLoadout.NORMAL_ATTACK.equals(binding))
            return ItemStack.of(Material.IRON_SWORD).withCustomName(Component.text("通常攻撃"));
        var learned = loadout.learned(binding);
        var master = learned == null ? null : masters.snapshot().skill(learned.id());
        return master == null ? ItemStack.AIR
                : ItemAppearance.from(master).stack(1, true).withCustomName(new SkillDefinition(master).name());
    }

    private void saveSettings(Player player, Held held, SkillLoadout loadout, CastDiskSettings change) {
        Session session = held.session();
        if (!sameDisk(player, held) || skills.loadout(player) != loadout || session.uncertainInventory) return;
        if (change.equals(CastDiskSettings.read(held.item().metadata()))) return;
        var operation = UUID.randomUUID();
        if (pending.putIfAbsent(player, operation) != null) return;
        var origin = player.getOpenInventory();
        var page = BedrockInventoryBridge.page(origin);
        if (!sessions.submit(session, () -> {
            try {
                if (!sameDisk(player, held) || skills.loadout(player) != loadout) return;
                var snapshot = masters.snapshot();
                var view = inventory.store.load(player.getUuid(), held.account(), snapshot);
                var row = findRow(held, view);
                session.uncertainInventory = true;
                inventory.store.saveCastDiskSettings(view, player.getUuid(), held.account(), session.leaseId,
                        operation, row, change, loadout.activeSlotCount());
                inventory.reloadProjection(player, session, held.account(), snapshot);
                redraw(player, held, loadout, origin, page);
            } catch (IOException | RuntimeException failed) {
                reconcile(player, held);
                sessions.onTick(player, session, () -> {
                    message(player, held, "skill_save_failed");
                    if (session.uncertainInventory && player.getOpenInventory() == origin
                            && BedrockInventoryBridge.page(origin) == page) player.closeInventory();
                });
                redraw(player, held, loadout, origin, page);
            } finally {
                sessions.onTick(player, session, () -> pending.remove(player, operation));
            }
        })) {
            pending.remove(player, operation);
            message(player, held, "request_pending");
        }
    }

    private void redraw(Player player, Held held, SkillLoadout loadout, AbstractInventory origin, AbstractInventory page) {
        sessions.onTick(player, held.session(), () -> {
            var updated = held(player);
            if (held.session().uncertainInventory || updated == null || !updated.account().equals(held.account())
                    || updated.slot() != held.slot() || !updated.item().instanceId().equals(held.item().instanceId())
                    || skills.loadout(player) != loadout || player.getOpenInventory() != origin
                    || BedrockInventoryBridge.page(origin) != page) return;
            open(player, updated, loadout);
        });
    }

    private void consume(Player player, Held held, UUID lease, UUID operation) {
        try {
            var snapshot = masters.snapshot();
            var view = inventory.store.load(player.getUuid(), held.account(), snapshot);
            var row = findRow(held, view);
            var plan = CastDiskDurability.prepare(held.account(), row, held.item().instance(), snapshot.item(held.item().id()));
            CastDiskDurability.Transport save = body -> api.saveCastDiskEquipment(player.getUuid(), held.account(), lease, operation, body);
            try {
                plan.save(save);
            } catch (AstralApi.SnapshotConflict conflict) {
                throw conflict;
            } catch (IOException uncertain) {
                plan.save(save);
            }
            inventory.reloadProjection(player, held.session(), held.account(), snapshot);
        } catch (IOException | RuntimeException failed) {
            // 発動が済んだため、未照合の耐久を使って次の発動を許可しない。
            sessions.onTick(player, held.session(), () -> message(player, held, "skill_disk_unavailable"));
        } finally {
            sessions.onTick(player, held.session(), () -> pending.remove(player, operation));
        }
    }

    private void reconcile(Player player, Held held) {
        if (!held.session().uncertainInventory) return;
        try {
            inventory.reloadProjection(player, held.session(), held.account(), masters.snapshot());
        } catch (IOException | RuntimeException unavailable) {
            sessions.onTick(player, held.session(), () -> inventory.menus.invalidate(player));
        }
    }

    private static InventoryStore.Entry findRow(Held held, InventoryStore.View view) throws IOException {
        return view.entries().stream().filter(row -> "HOTBAR".equals(row.container()) && Objects.equals(row.slot(), held.slot() + 1)
                && held.item().instanceId().equals(row.instanceId()) && Objects.equals(held.item().metadata(), row.metadata()))
                .findFirst().orElseThrow(() -> new IOException("キャストディスクの所持行が変わりました"));
    }

    void forget(Player player) { pending.remove(player); }

    private void message(Player player, Held held, String key) {
        player.sendMessage(Component.text(api.message(held.session().language, key), NamedTextColor.RED));
    }
}
