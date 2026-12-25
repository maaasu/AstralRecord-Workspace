package dev.astralrecord.server.feature.skill.tree;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;

/** Paperの入場・帰還だけを扱う。ノードを開く処理とは分離する。 */
public final class SkillTreeRoute<C> {
    private static final String TREE = "skill_tree";

    public enum Result { ENTERED, RETURNED, BASE_ONLY, TREE_ONLY, BUSY, UNAVAILABLE, STALE }

    public interface Gateway<C> {
        String currentWorld(C connection);
        Pos position(C connection);
        boolean isBase(String id);
        boolean available(String id);
        String firstBase();
        boolean active(C connection);
        default Object owner(C connection) { return connection; }
        default long generation(C connection) { return 0; }
        CompletableFuture<Void> travel(C connection, String world, Pos position, BooleanSupplier permitted);
    }

    private record Location(String world, Pos position) {}
    private static final class Visit {
        public final Location origin;
        public final boolean moving;
        public final Object owner;
        public Visit(Location origin, boolean moving, Object owner) {
            this.origin = origin;
            this.moving = moving;
            this.owner = owner;
        }
    }
    private final Gateway<C> gateway;
    private final Consumer<Runnable> dispatch;
    private final ConcurrentHashMap<C, Visit> visits = new ConcurrentHashMap<>();

    public SkillTreeRoute(Gateway<C> gateway, Consumer<Runnable> dispatch) {
        this.gateway = gateway;
        this.dispatch = dispatch;
    }

    public CompletableFuture<Result> enter(C connection) {
        if (!gateway.active(connection)) return completed(Result.UNAVAILABLE);
        String origin = gateway.currentWorld(connection);
        if (origin == null || !gateway.isBase(origin)) return completed(Result.BASE_ONLY);
        if (!gateway.available(TREE)) return completed(Result.UNAVAILABLE);
        Visit visit = new Visit(new Location(origin, gateway.position(connection)), true, gateway.owner(connection));
        Visit previous = visits.putIfAbsent(connection, visit);
        if (previous != null && (previous.moving && Objects.equals(previous.owner, visit.owner) || !visits.replace(connection, previous, visit))) {
            return completed(Result.BUSY);
        }
        return move(connection, visit, TREE, null, true);
    }

    public CompletableFuture<Result> back(C connection) {
        if (!gateway.active(connection)) return completed(Result.UNAVAILABLE);
        if (!TREE.equals(gateway.currentWorld(connection))) return completed(Result.TREE_ONLY);
        Visit previous = visits.get(connection);
        Object owner = gateway.owner(connection);
        boolean sameOwner = previous != null && Objects.equals(previous.owner, owner);
        if (sameOwner && previous.moving) return completed(Result.BUSY);
        Location source = sameOwner ? previous.origin : null;
        String target = source != null && gateway.available(source.world()) && gateway.isBase(source.world())
                ? source.world() : gateway.firstBase();
        if (target == null) return completed(Result.UNAVAILABLE);
        Pos position = source != null && target.equals(source.world()) ? source.position() : null;
        Visit visit = new Visit(source, true, owner);
        if (previous == null ? visits.putIfAbsent(connection, visit) != null
                : !visits.replace(connection, previous, visit)) return completed(Result.BUSY);
        return move(connection, visit, target, position, false);
    }

    public void forget(C connection) {
        visits.remove(connection);
    }

    private CompletableFuture<Result> move(C connection, Visit visit, String target, Pos position, boolean entering) {
        long generation = gateway.generation(connection);
        BooleanSupplier permitted = () -> visits.get(connection) == visit && gateway.active(connection)
                && Objects.equals(visit.owner, gateway.owner(connection)) && gateway.generation(connection) == generation;
        CompletableFuture<Void> travel;
        try {
            travel = gateway.travel(connection, target, position, permitted);
        } catch (RuntimeException problem) {
            travel = CompletableFuture.failedFuture(problem);
        }
        var reply = new CompletableFuture<Result>();
        travel.whenComplete((ignored, failure) -> {
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : failure;
                if (!(cause instanceof CancellationException)) {
                    ServerExceptions.report("SkillTreeRoute#move", cause);
                }
            }
            dispatch.accept(() -> {
            if (!permitted.getAsBoolean()) {
                if (!entering && visit.origin != null && TREE.equals(gateway.currentWorld(connection))
                        && Objects.equals(visit.owner, gateway.owner(connection)))
                    visits.replace(connection, visit, new Visit(visit.origin, false, visit.owner));
                else visits.remove(connection, visit);
                reply.complete(Result.STALE);
                return;
            }
            boolean arrived = failure == null && target.equals(gateway.currentWorld(connection));
            if (entering ? arrived : !arrived && visit.origin != null) {
                visits.replace(connection, visit, new Visit(visit.origin, false, visit.owner));
            } else {
                visits.remove(connection, visit);
            }
            reply.complete(!arrived ? Result.UNAVAILABLE : entering ? Result.ENTERED : Result.RETURNED);
            });
        });
        return reply;
    }

    private static CompletableFuture<Result> completed(Result result) {
        return CompletableFuture.completedFuture(result);
    }

    public static java.util.function.BiConsumer<Player, Boolean> register(Worlds worlds, PlayerSessions sessions, AstralApi api, MessageCatalog messages) {
        return register(worlds, sessions, api, messages, null);
    }

    public static java.util.function.BiConsumer<Player, Boolean> register(
            Worlds worlds, PlayerSessions sessions, AstralApi api, MessageCatalog messages,
            java.util.function.Function<Player, dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays.OverviewResult> toggleOverview) {
        var route = new SkillTreeRoute<>(new Gateway<Player>() {
            @Override public String currentWorld(Player player) { return worlds.id(player.getInstance()); }
            @Override public Pos position(Player player) { return player.getPosition(); }
            @Override public boolean isBase(String id) { return worlds.isBase(id); }
            @Override public boolean available(String id) { return worlds.contains(id); }
            @Override public String firstBase() {
                return worlds.isBase(Worlds.FIRST_WORLD) ? Worlds.FIRST_WORLD
                        : worlds.names().stream().filter(worlds::isBase).findFirst().orElse(null);
            }
            @Override public boolean active(Player player) {
                var session = sessions.get(player);
                return player.isOnline() && session != null && session.character != null
                        && session.character.gameplay() && !session.joining && !session.reloading && !session.transferring;
            }
            @Override public Object owner(Player player) {
                var session = sessions.get(player);
                return session == null || session.character == null ? null : session.character.accountId();
            }
            @Override public long generation(Player player) {
                var session = sessions.get(player);
                return session == null ? -1 : session.characterGeneration;
            }
            @Override public CompletableFuture<Void> travel(Player player, String world, Pos position, BooleanSupplier permitted) {
                return worlds.travelGuarded(player, world, position, permitted);
            }
        }, task -> MinecraftServer.getSchedulerManager().scheduleNextTick(task));
        java.util.function.BiConsumer<Player, Boolean> travel = (player, returning) ->
                (returning ? route.back(player) : route.enter(player))
                        .thenAccept(result -> tell(player, sessions, messages, result));
        var command = new Command("skilltree");
        command.setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            if (GameCommands.hasTokenCount(context, 1)) {
                travel.accept(player, TREE.equals(worlds.id(player.getInstance())));
            } else {
                messages.sendSystem(player, sessions.language(player), "skilltree_route_usage");
            }
        });
        command.addSyntax((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            if (GameCommands.hasTokenCount(context, 2)) {
                travel.accept(player, true);
            } else {
                messages.sendSystem(player, sessions.language(player), "skilltree_route_usage");
            }
        }, Literal("back"));
        SkillTreeDisplayCommands.add(command, sessions, api, messages, toggleOverview);
        MinecraftServer.getCommandManager().register(command);
        MinecraftServer.getGlobalEventHandler().addListener(PlayerDisconnectEvent.class, event -> route.forget(event.getPlayer()));
        return travel;
    }

    private static void tell(Player player, PlayerSessions sessions, MessageCatalog messages, Result result) {
        String key = switch (result) {
            case ENTERED -> "P_5819";
            case BASE_ONLY -> "P_5829";
            case TREE_ONLY -> "skilltree_route_tree_only";
            case BUSY -> "skilltree_route_busy";
            case UNAVAILABLE -> "P_5820";
            case RETURNED, STALE -> null;
        };
        if (key != null) messages.sendSystem(player, sessions.language(player), key);
        if (result == Result.ENTERED && BedrockInventoryBridge.isBedrock(player)) {
            // 統合版ではスキルツリー内の帰還 NPC が見えないため、サブタイトルで帰還コマンドを案内する。
            var times = Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(5), Duration.ofMillis(500));
            TitleYield.before(player, times);
            var subtitle = messages.component(sessions.language(player), "skilltree_bedrock_return_subtitle");
            player.showTitle(Title.title(Component.empty(), subtitle, times));
        }
    }
}
