package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.life.pet.PetData.Account;
import dev.astralrecord.server.feature.life.pet.PetData.Master;
import dev.astralrecord.server.feature.life.pet.PetData.Pet;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;

/** ペットのコマンド、本人の画面、接続ごとの読込とワールド上の追従を接続する。 */
public final class PetFeature implements AutoCloseable {
    private static final long ACCOUNT_REFRESH = Duration.ofSeconds(30).toNanos();
    private static final long READ_RETRY = Duration.ofSeconds(5).toNanos();
    private static final long MASTER_REFRESH = Duration.ofMinutes(2).toNanos();

    /** 現在の接続と選択キャラクター。セッショントークンは参照同一性で比較する。 */
    public record Access(Object session, UUID accountId, String language, View inventory) {}

    /** 所持品を変更する操作を既存の接続保存キューで処理するための原子要求。 */
    public record Mutation(UUID accountId, UUID operationId, String method, String suffix,
                           JsonObject body, boolean inventoryChange, Set<UUID> requiredBagRows) {
        public Mutation {
            body = body.deepCopy();
            requiredBagRows = Set.copyOf(requiredBagRows);
        }

        @Override public JsonObject body() { return body.deepCopy(); }
    }

    private final AstralApi api;
    private final CommandCondition adminVisibility;
    private final Function<Player, String> adminPermissionError;
    private final Function<Player, Access> access;
    private final BiFunction<Player, Mutation, CompletableFuture<JsonObject>> mutate;
    private final PetFollowers followers;
    private final PetMenus menus;
    // 所有者の周期は4tickのまま、同じtickで更新する接続だけを走査する。
    private static final int FOLLOW_INTERVAL = 4;
    private final List<Map<Player, State>> followGroups = java.util.stream.IntStream.range(0, FOLLOW_INTERVAL)
            .<Map<Player, State>>mapToObj(i -> new ConcurrentHashMap<>()).toList();
    private final ExecutorService reads = Executors.newVirtualThreadPerTaskExecutor();
    private Master master;
    private long masterRefreshAt;
    private volatile boolean closed;
    private int followPhase;

    private Map<Player, State> states(Player player) {
        return followGroups.get(Math.floorMod(player.getEntityId(), FOLLOW_INTERVAL));
    }

    public PetFeature(AstralApi api, Function<Player, Access> access,
                      BiFunction<Player, Mutation, CompletableFuture<JsonObject>> mutate,
                      Consumer<Player> returnToEquipment, BiConsumer<Player, String> onPetFollow,
                      CommandCondition adminVisibility, Function<Player, String> adminPermissionError) {
        this.api = api;
        this.adminVisibility = adminVisibility;
        this.adminPermissionError = adminPermissionError;
        this.access = access;
        this.mutate = mutate;
        this.followers = new PetFollowers(onPetFollow,
                (player, name) -> tell(player, "P_9627", Component.text(name)));
        this.menus = new PetMenus(this, returnToEquipment);
    }

    @FunctionalInterface
    public interface BasicCombatHit {
        void accept(Player owner, CombatMob target, double applied, double healthDamage, boolean critical, boolean defeated);
    }

    @FunctionalInterface
    public interface PreviewRecovery {
        void accept(Player player, double healthRatio, double manaRatio, double energyRatio, String skillName);
    }

    public void enableBasicCombatPreview(Function<Player, ToDoubleFunction<String>> stats,
                                         Predicate<CombatMob> targets, BasicCombatHit hit, PreviewRecovery healing) {
        followers.enableCombat(new PetBasicCombatPreview(stats, targets, hit, followers::ownerOf, healing));
    }

    public void ownerCombatHit(Player player, CombatMob target) {
        followers.prefer(player, target);
        followers.signal(player, target, PetStrikeTriggers.Trigger.OWNER_HIT);
    }

    public void ownerCombatDodge(Player player, CombatMob target) {
        followers.signal(player, target, PetStrikeTriggers.Trigger.OWNER_DODGE);
    }

    /** 攻撃や討伐は、現在同じ世界にいる召喚個体だけを主人へ帰属させる。 */
    public Player ownerOf(Entity companion) {
        return followers.ownerOf(companion);
    }

    public Command command() {
        var command = new Command("pet");
        command.setCondition(adminVisibility);
        var name = StringArray("name");
        var level = StringArray("level");
        command.setDefaultExecutor((sender, ctx) -> admin(sender, (player, state) -> {
            if (ctx.getInput().strip().equalsIgnoreCase("pet")) {
                requestMenu(player, state, data -> menus.facility(player, state, data, null, () -> true, true));
            } else {
                tell(player, "pet_command_usage");
            }
        }));
        command.addSyntax((sender, ctx) -> admin(sender, (player, state) -> {
            String newName = String.join(" ", ctx.get(name)).strip();
            if (newName.isEmpty() || newName.length() > 24 || newName.indexOf('§') >= 0
                    || newName.chars().anyMatch(Character::isISOControl)) {
                tell(player, "P_9616");
                return;
            }
            withData(player, state, data -> {
                Pet pet = data.equipped(current(player, state).inventory());
                if (pet == null) {
                    tell(player, "P_9600");
                    return;
                }
                var body = new JsonObject();
                body.addProperty("name", newName);
                submit(player, state, "POST", "/" + pet.id() + "/rename", body, false, Set.of(), "P_9601", null);
            });
        }), Literal("name"), name);
        command.addSyntax((sender, ctx) -> admin(sender, (player, state) -> {
            String[] args = ctx.get(level);
            if (args.length != 1) {
                tell(player, "pet_command_usage");
                return;
            }
            int target;
            try {
                target = Integer.parseInt(args[0]);
            } catch (NumberFormatException invalid) {
                tell(player, "pet_command_usage");
                return;
            }
            withData(player, state, data -> grow(player, state, data, target));
        }), Literal("level"), level);
        return command;
    }

    private void grow(Player player, State state, Account data, int target) {
        Pet pet = data.equipped(current(player, state).inventory());
        if (pet == null || pet.dead() || target <= pet.level() || target > data.master().maxLevel()) {
            tell(player, "P_9625");
            return;
        }
        var body = new JsonObject();
        body.addProperty("expectedVersion", pet.version());
        body.addProperty("experience", 0);
        body.addProperty("adminTargetLevel", target);
        body.addProperty("healthRatio", pet.health());
        body.addProperty("isDead", false);
        submit(player, state, "POST", "/" + pet.id() + "/progress", body, false, Set.of(), "P_9626",
                Component.text(target));
    }

    public void openPet(Player player) {
        nextTick(() -> {
            State state = active(player);
            if (state != null) requestMenu(player, state, data -> menus.bag(player, state, data));
        });
    }

    public void equipFromBag(Player player, UUID entryId) {
        if (entryId == null) return;
        nextTick(() -> {
            State state = active(player);
            if (state == null) return;
            withData(player, state, data -> {
                View inventory = current(player, state).inventory();
                Entry entry = inventory.row(entryId);
                Pet pet = entry == null || entry.instanceId() == null ? null : data.pets().get(entry.instanceId());
                Entry owned = data.bagRow(inventory, pet);
                if (owned != null && entryId.equals(owned.id()) && !pet.egg()) equip(player, state, pet, true);
                else tell(player, "P_9615");
            });
        });
    }

    public void unequipFromSlot(Player player) {
        nextTick(() -> {
            State state = active(player);
            if (state != null) withData(player, state, data -> equip(player, state, null, true));
        });
    }

    public ItemStack equippedItem(Player player) {
        State state = states(player).get(player);
        if (state == null) return null;
        Access active = current(player, state);
        Account data = state.data;
        Pet equipped = active == null || data == null ? null : data.equipped(active.inventory());
        return equipped == null ? null : menus.profile(player, data.master(), equipped, "pet_unequip");
    }

    public void openFacility(Player player, String facilityId, BooleanSupplier nearby) {
        nextTick(() -> {
            State state = active(player);
            if (state == null) return;
            requestMenu(player, state, data -> {
                if (facilityId != null && facilityId.equals(data.master().facilityId()) && nearby.getAsBoolean()) {
                    menus.facility(player, state, data, null, nearby, false);
                } else {
                    tell(player, "P_9602");
                }
            });
        });
    }

    public void openReviveOrb(Player player, UUID entryId) {
        nextTick(() -> {
            State state = active(player);
            if (state == null) return;
            requestMenu(player, state, data -> {
                Entry row = current(player, state).inventory().row(entryId);
                if (validOrb(row, data.master())) {
                    menus.facility(player, state, data, entryId, () -> true, false);
                } else {
                    tell(player, "P_9614");
                }
            });
        });
    }

    static boolean validOrb(Entry row, Master master) {
        return row != null && "BAG".equals(row.container()) && row.quantity() > 0 && row.instanceId() == null
                && row.itemId().equals(master.reviveOrbItemId());
    }

    public void observe(Player player) { nextTick(() -> observeNow(player)); }

    private void observeNow(Player player) {
        Access active = access.apply(player);
        if (active == null || active.inventory() == null || !player.isOnline() || closed) {
            removeNow(player);
            return;
        }
        var states = states(player);
        State previous = states.get(player);
        if (previous != null && previous.matches(active)) return;
        removeNow(player);
        State state = new State(active);
        states.put(player, state);
        refresh(player, state);
    }

    public void tick() {
        if (closed) return;
        followPhase = (followPhase + 1) % FOLLOW_INTERVAL;
        for (var entry : followGroups.get(followPhase).entrySet()) {
            Player player = entry.getKey();
            State state = entry.getValue();
            Access active = current(player, state);
            if (active == null) {
                removeNow(player);
                continue;
            }
            refresh(player, state);
            Account data = state.data;
            View inventory = active.inventory();
            Pet pet = data == null ? null : data.equipped(inventory);
            if (pet == null && data != null && inventory.equippedPet() == null) {
                Entry legacy = data.bagRow(inventory, data.selected());
                if (legacy != null && !data.selected().egg() && System.nanoTime() >= state.legacyRetryAt
                        && !state.busy && state.loading == null && !state.checkingPermission) {
                    state.legacyRetryAt = System.nanoTime() + READ_RETRY;
                    equip(player, state, data.selected(), false);
                }
            }
            followers.update(player, data == null ? null : data.master(), pet);
        }
    }

    public void remove(Player player) { nextTick(() -> removeNow(player)); }

    private void removeNow(Player player) {
        states(player).remove(player);
        followers.remove(player);
    }

    @Override public void close() {
        closed = true;
        followers.close();
        followGroups.forEach(Map::clear);
        reads.shutdownNow();
    }

    void equip(Player player, State state, Pet pet, boolean notify) {
        Access active = current(player, state);
        if (active == null || state.data == null) return;
        View view = active.inventory();
        Entry row = state.data.bagRow(view, pet);
        if (pet != null && (pet.egg() || row == null)) {
            if (notify) tell(player, "P_9615");
            return;
        }
        if (pet == null && view.equippedPet() == null) return;
        if (pet == null && !hasBagSpace(view)) {
            tell(player, "P_9623");
            return;
        }
        var body = new JsonObject();
        if (pet == null) body.add("petId", JsonNull.INSTANCE);
        else body.addProperty("petId", pet.id().toString());
        submit(player, state, "PUT", "/equipped", body, true, row == null ? Set.of() : Set.of(row.id()),
                notify ? "P_9601" : null, null);
    }

    private static boolean hasBagSpace(View view) {
        long occupied = view.entries().stream().filter(row -> "BAG".equals(row.container()))
                .map(Entry::slot).filter(slot -> slot != null && slot > 0 && slot <= view.unlockedBagSlots())
                .distinct().count();
        return occupied < view.unlockedBagSlots();
    }

    void submit(Player player, State state, String method, String suffix, JsonObject body,
                boolean changesInventory, Set<UUID> requiredRows, String success, Component detail) {
        if (current(player, state) == null) return;
        if (state.busy || state.checkingPermission) {
            tell(player, "P_9603");
            return;
        }
        var id = UUID.randomUUID();
        body.addProperty("operationId", id.toString());
        body.addProperty("updatedBy", state.account.toString());
        var attempt = new Mutation(state.account, id, method, suffix, body, changesInventory, requiredRows);
        state.busy = true;
        state.loading = null;
        state.readers.clear();
        CompletableFuture<JsonObject> operation;
        try {
            operation = mutate.apply(player, attempt);
        } catch (RuntimeException error) {
            operation = CompletableFuture.failedFuture(error);
        }
        operation.whenComplete((result, failure) -> {
            if (failure != null) {
                Throwable cause = failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure;
                if (!(cause instanceof AstralApi.RequestRejected rejected && rejected.status() == 404)) {
                    ServerExceptions.report("PetFeature#submit", cause);
                }
            }
            onTick(player, state, () -> {
                state.busy = false;
                if (success != null) {
                    String feedback = feedback(result, failure, success);
                    if (detail != null && feedback.equals(success)) tell(player, feedback, detail);
                    else tell(player, feedback);
                }
                state.refreshAt = 0;
                refresh(player, state);
            });
        });
    }

    void withPermission(Player player, State state, Runnable action) {
        if (current(player, state) == null) return;
        if (state.checkingPermission || state.busy) {
            tell(player, "P_9603");
            return;
        }
        state.checkingPermission = true;
        CompletableFuture.supplyAsync(() -> ApiConnectionStatus.forSender(player).call(() -> adminPermissionError.apply(player)), reads)
                .whenComplete((denied, failure) -> {
                    if (failure != null) ServerExceptions.report("PetFeature#withPermission", failure);
                    onTick(player, state, () -> {
                        state.checkingPermission = false;
                        if (failure != null) tell(player, "P_9619");
                        else if (denied != null) tell(player, denied);
                        else action.run();
                    });
                });
    }

    private void admin(CommandSender sender, BiConsumer<Player, State> action) {
        if (sender instanceof Player player) {
            nextTick(() -> {
                State state = active(player);
                if (state != null) withPermission(player, state, () -> action.accept(player, state));
            });
        } else {
            sender.sendMessage(api.messages().system("ja", "player_only"));
        }
    }

    private State active(Player player) {
        observeNow(player);
        State state = states(player).get(player);
        if (state == null) tell(player, "P_5065");
        return state;
    }

    private void requestMenu(Player player, State state, Consumer<Account> open) {
        var visit = BedrockInventoryBridge.watchPageRequest(player);
        withData(player, state, visit, open);
    }

    void withData(Player player, State state, Consumer<Account> ready) {
        withData(player, state, () -> true, ready);
    }

    private void withData(Player player, State state, BooleanSupplier stillWaiting, Consumer<Account> ready) {
        if (current(player, state) == null) return;
        if (state.busy || state.readers.size() >= 8) {
            tell(player, "P_9603");
            return;
        }
        if (state.data != null && System.nanoTime() < state.refreshAt) {
            ready.accept(state.data);
            return;
        }
        state.readers.add(data -> {
            if (!stillWaiting.getAsBoolean()) return;
            if (data == null) tell(player, "P_9608");
            else ready.accept(data);
        });
        refresh(player, state);
    }

    private void refresh(Player player, State state) {
        if (state.busy || state.loading != null || System.nanoTime() < state.refreshAt && state.readers.isEmpty()) return;
        var task = CompletableFuture.supplyAsync(() -> ApiConnectionStatus.forSender(player).call(() -> {
            try {
                Master data = loadMaster();
                return Account.parse(data, state.account, api.petRequest("GET", "pet/accounts/" + state.account, null));
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }), reads);
        state.loading = task;
        task.whenComplete((data, failure) -> {
            if (failure != null) ServerExceptions.report("PetFeature#refresh", failure);
            onTick(player, state, () -> {
                if (state.loading != task) return;
                state.loading = null;
                state.refreshAt = System.nanoTime() + (failure == null ? ACCOUNT_REFRESH : READ_RETRY);
                var callbacks = List.copyOf(state.readers);
                state.readers.clear();
                if (failure == null) {
                    state.data = data;
                    menus.refresh(player, state, data);
                }
                for (var callback : callbacks) callback.accept(failure == null ? data : null);
            });
        });
    }

    private synchronized Master loadMaster() throws IOException {
        long now = System.nanoTime();
        if (master == null || now >= masterRefreshAt) {
            master = Master.parse(api.petRequest("GET", "pet/master", null));
            masterRefreshAt = System.nanoTime() + MASTER_REFRESH;
        }
        return master;
    }

    Access current(Player player, State state) {
        if (closed || states(player).get(player) != state || !player.isOnline()) return null;
        Access current = access.apply(player);
        return current != null && current.inventory() != null && state.matches(current) ? current : null;
    }

    void onTick(Player player, State state, Runnable action) {
        nextTick(() -> {
            if (current(player, state) != null) action.run();
        });
    }

    private void nextTick(Runnable action) {
        if (closed) return;
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (!closed) action.run();
        });
    }

    private static String feedback(JsonObject result, Throwable failure, String success) {
        Throwable cause = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
        if (cause instanceof AstralApi.RequestRejected rejected && rejected.status() == 404) return "P_9615";
        if (failure != null) return "P_9619";
        if (result == null || result.isEmpty()) return "P_9600";
        return switch (PetData.text(result, "failure", "")) {
            case "" -> success;
            case "insufficient_materials" -> "P_9606";
            case "payment_unavailable" -> "P_9618";
            case "egg_not_in_bag", "parent_not_in_bag", "pet_not_in_bag", "bag_not_found" -> "P_9607";
            case "master_not_found", "species_not_found", "species_or_bag_not_found" -> "P_9608";
            case "parents_invalid", "sex_mismatch" -> "P_9609";
            case "parent_dead" -> "P_9610";
            case "growth_required" -> "P_9611";
            case "breed_cooldown" -> "P_9612";
            case "pet_alive" -> "P_9613";
            case "revive_orb_missing" -> "P_9614";
            case "egg_not_found", "pet_not_found", "pet_not_available", "pet_not_equipped" -> "P_9615";
            case "name_invalid" -> "P_9616";
            case "player_editing" -> "P_9617";
            case "facility_required", "facility_or_orb_required" -> "P_9602";
            case "bag_slot_required", "bag_full", "bag_slot_occupied" -> "P_9623";
            case "pet_slot_conflict", "version_conflict" -> "P_9624";
            case "target_level_invalid", "pet_dead" -> "P_9625";
            case "admin_permission_required" -> "P_5061";
            default -> "P_9600";
        };
    }

    String ui(Player player, String key, Object... pairs) {
        Access active = access.apply(player);
        return api.messages().format(active == null ? "ja" : active.language(), key, pairs);
    }

    Component uiComponent(Player player, String key, Object... pairs) {
        Access active = access.apply(player);
        return api.messages().coloredComponent(active == null ? "ja" : active.language(), key, pairs);
    }

    String uiOr(Player player, String key, String fallback) {
        try {
            return ui(player, key);
        } catch (IllegalArgumentException missing) {
            return fallback;
        }
    }

    void tell(Player player, String key, Component... detail) {
        Access active = access.apply(player);
        api.messages().sendSystem(player, active == null ? "ja" : active.language(), key, detail);
    }

    static final class State {
        final Object session;
        final UUID account;
        final List<Consumer<Account>> readers = new ArrayList<>();
        volatile Account data;
        CompletableFuture<Account> loading;
        PetMenus.Screen screen;
        long refreshAt;
        long legacyRetryAt;
        boolean busy;
        boolean checkingPermission;

        State(Access active) {
            session = active.session();
            account = active.accountId();
        }

        boolean matches(Access access) {
            return session == access.session() && account.equals(access.accountId())
                    && account.equals(access.inventory().accountId());
        }
    }
}
