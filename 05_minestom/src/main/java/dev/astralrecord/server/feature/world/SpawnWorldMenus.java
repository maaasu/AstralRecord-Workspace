package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.trait.InstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.TaskSchedule;

public final class SpawnWorldMenus {
    /** 退避テレポート後、クライアント側のポータル接触状態が解除されるのを待つ遅延（旧 Paper 版と同じ 10 tick = 0.5 秒）。 */
    static final int PORTAL_GUI_OPEN_DELAY_TICKS = 10;
    /** 失敗・抑止時に連続接触の再試行を待つクールダウン（旧 Paper 版と同じ 20 tick = 1.0 秒）。 */
    static final int PORTAL_RETRY_COOLDOWN_TICKS = 20;
    /** 非同期テレポートが遅延した場合でも待機状態を自動回収する保険タイムアウト（10 秒）。 */
    private static final int PORTAL_EVACUATION_FALLBACK_TICKS = 200;
    private static final double PORTAL_HORIZONTAL_MARGIN = 0.03;
    private static final double PORTAL_BOTTOM_MARGIN = 0.04;
    private static final double PORTAL_TOP_MARGIN = 0.01;
    private static final double EVACUATED_ORIGIN_RADIUS_SQUARED = 9.0;

    private record PortalEvacuation(Instance instance, PlayerSessions.Session session, long generation, Object token) {}

    private record ClearBlockRange(Instance instance, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        boolean matches(Instance target, int x0, int x1, int y0, int y1, int z0, int z1) {
            return instance == target && minX == x0 && maxX == x1
                    && minY == y0 && maxY == y1 && minZ == z0 && maxZ == z1;
        }
    }

    /** ステラシード選択ボタンの配置スロット（エリヴァ超大陸 slot 40 の1マス上）。 */
    public static final int STELLA_SEED_SLOT = 31;

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Map<Player, Object> pending = new ConcurrentHashMap<>();
    private final Map<Player, PortalEvacuation> portalEvacuations = new ConcurrentHashMap<>();
    private final Map<Player, ClearBlockRange> clearBlockRanges = new ConcurrentHashMap<>();
    private final Map<InstanceContainer, EventNode<InstanceEvent>> basePortalNodes = new ConcurrentHashMap<>();
    private final Object basePortalNodesLock = new Object();
    private volatile Consumer<Player> stellaSeedAction;
    private volatile Predicate<Player> stellaSeedActive = player -> false;

    public SpawnWorldMenus(Worlds worlds, PlayerSessions sessions, MessageCatalog messages) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.messages = messages;
    }

    /** 拠点のワールド選択画面からステラシード・ゲートを開閉できるように接続する。 */
    public SpawnWorldMenus enableStellaSeed(Consumer<Player> onSelect, Predicate<Player> hasOpenGate) {
        this.stellaSeedAction = onSelect;
        this.stellaSeedActive = hasOpenGate == null ? player -> false : hasOpenGate;
        return this;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, e -> {
            var player = e.getPlayer();
            pending.remove(player);
            portalEvacuations.remove(player);
            clearBlockRanges.remove(player);
        });
        events.addListener(PlayerDeathEvent.class, e -> {
            var player = e.getPlayer();
            portalEvacuations.remove(player);
            clearBlockRanges.remove(player);
        });
        events.addListener(PlayerSpawnEvent.class, e -> {
            var player = e.getPlayer();
            portalEvacuations.remove(player);
            clearBlockRanges.remove(player);
        });
        // 拠点ワールドのインスタンスノードだけに移動リスナーを接続し、他ワールドでの常時発火を避ける。
        // 先に通知登録してから初回同期することで、初期化直後のリロード取りこぼしを防ぐ。
        worlds.onLayoutChanged(this::syncBasePortalListeners);
        syncBasePortalListeners();
        events.addListener(PlayerInputEvent.class, event -> {
            if (!event.hasPressedShiftKey()) return;
            var player = event.getPlayer();
            if (!ready(player) || player.getOpenInventory() != null || InputSeat.active(player)
                    || DialogMenus.isOpen(player) || pending.containsKey(player))
                return;
            var id = worlds.worldId(player.getInstance());
            if (id == null || !SpawnWorldNavigation.near(worlds.spawn(id), player.getPosition())) return;
            if (worlds.isBase(id)) open(player, () -> atOrigin(player, id));
            else if (worlds.isOverworld(id) && worlds.contains(Worlds.FIRST_WORLD))
                move(player, Worlds.FIRST_WORLD, () -> atOrigin(player, id) && worlds.isOverworld(id));
        });
    }

    private void syncBasePortalListeners() {
        synchronized (basePortalNodesLock) {
            Map<InstanceContainer, String> currentBases = worlds.baseInstances();
            basePortalNodes.entrySet().removeIf(entry -> {
                if (currentBases.containsKey(entry.getKey())) return false;
                InstanceContainer removed = entry.getKey();
                removed.eventNode().removeChild(entry.getValue());
                clearBlockRanges.values().removeIf(range -> range.instance() == removed);
                return true;
            });
            for (var entry : currentBases.entrySet()) {
                InstanceContainer instance = entry.getKey();
                if (basePortalNodes.containsKey(instance)) continue;
                var node = EventNode.type("spawn-world-portal-" + entry.getValue(), EventFilter.INSTANCE);
                node.addListener(PlayerMoveEvent.class, event -> onBaseMove(instance, event));
                instance.eventNode().addChild(node);
                basePortalNodes.put(instance, node);
            }
        }
    }

    private void onBaseMove(Instance instance, PlayerMoveEvent event) {
        if (event.isCancelled()) return;
        var player = event.getPlayer();
        var before = player.getPosition();
        var after = event.getNewPosition();
        if (before.x() == after.x() && before.y() == after.y() && before.z() == after.z()) return;
        if (portalEvacuations.containsKey(player)) return;
        var bounds = player.getBoundingBox();
        double halfWidth = bounds.width() / 2 + PORTAL_HORIZONTAL_MARGIN;
        int minX = (int) Math.floor(after.x() - halfWidth);
        int maxX = (int) Math.floor(after.x() + halfWidth);
        int minY = (int) Math.floor(after.y() - PORTAL_BOTTOM_MARGIN);
        int maxY = (int) Math.floor(after.y() + bounds.height() - PORTAL_TOP_MARGIN);
        int minZ = (int) Math.floor(after.z() - halfWidth);
        int maxZ = (int) Math.floor(after.z() + halfWidth);
        ClearBlockRange cached = clearBlockRanges.get(player);
        if (cached != null && cached.matches(instance, minX, maxX, minY, maxY, minZ, maxZ)) return;
        if (!touchingNetherPortal(instance, minX, maxX, minY, maxY, minZ, maxZ)) {
            clearBlockRanges.put(player, new ClearBlockRange(instance, minX, maxX, minY, maxY, minZ, maxZ));
            return;
        }
        clearBlockRanges.remove(player);
        requestPortalEvacuation(player, instance);
    }

    private void requestPortalEvacuation(Player player, Instance instance) {
        var id = worlds.worldId(instance);
        var session = sessions.get(player);
        if (id == null || !worlds.isBase(id) || session == null || !ready(player)
                || player.getOpenInventory() != null || InputSeat.active(player)
                || DialogMenus.isOpen(player) || pending.containsKey(player)) {
            return;
        }
        long generation = session.characterGeneration;
        var evacuation = new PortalEvacuation(instance, session, generation, new Object());
        if (portalEvacuations.putIfAbsent(player, evacuation) != null) return;
        scheduleEvacuationRelease(player, evacuation, PORTAL_EVACUATION_FALLBACK_TICKS);
        MinecraftServer.getSchedulerManager()
                .scheduleNextTick(() -> evacuateFromPortal(player, evacuation, id));
    }

    private void scheduleEvacuationRelease(Player player, PortalEvacuation evacuation, int delayTicks) {
        MinecraftServer.getSchedulerManager()
                .buildTask(() -> portalEvacuations.remove(player, evacuation))
                .delay(TaskSchedule.tick(delayTicks))
                .schedule();
    }

    private void evacuateFromPortal(Player player, PortalEvacuation evacuation, String id) {
        if (!evacuation.equals(portalEvacuations.get(player))) return;
        var session = evacuation.session();
        if (!sessions.isCurrent(player, session) || session.characterGeneration != evacuation.generation()
                || !ready(player) || player.getInstance() != evacuation.instance()
                || !id.equals(worlds.worldId(evacuation.instance())) || !worlds.isBase(id)
                || player.getOpenInventory() != null || InputSeat.active(player)
                || DialogMenus.isOpen(player) || pending.containsKey(player)) {
            portalEvacuations.remove(player, evacuation);
            return;
        }
        Pos spawn = worlds.findSpawn(id);
        if (spawn == null) {
            portalEvacuations.remove(player, evacuation);
            return;
        }
        // ポータル内に留まったままチェスト GUI を開くとクライアント側で強制クローズされるため、
        // 先に拠点スポーンへ退避してから一定 tick 後にワールド選択 GUI を開く。
        worlds.travel(player, id, spawn).whenComplete((ignored, failure) -> {
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                if (!(cause instanceof CancellationException)) {
                    ServerExceptions.report("SpawnWorldMenus#evacuateFromPortal", cause);
                }
                scheduleEvacuationRelease(player, evacuation, PORTAL_RETRY_COOLDOWN_TICKS);
                return;
            }
            MinecraftServer.getSchedulerManager()
                    .buildTask(() -> openAfterPortalEvacuation(player, evacuation, id))
                    .delay(TaskSchedule.tick(PORTAL_GUI_OPEN_DELAY_TICKS))
                    .schedule();
        });
    }

    private void openAfterPortalEvacuation(Player player, PortalEvacuation evacuation, String id) {
        if (!evacuation.equals(portalEvacuations.get(player))) return;
        var session = evacuation.session();
        var instance = evacuation.instance();
        if (!sessions.isCurrent(player, session) || session.characterGeneration != evacuation.generation()
                || !ready(player) || player.getInstance() != instance
                || !id.equals(worlds.worldId(instance)) || !worlds.isBase(id)) {
            portalEvacuations.remove(player, evacuation);
            return;
        }
        if (player.getOpenInventory() != null || InputSeat.active(player)
                || DialogMenus.isOpen(player) || pending.containsKey(player)
                || touchingNetherPortal(player.getBoundingBox(), instance, player.getPosition())) {
            scheduleEvacuationRelease(player, evacuation,
                    Math.max(1, PORTAL_RETRY_COOLDOWN_TICKS - PORTAL_GUI_OPEN_DELAY_TICKS));
            return;
        }
        if (!portalEvacuations.remove(player, evacuation)) return;
        Pos openedPos = player.getPosition();
        open(player, () -> atEvacuatedBase(player, instance, id, openedPos));
    }

    static boolean touchingNetherPortal(BoundingBox bounds, Instance instance, Pos at) {
        if (instance == null) return false;
        double halfWidth = bounds.width() / 2 + PORTAL_HORIZONTAL_MARGIN;
        int minX = (int) Math.floor(at.x() - halfWidth);
        int maxX = (int) Math.floor(at.x() + halfWidth);
        int minY = (int) Math.floor(at.y() - PORTAL_BOTTOM_MARGIN);
        int maxY = (int) Math.floor(at.y() + bounds.height() - PORTAL_TOP_MARGIN);
        int minZ = (int) Math.floor(at.z() - halfWidth);
        int maxZ = (int) Math.floor(at.z() + halfWidth);
        return touchingNetherPortal(instance, minX, maxX, minY, maxY, minZ, maxZ);
    }

    static boolean touchingNetherPortal(Instance instance, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        if (instance == null) return false;
        int minChunkX = minX >> 4;
        int maxChunkX = maxX >> 4;
        int minChunkZ = minZ >> 4;
        int maxChunkZ = maxZ >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            int xStart = Math.max(minX, chunkX << 4);
            int xEnd = Math.min(maxX, (chunkX << 4) + 15);
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                var chunk = instance.getChunk(chunkX, chunkZ);
                if (chunk == null) continue;
                int zStart = Math.max(minZ, chunkZ << 4);
                int zEnd = Math.min(maxZ, (chunkZ << 4) + 15);
                chunk.lockReadLock();
                try {
                    if (!chunk.isLoaded()) continue;
                    for (int x = xStart; x <= xEnd; x++) {
                        for (int z = zStart; z <= zEnd; z++) {
                            for (int y = minY; y <= maxY; y++) {
                                if (chunk.getBlock(x, y, z).compare(Block.NETHER_PORTAL)) return true;
                            }
                        }
                    }
                } finally {
                    chunk.unlockReadLock();
                }
            }
        }
        return false;
    }

    private boolean ready(Player player) {
        var session = sessions.get(player);
        return player.isOnline() && !player.isDead() && session != null && !session.departed
                && !session.joining && !session.transferring && !session.reloading
                && session.character != null && session.character.gameplay();
    }

    private long owned(Player player, String id) {
        var session = sessions.get(player);
        if (session == null || session.character == null || session.inventory.blocked()) return 0;
        var view = session.inventory.view();
        if (view == null || !view.accountId().equals(session.character.accountId())) return 0;
        var wallet = view.container("CURRENCY");
        if (wallet == null || !wallet.enabled()) return 0;
        long count = 0;
        for (var row : wallet.rows()) {
            if (row.quantity() > 0 && id.equalsIgnoreCase(row.itemId()) && "currency".equalsIgnoreCase(row.category()))
                count += Math.min(row.quantity(), Long.MAX_VALUE - count);
        }
        return count;
    }

    private Component requirementName(Player player, String id) {
        var session = sessions.get(player);
        var definitions = session == null ? null : session.inventoryDefinitions;
        var item = definitions == null || id == null || id.isBlank() ? null : definitions.item(id);
        var name = item == null ? null : item.get("name");
        if (name != null && name.isJsonPrimitive() && name.getAsJsonPrimitive().isString()
                && !name.getAsString().isBlank())
            return LegacyComponentSerializer.legacyAmpersand().deserialize(name.getAsString().replace('§', '&'));
        return messages.component(sessions.language(player), "spawn_world_unknown_key");
    }

    public static String entryHint(SpawnWorldNavigation.Destination destination, boolean mounted, long owned) {
        if (!mounted) return "spawn_world_not_loaded";
        if (destination.consumes()) return "spawn_world_consuming_unavailable";
        if (destination.requirement() != null && destination.requirement().isBlank()) return "spawn_world_unknown_key";
        if (destination.requirement() != null && owned == 0) return "spawn_world_missing_key";
        return "spawn_world_click";
    }

    public static List<Component> destinationLore(MessageCatalog messages, String language,
            SpawnWorldNavigation.Destination destination, boolean mounted, long owned, Component requirementName) {
        var lore = new ArrayList<Component>();
        if (!destination.description().isBlank())
            destination.description().lines().forEach(line -> lore.add(Component.text(line, NamedTextColor.GRAY)));
        var guide = destination.guide();
        if (guide != null) {
            String level = range(guide.minLevel(), guide.maxLevel());
            String party = range(guide.minParty(), guide.maxParty());
            if (level != null) lore.add(messages.component(language, "spawn_world_recommended_level",
                    Component.text("Lv." + level, NamedTextColor.GREEN)));
            if (party != null) lore.add(messages.component(language, "spawn_world_recommended_party",
                    Component.text(party + "人", NamedTextColor.GREEN)));
            for (String note : guide.notes()) lore.add(Component.text("・", NamedTextColor.DARK_GRAY)
                    .append(LegacyComponentSerializer.legacyAmpersand().deserialize(note.replace('§', '&'))));
        }
        if (destination.requirement() != null && !destination.requirement().isBlank() && !destination.consumes()) {
            lore.add(Component.empty());
            lore.add(messages.component(language, "spawn_world_requirement", requirementName, Component.text(owned)));
            lore.add(messages.component(language, "spawn_world_keep_key"));
        }
        lore.add(messages.component(language, entryHint(destination, mounted, owned)));
        return lore;
    }

    private static String range(Integer min, Integer max) {
        if (min == null) return max == null ? null : "1-" + max;
        if (max == null || max < min) return min + "+";
        return min + "-" + max;
    }

    private boolean atOrigin(Player player, String origin) {
        return ready(player) && origin.equals(worlds.worldId(player.getInstance()))
                && SpawnWorldNavigation.near(worlds.spawn(origin), player.getPosition());
    }

    private boolean atEvacuatedBase(Player player, Instance instance, String origin, Pos openedPos) {
        if (!ready(player) || player.getInstance() != instance
                || !origin.equals(worlds.worldId(instance)) || !worlds.isBase(origin))
            return false;
        Pos current = player.getPosition();
        if (current.distanceSquared(openedPos) <= EVACUATED_ORIGIN_RADIUS_SQUARED) return true;
        Pos spawn = worlds.findSpawn(origin);
        return spawn != null && SpawnWorldNavigation.near(spawn, current);
    }

    private boolean canEnter(Player player, String destination) {
        return worlds.overworldDestinations().stream().filter(row -> row.id().equals(destination))
                .anyMatch(row -> row.selectable(worlds.contains(destination), id -> owned(player, id) > 0));
    }

    private void open(Player player, BooleanSupplier originValid) {
        var destinations = worlds.overworldDestinations();
        if (destinations.isEmpty()) {
            messages.sendSystem(player, sessions.language(player), "P_5769");
            return;
        }
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                Component.text("オーバーワールド転送", NamedTextColor.AQUA, TextDecoration.BOLD));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 45; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        for (var destination : destinations) {
            String icon = destination.icon().strip().toLowerCase(Locale.ROOT);
            Material material = icon.isBlank() ? null : Material.fromKey(icon.contains(":") ? icon : "minecraft:" + icon);
            var lore = destinationLore(messages, sessions.language(player), destination,
                    worlds.contains(destination.id()), destination.requirement() == null ? 0 : owned(player, destination.requirement()),
                    requirementName(player, destination.requirement()));
            var item = ItemStack.of(material == null || material == Material.AIR ? Material.GRASS_BLOCK : material)
                    .withCustomName(LegacyComponentSerializer.legacyAmpersand().deserialize(destination.name().replace('§', '&'))
                            .decorate(TextDecoration.BOLD))
                    .withLore(lore);
            menu.button(destination.slot(), item, () -> {
                if (!originValid.getAsBoolean()) { GuiSound.DENY.play(player); return; }
                if (!canEnter(player, destination.id())) {
                    GuiSound.DENY.play(player);
                    String hint = entryHint(destination, worlds.contains(destination.id()),
                            destination.requirement() == null ? 0 : owned(player, destination.requirement()));
                    messages.sendSystem(player, sessions.language(player),
                            "spawn_world_click".equals(hint) ? "world_unavailable" : hint);
                    return;
                }
                GuiSound.SELECT.play(player);
                player.closeInventory();
                move(player, destination.id(), () -> originValid.getAsBoolean() && canEnter(player, destination.id()));
            });
        }
        Consumer<Player> stellaAction = this.stellaSeedAction;
        if (stellaAction != null) {
            boolean openGate = stellaSeedActive.test(player);
            var stellaLore = List.<Component>of(
                    Component.text("自分専用の開拓空間へ通じるゲートを", NamedTextColor.GRAY),
                    Component.text("拠点スポーン周囲へ展開します（30秒間）。", NamedTextColor.GRAY),
                    Component.empty(),
                    Component.text("・パーティメンバーとゲートを共有（最大6人）", NamedTextColor.DARK_AQUA),
                    Component.text("・ゲートに触れると入場 / 再クリックで閉じる", NamedTextColor.DARK_AQUA),
                    Component.empty(),
                    openGate
                            ? Component.text("▶ クリックして展開中のゲートを閉じる", NamedTextColor.GOLD, TextDecoration.BOLD)
                            : Component.text("▶ クリックしてステラシード・ゲートを開く", NamedTextColor.AQUA, TextDecoration.BOLD));
            var stellaIcon = ItemStack.of(Material.NETHER_STAR)
                    .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, openGate)
                    .withCustomName(Component.text("✦ ステラシード", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .withLore(stellaLore);
            menu.button(STELLA_SEED_SLOT, stellaIcon, () -> {
                if (!originValid.getAsBoolean()) {
                    GuiSound.DENY.play(player);
                    return;
                }
                GuiSound.SELECT.play(player);
                player.closeInventory();
                stellaAction.accept(player);
            });
        }
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private void move(Player player, String destination, BooleanSupplier permitted) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !ready(player)) return;
        long generation = session.characterGeneration;
        BooleanSupplier sameCharacter = () -> {
            var current = session.character;
            return sessions.isCurrent(player, session) && session.characterGeneration == generation
                    && current != null && character.accountId().equals(current.accountId()) && ready(player);
        };
        var guard = new Object();
        if (pending.putIfAbsent(player, guard) != null) return;
        worlds.travelFromSpawn(player, destination, () -> sameCharacter.getAsBoolean() && permitted.getAsBoolean())
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                        if (!(cause instanceof CancellationException)) {
                            ServerExceptions.report("SpawnWorldMenus#move", cause);
                        }
                    }
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        if (pending.remove(player, guard) && failure != null && sameCharacter.getAsBoolean())
                            player.sendMessage(travelFailure(session.language));
                    });
                });
    }

    private Component travelFailure(String language) {
        try {
            return messages.system(language, "P_7812");
        } catch (IllegalArgumentException missing) {
            // メッセージキー未定義時のフォールバック表示。
            return LegacyComponentSerializer.legacyAmpersand().deserialize(
                    "&8[&6AstralRecord&8]&r &c移動できませんでした。時間をおいてもう一度お試しください。");
        }
    }
}
