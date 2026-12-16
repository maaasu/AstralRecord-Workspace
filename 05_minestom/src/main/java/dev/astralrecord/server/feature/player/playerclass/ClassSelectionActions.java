package dev.astralrecord.server.feature.player.playerclass;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

/** 職業案内NPCの一覧を開き、確定時に正本の職業・進行度を再検証する。 */
public final class ClassSelectionActions {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private final PlayerSessions sessions;
    private final AstralApi api;
    private final InventoryActions inventories;
    private final Consumer<Player> reload;
    private final Predicate<Player> admin;

    public record Owner(Player player, Session session, UUID account, UUID lease, long generation) {}

    private record AdminChange(AdministrativeProgress.LevelArgument levels, MessageCatalog messages, BooleanSupplier requesterCurrent,
                               Supplier<String> permissionError, BiConsumer<String, Component[]> reply) {
        public void send(String key, Component... values) { reply.accept(key, values); }
    }

    public ClassSelectionActions(PlayerSessions sessions, AstralApi api, InventoryActions inventories, Consumer<Player> reload,
                          Predicate<Player> admin) {
        this.sessions = sessions;
        this.api = api;
        this.inventories = inventories;
        this.reload = reload;
        this.admin = admin;
    }

    public void open(Player player, BooleanSupplier nearby) {
        var owner = owner(player);
        if (owner == null) return;
        var session = owner.session();
        var visit = BedrockInventoryBridge.watchPageRequest(player);
        if (!sessions.submit(session, () -> {
            try {
                var state = ClassSelection.read(api.inventoryAccount(player.getUuid(), owner.account()));
                sessions.onTick(player, session, () -> {
                    if (current(owner) && nearby.getAsBoolean() && visit.getAsBoolean()) show(owner, state);
                });
            } catch (IOException | RuntimeException invalid) {
                ServerExceptions.report("ClassSelectionActions#open", invalid);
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
        var frame = InventoryMenusPaperArt.icon("frame", ActionMenu.control(
                ItemStack.of(Material.BLACK_STAINED_GLASS_PANE).withCustomName(Component.space())));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) {
            boolean border = slot < 9 || slot >= 45 || slot % 9 == 0 || slot % 9 == 8;
            menu.setItemStack(slot, border ? frame : panel);
        }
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
            String status = selected ? "class_selection_current" : available
                    ? "class_selection_click" : "class_selection_locked";
            lore.add(api.messages().component(owner.session().language, status));
            if (target.adminOnly()) lore.add(api.messages().component(owner.session().language, "class_selection_adjusting"));
            String material = value(model, "icon").toLowerCase(java.util.Locale.ROOT);
            Material icon = material.isBlank() ? null : Material.fromKey(material);
            if (icon == null || icon == Material.AIR) icon = selected ? Material.NETHER_STAR : Material.IRON_SWORD;
            var appearance = new JsonObject();
            appearance.addProperty("icon", icon.key().asString());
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
                change(owner, snapshot, target.id(), menu, null);
            });
        }
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    public Owner owner(Player player) {
        if (player == null) return null;
        var session = sessions.gameplay(player);
        if (session == null || player.isDead()) return null;
        var character = session.character;
        if (character == null) return null;
        var owner = new Owner(player, session, character.accountId(), session.leaseId, session.characterGeneration);
        return current(owner) ? owner : null;
    }

    public void changeAsAdmin(Owner owner, String input, AdministrativeProgress.LevelArgument levels, MessageCatalog messages,
                       BooleanSupplier requesterCurrent, Supplier<String> permissionError, BiConsumer<String, Component[]> reply) {
        var request = new AdminChange(levels, messages, requesterCurrent, permissionError, reply);
        if (!current(owner)) {
            request.send("P_5814", Component.text(owner.player().getUsername()));
            return;
        }
        var master = inventories.definitions(owner.session());
        String classId = ClassSelection.resolveAdminClass(master.classes(), input);
        if (classId == null) {
            request.send("P_5813", Component.text(input));
            return;
        }
        change(owner, master, classId, null, request);
    }

    private void change(Owner owner, MasterData.Snapshot opened, String classId, ActionMenu page, AdminChange command) {
        var session = owner.session();
        boolean currentlyAdmin = command == null && admin.test(owner.player());
        synchronized (session) {
            if (!current(owner) || session.inventoryOperationPending()
                    || !inventories.canWriteInventory(owner.player(), session, owner.account())
                    || inventories.definitions(session) != opened) {
                selectionReply(owner, command, "class_selection_unavailable");
                return;
            }
            if (command != null && command.levels() != null
                    && (session.uncertainInventory || session.inventory.questRewardPending())) {
                selectionReply(owner, command, "request_pending");
                return;
            }
            // 装備や報酬の変更と競合させず、保存後に同じ接続のキャラクター状態を読み直す。
            session.economyBusy = true;
            if (sessions.submit(session, () -> persist(owner, opened, classId, currentlyAdmin, page, command))) return;
            session.economyBusy = false;
        }
        selectionReply(owner, command, "request_pending");
    }

    private void persist(Owner owner, MasterData.Snapshot snapshot, String classId, boolean adminAtClick, ActionMenu page,
                         AdminChange command) {
        var session = owner.session();
        boolean attempted = false;
        String previous = null;
        AdministrativeClassLevel.Plan confirmedLevel = null;
        boolean levelChange = command != null && command.levels() != null;
        String error = "class_selection_unavailable";
        try {
            if (!current(owner) || inventories.definitions(session) != snapshot) return;
            if (command != null) {
                String denied = command.permissionError().get();
                if (denied != null) {
                    error = denied;
                    return;
                }
                if (!current(owner) || inventories.definitions(session) != snapshot) return;
            }
            inventories.flushLocal(session);
            var source = api.inventoryAccount(owner.player().getUuid(), owner.account());
            var master = snapshot.characterClass(classId);
            if (levelChange) {
                var levels = AdministrativeClassLevel.plan(owner.account(), source, master, command.levels());
                if (!current(owner) || inventories.definitions(session) != snapshot) return;
                String denied = command.permissionError().get();
                if (denied != null) {
                    error = denied;
                    return;
                }
                attempted = true;
                api.saveAdministrativeProgress(owner.player().getUuid(), owner.account(), UUID.randomUUID(), owner.lease(),
                        levels.snapshot(), () -> command.requesterCurrent().getAsBoolean() && current(owner)
                                && inventories.definitions(session) == snapshot);
                confirmedLevel = levels;
                return;
            }
            var profile = ClassSelection.read(source);
            final JsonObject plan;
            if (command != null) {
                if (profile.selected().equals(classId)) {
                    // 旧版と同じ変更通知。既に同じ職業なので保存版だけを増やさない。
                    previous = classId;
                    return;
                }
                plan = ClassSelection.adminPlan(owner.account(), profile, master);
            } else {
                var target = ClassSelection.choice(master);
                if (target == null) throw new IOException("職業を確認できません");
                plan = ClassSelection.plan(owner.account(), profile, target, adminAtClick);
            }
            if (!current(owner) || inventories.definitions(session) != snapshot) return;
            if (command != null) {
                String denied = command.permissionError().get();
                if (denied != null) {
                    error = denied;
                    return;
                }
                if (!current(owner) || inventories.definitions(session) != snapshot) return;
            }
            attempted = true;
            api.saveClassSelection(owner.player().getUuid(), owner.account(), UUID.randomUUID(), owner.lease(), plan);
            previous = profile.selected();
        } catch (ArithmeticException invalid) {
            if (levelChange && !attempted) error = "class_level_invalid";
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
            // 管理者によるレベル変更が確実に拒否された場合は再読込しない。
            if (levelChange) attempted = false;
        } catch (IOException | RuntimeException invalid) {
            ServerExceptions.report("ClassSelectionActions#persist", invalid);
            // 応答不明でも成功を表示せず、確定した状態を読み直す。
            if (levelChange && attempted) error = "level_command_unknown";
        } finally {
            final boolean sync = attempted;
            final String fromClass = previous;
            final var updatedLevel = confirmedLevel;
            final String failure = error;
            var player = owner.player();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                synchronized (session) { session.economyBusy = false; }
                if (!current(owner)) {
                    if (command != null) {
                        // 保存が確定した後に退出しても、呼び出し元に確定結果を伝える。
                        if (updatedLevel != null) command.send("P_5850", levelMessage(snapshot, classId, updatedLevel));
                        else if (fromClass != null) command.send("P_5812", className(snapshot, fromClass), className(snapshot, classId));
                        else command.send(failure);
                    }
                    return;
                }
                if (updatedLevel != null) {
                    var values = levelMessage(snapshot, classId, updatedLevel);
                    command.messages().sendSystem(player, session.language, "P_5850", values);
                    command.send("P_5850", values);
                } else if (fromClass != null) {
                    var from = className(snapshot, fromClass);
                    var to = className(snapshot, classId);
                    api.messages().sendSystem(player, session.language, "P_5812", from, to);
                    if (command == null) GuiSound.SELECT.play(player);
                    else command.send("P_5812", from, to);
                } else selectionReply(owner, command, failure);
                if (sync) {
                    if (page != null && BedrockInventoryBridge.page(player.getOpenInventory()) == page) player.closeInventory();
                    reload.accept(player);
                }
            });
        }
    }

    private void selectionReply(Owner owner, AdminChange command, String key) {
        if (command != null) command.send(key);
        else message(owner, key);
    }

    private static Component[] levelMessage(MasterData.Snapshot snapshot, String id, AdministrativeClassLevel.Plan update) {
        return new Component[] {className(snapshot, id), Component.text(update.previousLevel()), Component.text(update.level()),
                Component.text(update.maxLevel())};
    }

    private static Component className(MasterData.Snapshot snapshot, String id) {
        return LEGACY.deserialize(name(snapshot.characterClass(id), id));
    }

    private boolean current(Owner owner) {
        var session = sessions.gameplay(owner.player());
        var character = session == null ? null : session.character;
        return session == owner.session() && session.characterGeneration == owner.generation()
                && character != null && owner.account().equals(character.accountId())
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
