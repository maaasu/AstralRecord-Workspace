package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.timer.TaskSchedule;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.client.play.ClientStatusPacket;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;

/** フィールドの通常死亡だけ、10秒後に自動復帰させる。挑戦中・スキル蘇生は既存の経路を使う。 */
public final class FieldDeathCountdown {
    private static final long SECOND = 1_000_000_000L;
    private static final Title.Times TIMING = Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(100));
    private static final Tag<Death> DEATH = Tag.Transient("astralrecord:field_death_countdown");
    private static final Tag<DeferredLogin> LOGIN = Tag.Transient("astralrecord:field_death_login");
    private record DeferredLogin(PlayerSessions.Session session, long generation, UUID account,
                                 long expires, Runnable ready) {}
    private record Death(PlayerSessions.Session session, long generation, UUID account, Instance world, Pos position,
                         long deadline, boolean originalScreen, long displayed, FieldDeathMarker marker) {}

    private final PlayerSessions sessions;
    private final FieldDeathReconnectState reconnects = new FieldDeathReconnectState();
    public interface Recovery {
        boolean managed(Instance instance);
        void respawn(Player player, Instance at, BooleanSupplier current);
        default boolean loginReady(Player player) { return true; }
        default CompletableFuture<Void> restoreLocation(Player player, FieldDeathReconnectState.Detached death,
                                                       BooleanSupplier permitted) {
            return CompletableFuture.failedFuture(new IllegalStateException("死亡地点の復元は未対応です"));
        }
    }

    private final Recovery recovery;
    private final Predicate<Player> inChallenge;
    private final MessageCatalog messages;
    private final LongSupplier clock;
    private Consumer<Player> onAcceptedDeath = ignored -> {};

    public FieldDeathCountdown(PlayerSessions sessions, Worlds worlds, Predicate<Player> inChallenge,
                        MessageCatalog messages, LongSupplier clock, Consumer<Player> refill) {
        this(sessions, new Recovery() {
            @Override public boolean managed(Instance world) { return worlds.worldId(world) != null; }

            @Override public boolean loginReady(Player player) {
                return player.getInstance() == worlds.instance(Worlds.FIRST_WORLD);
            }

            @Override public CompletableFuture<Void> restoreLocation(Player player, FieldDeathReconnectState.Detached death,
                                                                      BooleanSupplier permitted) {
                return worlds.restoreFieldDeathLocation(player, death.world(), death.position(), permitted);
            }

            @Override public void respawn(Player player, Instance at, BooleanSupplier current) {
                boolean base = worlds.instance(Worlds.FIRST_WORLD) == at;
                if (base) player.setRespawnPoint(worlds.spawn(Worlds.FIRST_WORLD));
                player.respawn();
                if (!current.getAsBoolean() || player.isDead()) return;
                refill.accept(player);
                if (!base) {
                    worlds.travelFromSpawn(player, Worlds.FIRST_WORLD, () -> current.getAsBoolean() && !player.isDead())
                            .exceptionally(failure -> {
                                // Native respawn remains safe if the spawn path cannot be loaded.
                                System.getLogger(FieldDeathCountdown.class.getName()).log(System.Logger.Level.WARNING,
                                        "通常死亡後に拠点へ戻れませんでした", failure);
                                return null;
                            });
                }
            }
        }, inChallenge, messages, clock);
    }

    public FieldDeathCountdown(PlayerSessions sessions, Recovery recovery, Predicate<Player> inChallenge,
                        MessageCatalog messages, LongSupplier clock) {
        this.sessions = sessions;
        this.recovery = recovery;
        this.inChallenge = inChallenge;
        this.messages = messages;
        this.clock = clock;
    }

    public FieldDeathCountdown onAcceptedDeath(Consumer<Player> acceptedDeath) {
        onAcceptedDeath = acceptedDeath;
        return this;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDeathEvent.class, this::died);
        events.addListener(PlayerPacketEvent.class, this::input);
        events.addListener(PlayerTickEvent.class, e -> tick(e.getPlayer()));
        events.addListener(PlayerRespawnEvent.class, e -> clear(e.getPlayer(), true));
        events.addListener(PlayerDisconnectEvent.class, e -> disconnected(e.getPlayer()));
        MinecraftServer.getSchedulerManager().scheduleTask(() -> reconnects.purge(clock.getAsLong()),
                TaskSchedule.tick(200), TaskSchedule.tick(200));
    }

    public void died(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        if (player.hasTag(DEATH)) {
            event.setDeathText(null);
            event.setChatMessage(null);
            return;
        }
        var session = sessions.gameplay(player);
        var world = player.getInstance();
        var character = session == null ? null : session.character;
        if (character == null || world == null || !recovery.managed(world) || inChallenge.test(player)) return;
        String name = character.name() == null || character.name().isBlank() ? player.getUsername() : character.name();
        var marker = FieldDeathMarker.show(player, world, player.getPosition(),
                messages.component(sessions.language(player), "P_5082", Component.text(name)));
        var death = new Death(session, session.characterGeneration, character.accountId(), world, player.getPosition(), clock.getAsLong() + 10 * SECOND,
                player.isEnableRespawnScreen(), 10, marker);
        player.setTag(DEATH, death);
        event.setDeathText(null);
        event.setChatMessage(null);
        player.setEnableRespawnScreen(false);
        show(player, 10);
        onAcceptedDeath.accept(player);
    }

    public void disconnected(Player player) {
        player.removeTag(LOGIN);
        var death = player.getTag(DEATH);
        var character = death == null ? null : death.session().character;
        // The ordinary disconnect listener may already have removed the Session from the active map.
        if (character != null && death.session().characterGeneration == death.generation()
                && death.account().equals(character.accountId()) && player.isDead()) {
            reconnects.remember(player.getUuid(), death.account(), new FieldDeathReconnectState.Detached(
                    death.world().getUuid(), death.position(), death.deadline()), clock.getAsLong());
        }
        clear(player, false);
    }

    /** Runs after the selected character is loaded, not on the first base-world spawn packet. */
    public void rejoin(Player player, Runnable otherwise) {
        var session = sessions.gameplay(player);
        var character = session == null ? null : session.character;
        if (character == null || inChallenge.test(player) || player.hasTag(DEATH) || player.isDead()) {
            otherwise.run();
            return;
        }
        var pending = reconnects.find(player.getUuid(), character.accountId(), clock.getAsLong());
        if (pending.isEmpty()) {
            otherwise.run();
            return;
        }
        var detached = pending.orElseThrow();
        long generation = session.characterGeneration;
        BooleanSupplier sameCharacter = () -> sessions.isCurrent(player, session) && player.isOnline()
                && session.character != null && session.characterGeneration == generation
                && character.accountId().equals(session.character.accountId());
        BooleanSupplier owner = () -> sameCharacter.getAsBoolean() && !session.joining && !session.transferring
                && !inChallenge.test(player);
        // Reuse the existing loading gate while the original world/chunks are checked.
        session.reloading = true;
        BooleanSupplier eligible = () -> owner.getAsBoolean() && session.reloading
                && !player.isDead() && !player.hasTag(DEATH) && remaining(detached.deadline(), clock.getAsLong()) > 0;
        CompletableFuture<Void> relocation;
        try {
            relocation = recovery.restoreLocation(player, detached, eligible);
        } catch (RuntimeException invalidWorld) {
            relocation = CompletableFuture.failedFuture(invalidWorld);
        }
        relocation.whenComplete((ignored, error) -> {
                if (error != null) {
                    Throwable cause = error instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : error;
                    if (!(cause instanceof CancellationException)) {
                        ServerExceptions.report("FieldDeathCountdown#rejoin", cause);
                    }
                }
                sessions.onTick(player, session, () -> {
                    if (!sameCharacter.getAsBoolean()) return;
                    session.reloading = false;
                    if (!owner.getAsBoolean() || player.isDead() || player.hasTag(DEATH)) return;
                    var world = player.getInstance();
                    if (error != null || world == null || !world.getUuid().equals(detached.world())) {
                        otherwise.run();
                        return;
                    }
                    long seconds = remaining(detached.deadline(), clock.getAsLong());
                    if (seconds == 0) {
                        recovery.respawn(player, world, owner);
                        otherwise.run();
                        return;
                    }
                    if (!reconnects.claim(player.getUuid(), character.accountId(), detached, clock.getAsLong())) {
                        if (remaining(detached.deadline(), clock.getAsLong()) == 0) recovery.respawn(player, world, owner);
                        otherwise.run();
                        return;
                    }
                    String name = character.name() == null || character.name().isBlank() ? player.getUsername() : character.name();
                    var marker = FieldDeathMarker.show(player, world, detached.position(),
                            messages.component(sessions.language(player), "P_5082", Component.text(name)));
                    player.setTag(DEATH, new Death(session, generation, character.accountId(), world, detached.position(),
                            detached.deadline(), player.isEnableRespawnScreen(), seconds, marker));
                    player.setTag(LOGIN, new DeferredLogin(session, generation, character.accountId(),
                            detached.deadline() + 10 * SECOND, otherwise));
                    player.setEnableRespawnScreen(false);
                    player.kill();
                    show(player, seconds);
                });
        });
    }

    /** 現在のキャラクターの読み直しだけは、受理済みの死亡の期限を維持する。 */
    public void preserveOnCharacterReload(Player player) {
        var death = player.getTag(DEATH);
        if (death == null || !player.isDead() || !sameOwner(player, death)) return;
        var session = death.session();
        long generation = session.characterGeneration;
        if (!session.reloading || generation != death.generation() + 1) return;
        player.setTag(DEATH, new Death(session, generation, death.account(), death.world(), death.position(),
                death.deadline(), death.originalScreen(), death.displayed(), death.marker()));
        var pending = player.getTag(LOGIN);
        if (pending != null && pending.session() == session && pending.generation() == death.generation()
                && pending.account().equals(death.account())) {
            player.setTag(LOGIN, new DeferredLogin(session, generation, pending.account(), pending.expires(), pending.ready()));
        }
    }

    public void input(PlayerPacketEvent event) {
        var player = event.getPlayer();
        var death = player.getTag(DEATH);
        if (death != null && (sameGeneration(player, death) || waitingForReload(player, death)) && player.isDead()
                && event.getPacket() instanceof ClientStatusPacket packet
                && packet.action() == ClientStatusPacket.Action.PERFORM_RESPAWN) event.setCancelled(true);
    }

    public void tick(Player player) {
        var death = player.getTag(DEATH);
        if (death == null) {
            finishDeferredLogin(player);
            return;
        }
        if (waitingForReload(player, death) && player.isDead()) return;
        if (!current(player, death)) {
            clear(player, true, false);
            return;
        }
        if (!player.isDead()) { clear(player, true); return; }
        long seconds = remaining(death.deadline(), clock.getAsLong());
        if (seconds == 0) {
            clear(player, true);
            recovery.respawn(player, death.world(), () -> current(player, death));
        } else if (seconds != death.displayed()) {
            player.setTag(DEATH, new Death(death.session(), death.generation(), death.account(), death.world(), death.position(),
                    death.deadline(), death.originalScreen(), seconds, death.marker()));
            show(player, seconds);
        }
    }

    private void finishDeferredLogin(Player player) {
        var pending = player.getTag(LOGIN);
        if (pending == null) return;
        var session = pending.session();
        var character = session.character;
        if (remaining(pending.expires(), clock.getAsLong()) == 0 || !sessions.isCurrent(player, session)
                || session.characterGeneration != pending.generation() || character == null
                || !pending.account().equals(character.accountId())) {
            player.removeTag(LOGIN);
            return;
        }
        if (sessions.gameplay(player) != session || player.isDead() || inChallenge.test(player)
                || player.getOpenInventory() != null || !recovery.loginReady(player)) return;
        player.removeTag(LOGIN);
        pending.ready().run();
    }

    public static long remaining(long deadline, long now) {
        long nanos = deadline - now;
        return nanos > 0 ? (nanos - 1) / SECOND + 1 : 0;
    }

    private boolean current(Player player, Death death) {
        return !death.session().reloading && sameGeneration(player, death);
    }

    private boolean waitingForReload(Player player, Death death) {
        return death.session().reloading && sameOwner(player, death);
    }

    private boolean sameGeneration(Player player, Death death) {
        return death.session().characterGeneration == death.generation() && sameOwner(player, death);
    }

    private boolean sameOwner(Player player, Death death) {
        var session = death.session();
        var character = session.character;
        return sessions.isCurrent(player, session) && player.isOnline() && !session.joining && !session.transferring
                && player.getInstance() == death.world() && character != null && character.gameplay()
                && death.account().equals(character.accountId()) && !inChallenge.test(player);
    }

    private void show(Player player, long seconds) {
        String language = sessions.language(player);
        TitleYield.before(player, TIMING);
        player.showTitle(Title.title(messages.component(language, "P_5080"),
                messages.component(language, "P_5081", Component.text(seconds)), TIMING));
    }

    private static void clear(Player player, boolean online) { clear(player, online, true); }

    private static void clear(Player player, boolean online, boolean clearTitle) {
        var death = player.getTag(DEATH);
        if (death == null) return;
        player.removeTag(DEATH);
        if (death.marker() != null) death.marker().close();
        if (online) {
            player.setEnableRespawnScreen(death.originalScreen());
            // キー操作メニューが表示を持っている間は、そのパネルを消さない。
            if (clearTitle && !TitleYield.holding(player)) player.clearTitle();
        }
    }
}
