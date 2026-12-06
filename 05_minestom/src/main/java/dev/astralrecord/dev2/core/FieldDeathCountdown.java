package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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

/** フィールドの通常死亡だけ、10秒後に自動復帰させる。挑戦中・スキル蘇生は既存の経路を使う。 */
final class FieldDeathCountdown {
    private static final long SECOND = 1_000_000_000L;
    private static final Title.Times TIMING = Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(100));
    private static final Tag<Death> DEATH = Tag.Transient("astralrecord:field_death_countdown");
    private record Death(PlayerSessions.Session session, long generation, UUID account, Instance world,
                         long deadline, boolean originalScreen, long displayed) {}

    private final PlayerSessions sessions;
    interface Recovery {
        boolean managed(Instance instance);
        void respawn(Player player, Instance at, BooleanSupplier current);
    }

    private final Recovery recovery;
    private final Predicate<Player> inChallenge;
    private final MessageCatalog messages;
    private final LongSupplier clock;

    FieldDeathCountdown(PlayerSessions sessions, Worlds worlds, Predicate<Player> inChallenge,
                        MessageCatalog messages, LongSupplier clock) {
        this(sessions, new Recovery() {
            @Override public boolean managed(Instance world) { return worlds.worldId(world) != null; }

            @Override public void respawn(Player player, Instance at, BooleanSupplier current) {
                boolean base = worlds.instance(Worlds.FIRST_WORLD) == at;
                if (base) player.setRespawnPoint(worlds.spawn(Worlds.FIRST_WORLD));
                player.respawn();
                if (!base && current.getAsBoolean() && !player.isDead()) {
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

    FieldDeathCountdown(PlayerSessions sessions, Recovery recovery, Predicate<Player> inChallenge,
                        MessageCatalog messages, LongSupplier clock) {
        this.sessions = sessions;
        this.recovery = recovery;
        this.inChallenge = inChallenge;
        this.messages = messages;
        this.clock = clock;
    }

    void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDeathEvent.class, this::died);
        events.addListener(PlayerPacketEvent.class, this::input);
        events.addListener(PlayerTickEvent.class, e -> tick(e.getPlayer()));
        events.addListener(PlayerRespawnEvent.class, e -> clear(e.getPlayer(), true));
        events.addListener(PlayerDisconnectEvent.class, e -> clear(e.getPlayer(), false));
    }

    void died(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        var session = sessions.gameplay(player);
        var world = player.getInstance();
        var character = session == null ? null : session.character;
        if (character == null || world == null || !recovery.managed(world) || inChallenge.test(player)
                || player.hasTag(DEATH)) return;
        var death = new Death(session, session.characterGeneration, character.accountId(), world, clock.getAsLong() + 10 * SECOND,
                player.isEnableRespawnScreen(), 10);
        player.setTag(DEATH, death);
        event.setDeathText(null);
        event.setChatMessage(null);
        player.setEnableRespawnScreen(false);
        show(player, 10);
    }

    void input(PlayerPacketEvent event) {
        var player = event.getPlayer();
        var death = player.getTag(DEATH);
        if (death != null && current(player, death) && player.isDead()
                && event.getPacket() instanceof ClientStatusPacket packet
                && packet.action() == ClientStatusPacket.Action.PERFORM_RESPAWN) event.setCancelled(true);
    }

    void tick(Player player) {
        var death = player.getTag(DEATH);
        if (death == null) return;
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
            player.setTag(DEATH, new Death(death.session(), death.generation(), death.account(), death.world(),
                    death.deadline(), death.originalScreen(), seconds));
            show(player, seconds);
        }
    }

    static long remaining(long deadline, long now) {
        long nanos = deadline - now;
        return nanos > 0 ? (nanos - 1) / SECOND + 1 : 0;
    }

    private boolean current(Player player, Death death) {
        if (sessions.gameplay(player) != death.session() || player.getInstance() != death.world()) return false;
        var character = death.session().character;
        return character != null && death.session().characterGeneration == death.generation()
                && death.account().equals(character.accountId()) && !inChallenge.test(player);
    }

    private void show(Player player, long seconds) {
        String language = sessions.language(player);
        player.showTitle(Title.title(messages.component(language, "P_5080"),
                messages.component(language, "P_5081", Component.text(seconds)), TIMING));
    }

    private static void clear(Player player, boolean online) { clear(player, online, true); }

    private static void clear(Player player, boolean online, boolean clearTitle) {
        var death = player.getTag(DEATH);
        if (death == null) return;
        player.removeTag(DEATH);
        if (online) {
            player.setEnableRespawnScreen(death.originalScreen());
            if (clearTitle) player.clearTitle();
        }
    }
}
