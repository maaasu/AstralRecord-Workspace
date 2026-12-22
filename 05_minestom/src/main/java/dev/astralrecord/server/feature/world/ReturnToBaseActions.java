package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.world.ReturnPolicy.Mode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * メインメニュー等から呼び出す拠点帰還処理。
 *
 * <p>{@link ReturnPolicy} による許可制で可否とコストを判定する。
 * 無料対象ワールド（拠点・ハブ・スキルツリー・ステラシード等）は待機とコスト消費なしで即座に帰還し、
 * オーバーワールド等の有料対象ワールドはレベルに応じたゴールド（100 × Lv）を支払い、
 * 3秒間静止した後に拠点へ帰還する。
 */
public final class ReturnToBaseActions implements AutoCloseable {
    public static final long BASE_GOLD_COST = 100L;
    private static final int RETURN_DELAY_TICKS = 60;
    private static final int EFFECT_PERIOD_TICKS = 5;
    private static final int RING_POINTS = 20;
    private static final double MOVE_CANCEL_DIST_SQ = 0.25 * 0.25;
    private static final Title.Times COUNTDOWN_TITLE_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofMillis(1100L), Duration.ofMillis(150L));
    private static final Title.Times RESULT_TITLE_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofSeconds(2L), Duration.ofMillis(250L));

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;
    private final MessageCatalog messages;
    private final ReturnPolicy policy;
    private final Map<UUID, PendingReturn> pendingReturns = new ConcurrentHashMap<>();
    private final EventListener<PlayerDisconnectEvent> disconnectListener;
    private final EventListener<PlayerDeathEvent> deathListener;
    private final Task tickTask;

    public ReturnToBaseActions(
            Worlds worlds,
            PlayerSessions sessions,
            InventoryActions inventories,
            MessageCatalog messages,
            ReturnPolicy policy) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.inventories = inventories;
        this.messages = messages;
        this.policy = policy;
        this.disconnectListener = EventListener.of(PlayerDisconnectEvent.class,
                event -> cancelPending(event.getPlayer().getUuid(), false));
        this.deathListener = EventListener.of(PlayerDeathEvent.class,
                event -> cancelPending(event.getPlayer().getUuid(), false));
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(disconnectListener);
        events.addListener(deathListener);
        this.tickTask = MinecraftServer.getSchedulerManager()
                .buildTask(this::tickAll)
                .repeat(TaskSchedule.tick(1))
                .schedule();
    }

    /** プレイヤーレベルに応じた帰還ゴールドコストを返す。 */
    public static long calculateGoldCost(int playerLevel) {
        return BASE_GOLD_COST * Math.max(1, playerLevel);
    }

    /** 現在のプレイヤーの帰還区分を返す。 */
    public Mode mode(Player player) {
        if (player == null) return Mode.DENIED;
        Instance instance = player.getInstance();
        String worldId = instance == null ? null : worlds.id(instance);
        String worldType = worldId == null ? null : worlds.worldType(worldId);
        return policy.evaluate(player, instance, worldId, worldType);
    }

    /** メインメニューの帰還ボタンに表示する説明行を返す。 */
    public List<Component> menuDetails(Player player, String language, int playerLevel) {
        Mode current = mode(player);
        return switch (current) {
            case FREE -> List.of(
                    messages.component(language, "return_menu_free"));
            case PAID -> List.of(
                    messages.component(language, "main_warp_help"),
                    messages.component(language, "return_menu_cost",
                            Component.text(formatGold(calculateGoldCost(playerLevel))),
                            Component.text(Math.max(1, playerLevel))));
            case DENIED -> List.of(
                    messages.component(language, "return_menu_denied"));
        };
    }

    /** 帰還を開始する。無料対象は即時帰還、有料対象は3秒静止カウントダウンを開始する。 */
    public boolean request(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) return false;
        Session session = sessions.gameplay(player);
        if (session == null || session.character == null || session.joining || session.reloading || session.transferring) {
            return false;
        }
        String language = session.language;
        Mode current = mode(player);
        if (current == Mode.DENIED) {
            GuiSound.DENY.play(player);
            messages.sendSystem(player, language, "return_denied");
            return false;
        }
        String baseWorldId = worlds.firstBase();
        if (baseWorldId == null) {
            GuiSound.DENY.play(player);
            messages.sendSystem(player, language, "return_failed");
            showResultTitle(player, language, "return_title_failed", "return_failed");
            return false;
        }
        if (current == Mode.FREE) {
            cancelPending(player.getUuid(), false);
            return executeImmediateReturn(player, session, baseWorldId);
        }
        return beginPaidReturn(player, session, baseWorldId);
    }

    private boolean executeImmediateReturn(Player player, Session session, String baseWorldId) {
        String language = session.language;
        long generation = session.characterGeneration;
        player.playSound(Sound.sound(SoundEvent.ITEM_CHORUS_FRUIT_TELEPORT, Sound.Source.PLAYER, 0.9f, 1.05f));
        BooleanSupplier permitted = () -> validSession(player, session, generation)
                && mode(player) == Mode.FREE;
        var future = player.getInstance() == worlds.instance(baseWorldId)
                ? worlds.travel(player, baseWorldId)
                : worlds.travelGuarded(player, baseWorldId, null, permitted);
        future.whenComplete((unused, failure) ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline()) return;
                    if (failure != null) {
                        logUnexpected("ReturnToBaseActions#executeImmediateReturn", failure);
                        messages.sendSystem(player, language, "return_failed");
                        showResultTitle(player, language, "return_title_failed", "return_failed");
                        playDeactivateSound(player);
                        return;
                    }
                    messages.sendSystem(player, language, "return_complete_free");
                    showResultTitle(player, language, "return_title_complete", "return_subtitle_complete");
                    playArrivalEffects(player);
                }));
        return true;
    }

    private boolean beginPaidReturn(Player player, Session session, String baseWorldId) {
        String language = session.language;
        InventoryStore.View view = session.inventory.view();
        if (view == null) {
            GuiSound.DENY.play(player);
            messages.sendSystem(player, language, "inventory_loading");
            return false;
        }
        long goldCost = calculateGoldCost(session.character.level());
        long balance = GoldCurrency.balance(view);
        if (balance < goldCost) {
            GuiSound.DENY.play(player);
            Component costText = Component.text(formatGold(goldCost));
            messages.sendSystem(player, language, "return_insufficient_gold", costText);
            showResultTitle(player, language, "return_title_failed", "return_insufficient_gold", costText);
            return false;
        }

        cancelPending(player.getUuid(), false);

        BossBar bossBar = BossBar.bossBar(
                messages.component(language, "return_bossbar", Component.text(secondsRemaining(0))),
                0.0f,
                BossBar.Color.BLUE,
                BossBar.Overlay.PROGRESS);
        player.showBossBar(bossBar);

        PendingReturn pending = new PendingReturn(
                player, session, session.characterGeneration,
                player.getInstance(), player.getPosition(),
                baseWorldId, goldCost, bossBar, language);
        pendingReturns.put(player.getUuid(), pending);

        updateCountdownDisplay(pending, secondsRemaining(0));
        player.playSound(Sound.sound(SoundEvent.BLOCK_BEACON_ACTIVATE, Sound.Source.PLAYER, 0.75f, 1.15f));
        playChargeEffects(player, 0);
        messages.sendSystem(player, language, "return_started", Component.text(formatGold(goldCost)));
        return true;
    }

    private void tickAll() {
        if (pendingReturns.isEmpty()) return;
        for (PendingReturn pending : pendingReturns.values()) {
            tickPending(pending);
        }
    }

    private void tickPending(PendingReturn pending) {
        Player player = pending.player;
        if (pendingReturns.get(player.getUuid()) != pending) return;
        if (!validSession(player, pending.session, pending.generation)) {
            cancelPending(player.getUuid(), pending, false);
            return;
        }
        Mode currentMode = mode(player);
        if (currentMode == Mode.DENIED) {
            cancelPending(player.getUuid(), pending, false);
            messages.sendSystem(player, pending.language, "return_denied");
            return;
        }
        if (player.getInstance() != pending.startInstance || movedTooFar(pending.startPosition, player.getPosition())) {
            cancelPending(player.getUuid(), pending, true);
            return;
        }
        pending.elapsedTicks++;
        float progress = Math.min(1.0f, (float) pending.elapsedTicks / RETURN_DELAY_TICKS);
        pending.bossBar.progress(progress);

        int remaining = secondsRemaining(pending.elapsedTicks);
        if (remaining != pending.lastDisplayedSeconds) {
            updateCountdownDisplay(pending, remaining);
        }
        if (pending.elapsedTicks % EFFECT_PERIOD_TICKS == 0) {
            playChargeEffects(player, pending.elapsedTicks);
        }
        if (pending.elapsedTicks >= RETURN_DELAY_TICKS) {
            completePaidReturn(pending);
        }
    }

    private void completePaidReturn(PendingReturn pending) {
        Player player = pending.player;
        if (!pendingReturns.remove(player.getUuid(), pending)) return;
        cleanup(pending);
        if (!validSession(player, pending.session, pending.generation)) return;

        Mode currentMode = mode(player);
        if (currentMode == Mode.DENIED) {
            messages.sendSystem(player, pending.language, "return_denied");
            return;
        }
        if (currentMode == Mode.FREE) {
            executeImmediateReturn(player, pending.session, pending.baseWorldId);
            return;
        }

        InventoryStore.View currentView = pending.session.inventory.view();
        if (currentView == null || GoldCurrency.balance(currentView) < pending.goldCost) {
            Component costText = Component.text(formatGold(pending.goldCost));
            messages.sendSystem(player, pending.language, "return_insufficient_gold", costText);
            showResultTitle(player, pending.language, "return_title_failed", "return_insufficient_gold", costText);
            playDeactivateSound(player);
            return;
        }

        UUID chargeOp = UUID.randomUUID();
        InventoryStore.View charged;
        try {
            charged = inventories.mutateLocal(player, currentView,
                    view -> GoldCurrency.change(view, -pending.goldCost, chargeOp));
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("ReturnToBaseActions#completePaidReturn(charge)", failure);
            messages.sendSystem(player, pending.language, "return_failed");
            showResultTitle(player, pending.language, "return_title_failed", "return_failed");
            playDeactivateSound(player);
            return;
        }
        if (charged == null) {
            messages.sendSystem(player, pending.language, "return_failed");
            showResultTitle(player, pending.language, "return_title_failed", "return_failed");
            playDeactivateSound(player);
            return;
        }

        player.playSound(Sound.sound(SoundEvent.ITEM_CHORUS_FRUIT_TELEPORT, Sound.Source.PLAYER, 0.9f, 1.05f));
        BooleanSupplier permitted = () -> validSession(player, pending.session, pending.generation)
                && mode(player) != Mode.DENIED;
        var future = player.getInstance() == worlds.instance(pending.baseWorldId)
                ? worlds.travel(player, pending.baseWorldId)
                : worlds.travelGuarded(player, pending.baseWorldId, null, permitted);
        future.whenComplete((unused, failure) ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (failure == null) {
                        if (player.isOnline()) {
                            messages.sendSystem(player, pending.language, "return_complete_paid",
                                    Component.text(formatGold(pending.goldCost)));
                            showResultTitle(player, pending.language, "return_title_complete", "return_subtitle_complete");
                            playArrivalEffects(player);
                        }
                        return;
                    }
                    logUnexpected("ReturnToBaseActions#completePaidReturn(travel)", failure);
                    refund(pending);
                    if (player.isOnline()) {
                        messages.sendSystem(player, pending.language, "return_failed");
                        showResultTitle(player, pending.language, "return_title_failed", "return_failed");
                        playDeactivateSound(player);
                    }
                }));
    }

    private void refund(PendingReturn pending) {
        Session session = pending.session;
        if (!sessions.isCurrent(pending.player, session) || session.characterGeneration != pending.generation) return;
        InventoryStore.View currentView = session.inventory.view();
        if (currentView == null) return;
        try {
            inventories.mutateLocal(pending.player, currentView,
                    view -> GoldCurrency.change(view, pending.goldCost, UUID.randomUUID()));
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("ReturnToBaseActions#refund", failure);
        }
    }

    private void cancelPending(UUID playerId, boolean notifyMoved) {
        PendingReturn pending = pendingReturns.get(playerId);
        if (pending != null) cancelPending(playerId, pending, notifyMoved);
    }

    private void cancelPending(UUID playerId, PendingReturn pending, boolean notifyMoved) {
        if (!pendingReturns.remove(playerId, pending)) return;
        cleanup(pending);
        if (notifyMoved && pending.player.isOnline()) {
            messages.sendSystem(pending.player, pending.language, "return_cancelled_moved");
            showResultTitle(pending.player, pending.language, "return_title_failed", "return_subtitle_cancelled");
            playDeactivateSound(pending.player);
        }
    }

    private void cleanup(PendingReturn pending) {
        pending.player.hideBossBar(pending.bossBar);
        pending.player.clearTitle();
    }

    private boolean validSession(Player player, Session session, long generation) {
        return player.isOnline() && !player.isDead() && !player.isRemoved()
                && sessions.isCurrent(player, session)
                && session.character != null && session.character.gameplay()
                && session.characterGeneration == generation
                && !session.joining && !session.reloading && !session.transferring && !session.departed;
    }

    private static boolean movedTooFar(Pos start, Pos current) {
        double dx = current.x() - start.x();
        double dz = current.z() - start.z();
        double dy = current.y() - start.y();
        return (dx * dx + dz * dz + dy * dy) > MOVE_CANCEL_DIST_SQ;
    }

    private void updateCountdownDisplay(PendingReturn pending, int remaining) {
        pending.lastDisplayedSeconds = remaining;
        TitleYield.before(pending.player, COUNTDOWN_TITLE_TIMES);
        Component remainingText = Component.text(remaining);
        pending.player.showTitle(Title.title(
                messages.component(pending.language, "return_title_countdown"),
                messages.component(pending.language, "return_subtitle_countdown", remainingText),
                COUNTDOWN_TITLE_TIMES));
        pending.bossBar.name(messages.component(pending.language, "return_bossbar", remainingText));
    }

    private void showResultTitle(Player player, String language, String titleKey, String subtitleKey, Component... args) {
        TitleYield.before(player, RESULT_TITLE_TIMES);
        player.showTitle(Title.title(
                messages.component(language, titleKey),
                messages.component(language, subtitleKey, args),
                RESULT_TITLE_TIMES));
    }

    private static String formatGold(long amount) {
        return String.format(Locale.JAPAN, "%,d", amount);
    }

    private static void playDeactivateSound(Player player) {
        player.playSound(Sound.sound(SoundEvent.BLOCK_BEACON_DEACTIVATE, Sound.Source.PLAYER, 0.8f, 0.85f));
    }

    private static void playChargeEffects(Player player, int elapsedTicks) {
        Instance instance = player.getInstance();
        if (instance == null) return;
        Pos base = player.getPosition();
        double radius = 0.8 + (Math.sin(elapsedTicks * 0.18) * 0.08);
        for (int i = 0; i < RING_POINTS; i++) {
            double angle = (elapsedTicks * 0.2) + ((Math.PI * 2.0 * i) / RING_POINTS);
            double x = base.x() + Math.cos(angle) * radius;
            double z = base.z() + Math.sin(angle) * radius;
            double y = base.y() + 0.25 + (Math.sin(angle + (elapsedTicks * 0.12)) * 0.12);
            player.sendPacketToViewersAndSelf(new ParticlePacket(Particle.END_ROD, x, y, z, 0f, 0f, 0f, 0f, 1));
        }
        player.sendPacketToViewersAndSelf(new ParticlePacket(
                Particle.PORTAL, base.x(), base.y() + 1.0, base.z(), 0.35f, 0.55f, 0.35f, 0.15f, 8));
        if (elapsedTicks % 20 == 0) {
            player.playSound(Sound.sound(SoundEvent.BLOCK_BEACON_AMBIENT, Sound.Source.PLAYER, 0.55f, 1.2f));
        }
    }

    private static void playArrivalEffects(Player player) {
        Instance instance = player.getInstance();
        if (instance == null) return;
        Pos base = player.getPosition();
        player.sendPacketToViewersAndSelf(new ParticlePacket(
                Particle.PORTAL, base.x(), base.y() + 1.0, base.z(), 0.5f, 0.8f, 0.5f, 0.2f, 24));
        int arrivalPoints = RING_POINTS + 4;
        for (int i = 0; i < arrivalPoints; i++) {
            double angle = (Math.PI * 2.0 * i) / arrivalPoints;
            double x = base.x() + Math.cos(angle) * 1.2;
            double z = base.z() + Math.sin(angle) * 1.2;
            player.sendPacketToViewersAndSelf(new ParticlePacket(
                    Particle.END_ROD, x, base.y() + 0.35, z, 0f, 0f, 0f, 0f, 1));
        }
        player.playSound(Sound.sound(SoundEvent.ENTITY_ENDERMAN_TELEPORT, Sound.Source.PLAYER, 0.9f, 1.05f));
    }

    private static int secondsRemaining(int elapsedTicks) {
        int remainingTicks = Math.max(0, RETURN_DELAY_TICKS - elapsedTicks);
        return Math.max(1, (int) Math.ceil(remainingTicks / 20.0));
    }

    private static void logUnexpected(String source, Throwable failure) {
        Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
        if (!(cause instanceof CancellationException)) {
            ServerExceptions.report(source, cause);
        }
    }

    @Override
    public void close() {
        tickTask.cancel();
        var events = MinecraftServer.getGlobalEventHandler();
        events.removeListener(disconnectListener);
        events.removeListener(deathListener);
        for (PendingReturn pending : List.copyOf(pendingReturns.values())) {
            cancelPending(pending.player.getUuid(), pending, false);
        }
    }

    private static final class PendingReturn {
        final Player player;
        final Session session;
        final long generation;
        final Instance startInstance;
        final Pos startPosition;
        final String baseWorldId;
        final long goldCost;
        final BossBar bossBar;
        final String language;
        int elapsedTicks;
        int lastDisplayedSeconds = -1;

        PendingReturn(Player player, Session session, long generation, Instance startInstance, Pos startPosition,
                      String baseWorldId, long goldCost, BossBar bossBar, String language) {
            this.player = player;
            this.session = session;
            this.generation = generation;
            this.startInstance = startInstance;
            this.startPosition = startPosition;
            this.baseWorldId = baseWorldId;
            this.goldCost = goldCost;
            this.bossBar = bossBar;
            this.language = language;
        }
    }
}
