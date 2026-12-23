package dev.astralrecord.server.feature.challenge;

import com.google.gson.JsonObject;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryRewardGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.player.FieldAfk;
import dev.astralrecord.server.feature.player.FieldDefeatRewards;

/** 勝利時に個人の報酬を固定し、所持品へ受け渡す。 */
public final class ChallengeRewards {
    private static final int PAGE_SIZE = 45;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final AstralApi api;
    private final FieldAfk afk;
    private final Map<Run, Map<Player, Rewards>> byRun = new ConcurrentHashMap<>();
    private final Map<Run, Map<Integer, Map<Player, Rewards>>> treasureByRun = new ConcurrentHashMap<>();

    private record CachedDisplay(Reward reward, ItemStack stack) {}

    private static final class Rewards {
        public final Session session;
        public final UUID account;
        public final List<Reward> allocated;
        public final Map<Integer, Reward> pending;
        public final DropReservations.Reservation bossDrop;
        public final Integer treasureRoomId;
        /** 報酬ごとの表示アイテムを再利用し、1件受取のたびの全件再構築を避ける。 */
        public final Map<Integer, CachedDisplay> displayCache = new HashMap<>();
        public Object cacheMasters;
        public String cacheLanguage;
        public boolean cacheJavaPack;
        public boolean cacheBedrock;
        public boolean busy;
        public ActionMenu menu;

        public Rewards(Session session, UUID account, Map<Integer, Reward> pending, DropReservations.Reservation bossDrop) {
            this(session, account, pending, bossDrop, null);
        }

        public Rewards(Session session, UUID account, Map<Integer, Reward> pending,
                       DropReservations.Reservation bossDrop, Integer treasureRoomId) {
            this.bossDrop = bossDrop;
            this.treasureRoomId = treasureRoomId;
            this.session = session;
            this.account = account;
            this.allocated = List.copyOf(pending.values());
            this.pending = pending;
        }
    }

    public ChallengeRewards(PlayerSessions sessions, InventoryActions inventory, AstralApi api, FieldAfk afk) {
        this.sessions = sessions;
        this.inventory = inventory;
        this.api = api;
        this.afk = afk;
    }

    public void cleared(Run run, List<Player> eligible, ChallengeCatalog catalog, double channelDropFactor) {
        if (run.state() != ChallengeRuns.State.RESULT || byRun.containsKey(run)) return;
        var claims = new IdentityHashMap<Player, Rewards>();
        for (Player player : eligible) {
            if (!inResult(run, player) || !activeRecipient(run.definition().type(), player)) continue;
            Session session = sessions.get(player);
            var character = session == null ? null : session.character;
            if (character == null || !character.gameplay() || session.joining || session.transferring) continue;
            var pending = new LinkedHashMap<Integer, Reward>();
            var random = ThreadLocalRandom.current();
            double luck = FieldDefeatRewards.luck(player, character.combat(), random);
            DoubleSupplier dropRate = FieldDefeatRewards.dropRate(player, character.combat(), player.getHeldSlot(),
                    channelDropFactor, random);
            var rolled = catalog.rewardsFor(run.definition(), luck, dropRate, random);
            DropReservations.Reservation bossDrop = null;
            if (run.definition().type() == ChallengeType.BOSS) {
                bossDrop = session.dropReservations.reserve(session.inventory.view(), character.accountId(),
                        session.characterGeneration, run.id(), rolled);
                if (bossDrop == null) continue;
                if (bossDrop.bagFull()) inventory.notifyDiscardedDrop(player, session);
                rolled = bossDrop.drops();
            }
            for (var reward : rolled) {
                pending.put(pending.size(), reward);
            }
            claims.put(player, new Rewards(session, character.accountId(), pending, bossDrop));
        }
        if (byRun.putIfAbsent(run, Collections.unmodifiableMap(claims)) != null) {
            for (var claim : claims.values()) if (claim.bossDrop != null) claim.bossDrop.release().run();
            return;
        }
        if (run.definition().type() == ChallengeType.BOSS) {
            claims.forEach((player, rewards) -> {
                if (rewards.pending.isEmpty()) {
                    if (!rewards.bossDrop.bagFull()) send(player, rewards.session, "challenge_boss_rewards_empty");
                    rewards.bossDrop.release().run();
                } else receive(run, player, rewards, null, null, 0);
            });
        } else {
            claims.keySet().forEach(player -> open(player, run));
        }
    }

    /** 受取処理の成否に関係なく、当初確定した本人の報酬を再抽選せず表示する。 */
    public List<Component> resultRewardLines(Run run, Player player) {
        var rewards = rewards(run, player);
        if (rewards == null || !eligible(run, player, rewards) || rewards.allocated.isEmpty()) return List.of();
        var definitions = inventory.definitions(rewards.session);
        return rewards.allocated.stream().map(reward -> resultRewardLine(rewards.session, reward,
                definitions.item(reward.itemId()))).toList();
    }

    public List<Component> settledDefeatLines(Player player, ChallengeProgress.Event event) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !player.getUuid().equals(event.owner())
                || !event.account().equals(character.accountId()) || !sessions.isCurrent(player, session)) return List.of();
        var definitions = inventory.definitions(session);
        List<Component> rows = new ArrayList<>();
        if (event.experience() > 0)
            rows.add(message(session, "challenge_result_defeat_exp", Component.text(event.experience())));
        if (event.gold() > 0)
            rows.add(message(session, "challenge_result_defeat_gold", Component.text(event.gold())));
        event.drops().forEach(reward -> rows.add(resultRewardLine(session, reward, definitions.item(reward.itemId()))));
        return List.copyOf(rows);
    }

    private Component resultRewardLine(Session session, Reward reward, JsonObject master) {
        String label = master == null || !master.has("name") || master.get("name").isJsonNull()
                ? reward.itemId() : master.get("name").getAsString();
        return message(session, "challenge_result_reward_row", rewardName(label), Component.text(reward.amount()));
    }

    public boolean openTreasure(Run run, Player player, int roomId, ChallengeCatalog catalog, double channelDropFactor) {
        if (run == null || player == null || !run.containsMember(player)
                || (run.state() != ChallengeRuns.State.RUNNING && run.state() != ChallengeRuns.State.RESULT)) {
            return false;
        }
        Session session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !character.gameplay() || session.joining || session.transferring) return false;
        var byRoom = treasureByRun.computeIfAbsent(run, ignored -> new ConcurrentHashMap<>());
        var claims = byRoom.computeIfAbsent(roomId, ignored -> new ConcurrentHashMap<>());
        Rewards rewards = claims.get(player);
        if (rewards == null) {
            var pending = new LinkedHashMap<Integer, Reward>();
            var random = ThreadLocalRandom.current();
            double luck = FieldDefeatRewards.luck(player, character.combat(), random);
            DoubleSupplier dropRate = FieldDefeatRewards.dropRate(player, character.combat(), player.getHeldSlot(),
                    channelDropFactor, random);
            var rolled = catalog.treasureRewardsFor(run.definition(), luck, dropRate, random);
            for (var reward : rolled) {
                pending.put(pending.size(), reward);
            }
            var created = new Rewards(session, character.accountId(), pending, null, roomId);
            var prev = claims.putIfAbsent(player, created);
            rewards = prev != null ? prev : created;
        }
        synchronized (rewards) {
            if (!eligible(run, player, rewards) || rewards.pending.isEmpty()) return false;
            show(run, player, rewards, 0, GuiSound.OPEN);
            return true;
        }
    }

    public boolean open(Player player, Run run) {
        Rewards rewards = rewards(run, player);
        if (rewards == null) return false;
        synchronized (rewards) {
            if (!hasDungeonRewards(player, run, rewards)) return false;
            show(run, player, rewards, 0, GuiSound.OPEN);
            return true;
        }
    }

    public boolean canOpen(Player player, Run run) {
        Rewards rewards = rewards(run, player);
        if (rewards == null) return false;
        synchronized (rewards) {
            return hasDungeonRewards(player, run, rewards);
        }
    }

    private boolean hasDungeonRewards(Player player, Run run, Rewards rewards) {
        return run.definition().type() == ChallengeType.DUNGEON
                && eligible(run, player, rewards) && !rewards.pending.isEmpty();
    }

    public boolean claiming() {
        for (var claims : byRun.values()) {
            for (var rewards : claims.values()) {
                synchronized (rewards) {
                    if (rewards.busy) return true;
                }
            }
        }
        return false;
    }

    public void close(Run run) {
        var treasureClaims = treasureByRun.remove(run);
        if (treasureClaims != null) {
            treasureClaims.values().forEach(map -> map.forEach((player, rewards) -> {
                synchronized (rewards) {
                    if (menuOpen(player, rewards.menu)) player.closeInventory();
                    rewards.menu = null;
                    rewards.pending.clear();
                    rewards.displayCache.clear();
                }
            }));
        }
        Map<Player, Rewards> claims = byRun.remove(run);
        if (claims == null) return;
        claims.forEach((player, rewards) -> {
            synchronized (rewards) {
                if (menuOpen(player, rewards.menu)) player.closeInventory();
                rewards.menu = null;
                rewards.pending.clear();
                rewards.displayCache.clear();
                if (rewards.bossDrop != null) rewards.bossDrop.release().run();
            }
        });
    }

    private void show(Run run, Player player, Rewards rewards, int requestedPage, GuiSound openSound) {
        if (!eligible(run, player, rewards)) return;
        var items = new ArrayList<>(rewards.pending.entrySet());
        if (items.isEmpty()) {
            if (menuOpen(player, rewards.menu)) player.closeInventory();
            rewards.menu = null;
            return;
        }
        int count = (items.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int page = Math.clamp(requestedPage, 0, count - 1);
        Session session = rewards.session;
        Component title = rewards.treasureRoomId != null
                ? api.messages().component(session.language, "challenge_treasure_reward_title")
                : rewardTitle(api.messages(), session.language, run.definition().name());
        boolean alreadyOpen = menuOpen(player, rewards.menu) && title.equals(rewards.menu.getTitle());
        ActionMenu targetMenu = alreadyOpen ? rewards.menu
                : new ActionMenu(InventoryType.CHEST_6_ROW, title);
        // 開いている画面は作り直さず差分だけ更新し、Java版のチラつきと統合版の再送信コストを抑える。
        ActionMenu content = alreadyOpen
                ? new ActionMenu(InventoryType.CHEST_6_ROW, targetMenu.getTitle())
                : targetMenu;
        for (int index = page * PAGE_SIZE; index < Math.min(items.size(), (page + 1) * PAGE_SIZE); index++) {
            var entry = items.get(index);
            content.button(index % PAGE_SIZE, display(player, session, rewards, entry.getKey(), entry.getValue()),
                    () -> receive(run, player, rewards, entry.getKey(), targetMenu, page));
        }
        addControls(content, api.messages(), session.language, page, count,
                requested -> nextPage(run, player, rewards, targetMenu, requested),
                () -> receive(run, player, rewards, null, targetMenu, page), () -> {
                    GuiSound.CLOSE.play(player);
                    player.closeInventory();
                });
        if (alreadyOpen) {
            targetMenu.refreshFrom(content);
            BedrockInventoryBridge.refresh(player, targetMenu);
            if (openSound != null) openSound.play(player);
            return;
        }
        rewards.menu = targetMenu;
        if (BedrockInventoryBridge.open(player, targetMenu) != null && openSound != null) openSound.play(player);
    }

    private void nextPage(Run run, Player player, Rewards rewards, ActionMenu menu, int page) {
        synchronized (rewards) {
            if (menuOpen(player, menu) && rewards.menu == menu) show(run, player, rewards, page, GuiSound.PAGE);
        }
    }

    private record Claim(InventoryStore.View view, Map<Integer, Reward> remaining, List<Reward> received,
                         int beforeFree, int afterFree) {}

    private void receive(Run run, Player player, Rewards rewards, Integer selected, ActionMenu source, int page) {
        Map<Integer, Reward> before;
        synchronized (rewards) {
            if (rewards.busy || !claimEligible(run, player, rewards)
                    || source != null && (rewards.menu != source || !menuOpen(player, source))) return;
            if (selected != null && !rewards.pending.containsKey(selected)) return;
            rewards.busy = true;
            before = new LinkedHashMap<>(rewards.pending);
        }

        var planned = new AtomicReference<Claim>();
        inventory.acceptReward(player, rewards.session, rewards.account, () -> claimEligible(run, player, rewards),
                baseline -> {
                    Claim claim = plan(baseline, before, selected, source != null && selected == null);
                    planned.set(claim);
                    return claim.view();
                }, () -> confirmed(run, player, rewards, selected, source, page, planned.get()), () -> {
                    synchronized (rewards) {
                        rewards.busy = false;
                        if (rewards.bossDrop != null) rewards.bossDrop.release().run();
                        if (sameAccount(player, rewards)) {
                            if (source != null) GuiSound.DENY.play(player);
                            send(player, rewards.session, "challenge_rewards_retry");
                        }
                    }
                });
    }

    private Claim plan(InventoryStore.View baseline, Map<Integer, Reward> before, Integer selected,
                       boolean allOrNothing) throws IOException {
        int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
        var updated = baseline;
        var remaining = new LinkedHashMap<>(before);
        var received = new ArrayList<Reward>();
        for (var choice : before.entrySet()) {
            if (selected != null && !selected.equals(choice.getKey())) continue;
            var reward = choice.getValue();
            var result = InventoryRewardGrant.add(updated, reward.itemId(), reward.amount());
            if (allOrNothing && result.amount() < reward.amount())
                return new Claim(baseline, before, List.of(), beforeFree, beforeFree);
            updated = result.view();
            if (result.amount() > 0) received.add(new Reward(reward.itemId(), result.amount(), reward.rate()));
            if (result.amount() == reward.amount()) remaining.remove(choice.getKey());
            else remaining.put(choice.getKey(), new Reward(reward.itemId(), reward.amount() - result.amount(), reward.rate()));
        }
        return new Claim(updated, remaining, received, beforeFree, InventoryItemGrant.freeBagSlots(updated));
    }

    private void confirmed(Run run, Player player, Rewards rewards, Integer selected, ActionMenu source, int page,
                           Claim claim) {
        synchronized (rewards) {
            rewards.busy = false;
            if (rewards.bossDrop != null) rewards.bossDrop.release().run();
            boolean ownerMatch = rewards.treasureRoomId != null
                    ? treasureRewards(run, player, rewards.treasureRoomId) == rewards
                    : rewards(run, player) == rewards;
            if (ownerMatch) {
                rewards.pending.clear();
                if (run.definition().type() == ChallengeType.DUNGEON) rewards.pending.putAll(claim.remaining());
                rewards.displayCache.keySet().retainAll(rewards.pending.keySet());
            }
            if (!sameAccount(player, rewards)) return;
            if (!claim.received().isEmpty()) {
                if (source != null) GuiSound.CLAIM.play(player);
                send(player, rewards.session, "challenge_rewards_received",
                        Component.text(claim.received().stream().mapToLong(Reward::amount).sum()));
                if (run.definition().type() == ChallengeType.BOSS)
                    inventory.announceDrops(player, inventory.definitions(rewards.session), "BOSS", claim.received());
            }
            boolean unclaimed = selected == null ? !claim.remaining().isEmpty() : claim.remaining().containsKey(selected);
            if (unclaimed && (rewards.bossDrop == null || !rewards.bossDrop.bagFull())) {
                GuiSound.DENY.play(player);
                send(player, rewards.session, run.definition().type() == ChallengeType.BOSS
                        ? "mob_drops_discarded" : "challenge_rewards_full");
            } else if (!claim.received().isEmpty() && (rewards.bossDrop == null || !rewards.bossDrop.bagFull())) {
                inventory.notifyLowBagSpace(player, rewards.session, claim.beforeFree(), claim.afterFree());
            }
            if (source != null && menuOpen(player, rewards.menu)) show(run, player, rewards, page, null);
        }
    }

    private boolean sameAccount(Player player, Rewards rewards) {
        Session session = rewards.session;
        var character = session.character;
        return sessions.isCurrent(player, session) && character != null && rewards.account.equals(character.accountId());
    }

    private Rewards rewards(Run run, Player player) {
        Map<Player, Rewards> claims = byRun.get(run);
        return claims == null ? null : claims.get(player);
    }

    private Rewards treasureRewards(Run run, Player player, int roomId) {
        var byRoom = treasureByRun.get(run);
        if (byRoom == null) return null;
        var claims = byRoom.get(roomId);
        return claims == null ? null : claims.get(player);
    }

    private boolean claimEligible(Run run, Player player, Rewards rewards) {
        return eligible(run, player, rewards) && activeRecipient(run.definition().type(), player);
    }

    public boolean activeRecipient(ChallengeType type, Player player) {
        return (type != ChallengeType.DUNGEON && type != ChallengeType.BOSS) || !afk.isAfk(player);
    }

    private boolean eligible(Run run, Player player, Rewards rewards) {
        Session session = rewards.session;
        var character = session.character;
        boolean ownerMatch = rewards.treasureRoomId != null
                ? treasureRewards(run, player, rewards.treasureRoomId) == rewards
                        && (run.state() == ChallengeRuns.State.RUNNING || run.state() == ChallengeRuns.State.RESULT)
                        && player.isOnline() && run.instance() != null
                        && player.getInstance() == run.instance() && run.members().contains(player)
                : rewards(run, player) == rewards && inResult(run, player);
        return ownerMatch && sessions.isCurrent(player, session)
                && !session.joining && !session.transferring && !session.reloading
                && character != null && character.gameplay() && rewards.account.equals(character.accountId());
    }

    private static boolean inResult(Run run, Player player) {
        return run.state() == ChallengeRuns.State.RESULT && player.isOnline() && run.instance() != null
                && player.getInstance() == run.instance() && run.members().contains(player);
    }

    private static boolean menuOpen(Player player, ActionMenu menu) {
        return menu != null && player.getOpenInventory() instanceof ActionMenu display
                && BedrockInventoryBridge.logical(display) == menu;
    }

    private ItemStack display(Player player, Session session, Rewards rewards, int rewardKey, Reward reward) {
        var masters = inventory.definitions(session);
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        if (rewards.cacheMasters != masters || !Objects.equals(rewards.cacheLanguage, session.language)
                || rewards.cacheJavaPack != session.guiPackReady || rewards.cacheBedrock != bedrock) {
            rewards.displayCache.clear();
            rewards.cacheMasters = masters;
            rewards.cacheLanguage = session.language;
            rewards.cacheJavaPack = session.guiPackReady;
            rewards.cacheBedrock = bedrock;
        }
        var cached = rewards.displayCache.get(rewardKey);
        if (cached != null && cached.reward().equals(reward)) return cached.stack();
        JsonObject master = masters.item(reward.itemId());
        String label = master == null || !master.has("name") ? reward.itemId() : master.get("name").getAsString();
        ItemStack display = ItemAppearance.displayStack(master, reward.itemId(), label, reward.amount(),
                master != null && master.has("equipment"), session.guiPackReady,
                bedrock, null, masters::item, masters::characterClass);
        ItemStack rendered = withRewardInstructions(display, api.messages(), session.language, reward.amount());
        rewards.displayCache.put(rewardKey, new CachedDisplay(reward, rendered));
        return rendered;
    }

    public static Component rewardTitle(MessageCatalog messages, String language, String name) {
        return messages.component(language, "challenge_rewards_title", rewardName(name));
    }

    private static Component rewardName(String label) {
        return LegacyComponentSerializer.legacyAmpersand()
                .deserialize(label.replace('§', '&').replace('\r', ' ').replace('\n', ' '));
    }

    public static ItemStack withRewardInstructions(ItemStack item, MessageCatalog messages, String language, long count) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(Component.empty());
        lore.add(messages.component(language, "challenge_rewards_quantity", Component.text(count))
                .decoration(TextDecoration.ITALIC, false));
        lore.add(messages.component(language, "challenge_rewards_take")
                .decoration(TextDecoration.ITALIC, false));
        return item.withLore(lore);
    }

    public static void addControls(ActionMenu menu, MessageCatalog messages, String language, int page, int count,
                            IntConsumer navigate, Runnable claimAll, Runnable close) {
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = PAGE_SIZE; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        addPageControl(menu, messages, language, 45, "previous", page > 0, () -> navigate.accept(page - 1));
        menu.button(49, controlName(Material.HOPPER, messages, language, "challenge_rewards_take_all")
                .withLore(List.of(messages.component(language, "challenge_rewards_take_all_help")
                        .decoration(TextDecoration.ITALIC, false))), claimAll);
        menu.button(50, InventoryMenusPaperArt.icon("close",
                controlName(Material.BARRIER, messages, language, "challenge_entry_close")), close);
        addPageControl(menu, messages, language, 53, "next", page + 1 < count, () -> navigate.accept(page + 1));
    }

    private static void addPageControl(ActionMenu menu, MessageCatalog messages, String language, int slot,
                                       String role, boolean enabled, Runnable action) {
        var icon = controlName(Material.PLAYER_HEAD, messages, language,
                enabled ? "challenge_" + role + "_page" : "gui_page_disabled");
        if (!enabled) icon = icon.withLore(List.of(messages.component(language, "gui_page_disabled_help")
                .decoration(TextDecoration.ITALIC, false)));
        icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", icon);
        if (enabled) menu.button(slot, icon, action);
        else menu.setItemStack(slot, ActionMenu.control(icon));
    }

    private static ItemStack controlName(Material material, MessageCatalog messages, String language, String key) {
        return ItemStack.of(material).withCustomName(messages.component(language, key));
    }

    private Component message(Session session, String key, Component... args) {
        return api.messages().component(session.language, key, args);
    }

    private void send(Player player, Session session, String key, Component... args) {
        api.messages().sendSystem(player, session.language, key, args);
    }
}
