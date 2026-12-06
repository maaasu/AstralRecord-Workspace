package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.playerclass.ClassSelection;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.Material;

/** 職業案内NPCの一覧を開き、確定時に正本の職業・進行度を再検証する。 */
final class ClassSelectionActions {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private final PlayerSessions sessions;
    private final AstralApi api;
    private final InventoryActions inventories;
    private final Consumer<Player> reload;
    private final Predicate<Player> admin;

    private record Owner(Player player, Session session, UUID account, UUID lease, long generation) {}

    ClassSelectionActions(PlayerSessions sessions, AstralApi api, InventoryActions inventories, Consumer<Player> reload,
                          Predicate<Player> admin) {
        this.sessions = sessions;
        this.api = api;
        this.inventories = inventories;
        this.reload = reload;
        this.admin = admin;
    }

    void open(Player player, BooleanSupplier nearby) {
        var session = sessions.gameplay(player);
        if (session == null) return;
        var owner = new Owner(player, session, session.character.accountId(), session.leaseId, session.characterGeneration);
        var visit = BedrockInventoryBridge.watchPageRequest(player);
        if (!sessions.submit(session, () -> {
            try {
                var state = ClassSelection.read(api.inventoryAccount(player.getUuid(), owner.account()));
                sessions.onTick(player, session, () -> {
                    if (current(owner) && nearby.getAsBoolean() && visit.getAsBoolean()) show(owner, state);
                });
            } catch (IOException | RuntimeException invalid) {
                sessions.onTick(player, session, () -> {
                    if (current(owner) && nearby.getAsBoolean() && visit.getAsBoolean()) message(owner, "class_selection_unavailable");
                });
            }
        })) message(owner, "request_pending");
    }

    private void show(Owner owner, ClassSelection.State state) {
        var player = owner.player();
        var snapshot = inventories.definitions(owner.session());
        var classes = snapshot.classes();
        var slots = new HashSet<Integer>();
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, api.messages().component(owner.session().language, "class_selection_title"));
        boolean adminNow = admin.test(player);
        for (var model : classes.values()) {
            var target = ClassSelection.choice(model);
            if (target == null || !slots.add(target.slot())) continue;
            boolean selected = state.selected().equals(target.id());
            boolean available = target.allowed(state, adminNow);
            var label = Component.text(selected ? "● " : available ? "○ " : "× ",
                    selected ? NamedTextColor.GREEN : available ? NamedTextColor.GRAY : NamedTextColor.RED)
                    .append(LEGACY.deserialize(name(model, target.id())).decorate(TextDecoration.BOLD));
            var lore = new ArrayList<Component>();
            var role = switch (value(model, "role")) {
                case "TANK" -> "タンク";
                case "DEALER" -> "アタッカー";
                case "SUPPORT" -> "サポート";
                default -> "";
            };
            if (!role.isEmpty()) lore.add(Component.text("ロール: " + role + " / 種別: 職業", NamedTextColor.GRAY));
            if (!value(model, "description").isBlank()) lore.add(LEGACY.deserialize(value(model, "description")));
            if (target.playerLevel() > 1) lore.add(Component.text("プレイヤー Lv." + target.playerLevel(),
                    state.level() >= target.playerLevel() ? NamedTextColor.GRAY : NamedTextColor.RED));
            for (var requirement : target.requirements()) {
                var colour = state.progress(requirement.classId()).level() >= requirement.level() ? NamedTextColor.GRAY : NamedTextColor.RED;
                var prior = classes.get(requirement.classId());
                lore.add(LEGACY.deserialize(name(prior, requirement.classId())).append(Component.text(" Lv." + requirement.level(), colour)));
            }
            String status = selected ? "class_selection_current" : target.allowed(state, adminNow)
                    ? "class_selection_click" : "class_selection_locked";
            lore.add(api.messages().component(owner.session().language, status));
            if (target.adminOnly()) lore.add(api.messages().component(owner.session().language, "class_selection_adjusting"));
            String material = value(model, "icon").toLowerCase(java.util.Locale.ROOT);
            Material icon = material.isBlank() ? Material.IRON_SWORD : Material.fromKey(material);
            var appearance = new JsonObject();
            appearance.addProperty("icon", icon == null ? "IRON_SWORD" : icon.key().value().toUpperCase(java.util.Locale.ROOT));
            if (!value(model, "iconTexture").isBlank()) appearance.add("iconTexture", model.get("iconTexture"));
            var item = ItemAppearance.from(appearance).stack(1, false).withCustomName(label).withLore(lore);
            menu.button(target.slot(), item, () -> {
                if (!current(owner) || BedrockInventoryBridge.page(player.getOpenInventory()) != menu) return;
                if (selected) {
                    GuiSound.DENY.play(player);
                    return;
                }
                if (!target.allowed(state, admin.test(player))) {
                    message(owner, "class_selection_locked");
                    return;
                }
                change(owner, snapshot, target.id(), menu);
            });
        }
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private void change(Owner owner, MasterData.Snapshot opened, String classId, ActionMenu page) {
        var session = owner.session();
        boolean currentlyAdmin = admin.test(owner.player());
        synchronized (session) {
            if (!current(owner) || session.inventoryOperationPending()
                    || !inventories.canWriteInventory(owner.player(), session, owner.account())
                    || inventories.definitions(session) != opened) {
                message(owner, "class_selection_unavailable");
                return;
            }
            // 装備や報酬の変更と競合させず、保存後に同じ接続のキャラクター状態を読み直す。
            session.economyBusy = true;
            if (sessions.submit(session, () -> persist(owner, opened, classId, currentlyAdmin, page))) return;
            session.economyBusy = false;
        }
        message(owner, "request_pending");
    }

    private void persist(Owner owner, MasterData.Snapshot snapshot, String classId, boolean adminAtClick, ActionMenu page) {
        var session = owner.session();
        boolean attempted = false;
        String previous = null;
        try {
            if (!current(owner) || inventories.definitions(session) != snapshot) return;
            inventories.flushLocal(session);
            var profile = ClassSelection.read(api.inventoryAccount(owner.player().getUuid(), owner.account()));
            var target = ClassSelection.choice(snapshot.characterClass(classId));
            if (target == null) throw new IOException("職業を確認できません");
            var plan = ClassSelection.plan(owner.account(), profile, target, adminAtClick);
            if (!current(owner) || inventories.definitions(session) != snapshot) return;
            attempted = true;
            api.saveClassSelection(owner.player().getUuid(), owner.account(), UUID.randomUUID(), owner.lease(), plan);
            previous = profile.selected();
        } catch (IOException | RuntimeException invalid) {
            // 応答不明でも成功を表示せず、確定した状態を読み直す。
        } finally {
            final boolean sync = attempted;
            final String fromClass = previous;
            var player = owner.player();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                synchronized (session) { session.economyBusy = false; }
                if (!current(owner)) return;
                if (sync) {
                    if (fromClass != null) {
                        api.messages().sendSystem(player, session.language, "P_5812",
                                LEGACY.deserialize(name(snapshot.characterClass(fromClass), fromClass)),
                                LEGACY.deserialize(name(snapshot.characterClass(classId), classId)));
                        GuiSound.SELECT.play(player);
                    } else message(owner, "class_selection_unavailable");
                    if (BedrockInventoryBridge.page(player.getOpenInventory()) == page) player.closeInventory();
                    reload.accept(player);
                } else message(owner, "class_selection_unavailable");
            });
        }
    }

    private boolean current(Owner owner) {
        var session = sessions.gameplay(owner.player());
        return session == owner.session() && session.characterGeneration == owner.generation()
                && owner.account().equals(session.character.accountId())
                && java.util.Objects.equals(owner.lease(), session.leaseId) && !owner.player().isDead();
    }

    private void message(Owner owner, String key) {
        api.messages().sendSystem(owner.player(), owner.session().language, key);
    }

    private static String name(JsonObject row, String fallback) {
        String name = value(row, "name");
        return name.isBlank() ? fallback : name;
    }

    private static String value(JsonObject row, String key) {
        return row != null && row.get(key) instanceof JsonPrimitive part && part.isString() ? part.getAsString() : "";
    }
}
