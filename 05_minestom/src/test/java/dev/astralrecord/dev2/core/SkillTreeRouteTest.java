package dev.astralrecord.dev2.core;

import java.util.concurrent.CompletableFuture;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;

import static dev.astralrecord.dev2.core.SkillTreeRoute.Result.*;
import static org.junit.Assert.*;

public class SkillTreeRouteTest {
    private static final Object PLAYER = new Object();
    private static final Pos ORIGIN = new Pos(13.5, 65.0, 19.5, 122f, -12f);

    @Test
    public void baseEntryAndReturnPreservePositionAndView() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var entry = route.enter(PLAYER);
        assertFalse(entry.isDone());
        assertEquals("skill_tree", world.target);
        assertNull(world.destination);
        assertEquals(BUSY, route.enter(PLAYER).join());
        world.complete();
        assertEquals(ENTERED, entry.join());
        var back = route.back(PLAYER);
        assertEquals("base", world.target);
        assertEquals(ORIGIN, world.destination);
        world.complete();
        assertEquals(RETURNED, back.join());
    }

    @Test
    public void rejectsEntryOutsideBaseAndDoesNotTurnBackIntoUniversalTeleport() {
        var world = new Fixture();
        world.current = "dungeon";
        var route = new SkillTreeRoute<>(world, Runnable::run);
        assertEquals(BASE_ONLY, route.enter(PLAYER).join());
        assertEquals(TREE_ONLY, route.back(PLAYER).join());
        assertEquals(0, world.requests);
    }

    @Test
    public void retryAfterFailedReturnStillRestoresOrigin() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var entry = route.enter(PLAYER);
        world.complete();
        assertEquals(ENTERED, entry.join());
        var failure = route.back(PLAYER);
        world.move.completeExceptionally(new IllegalStateException());
        assertEquals(UNAVAILABLE, failure.join());
        var retry = route.back(PLAYER);
        assertEquals(ORIGIN, world.destination);
        world.complete();
        assertEquals(RETURNED, retry.join());
    }

    @Test
    public void returnWithoutAnOriginUsesTheBaseSpawn() {
        var world = new Fixture();
        world.current = "skill_tree";
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var back = route.back(PLAYER);
        assertEquals("base", world.target);
        assertNull(world.destination);
        world.complete();
        assertEquals(RETURNED, back.join());
    }

    @Test
    public void missingTreeAndDisconnectDoNotRetainAnOrigin() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        world.treeAvailable = false;
        assertEquals(UNAVAILABLE, route.enter(PLAYER).join());
        assertEquals(0, world.requests);
        world.treeAvailable = true;
        var entry = route.enter(PLAYER);
        route.forget(PLAYER);
        world.complete();
        assertEquals(STALE, entry.join());
        assertEquals("base", world.current);
        world.current = "skill_tree";
        var back = route.back(PLAYER);
        assertNull(world.destination);
        world.complete();
        assertEquals(RETURNED, back.join());
    }

    @Test
    public void characterChangeCannotUseAnOriginFromAnEarlierCharacter() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var entry = route.enter(PLAYER);
        world.complete();
        assertEquals(ENTERED, entry.join());
        world.owner = "second";
        var back = route.back(PLAYER);
        assertNull(world.destination);
        world.complete();
        assertEquals(RETURNED, back.join());
    }

    @Test
    public void switchingCharacterBeforeChunksAreReadyDoesNotTeleport() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var entry = route.enter(PLAYER);
        world.owner = "second";
        world.complete();
        assertEquals(STALE, entry.join());
        assertEquals("base", world.current);
    }

    @Test
    public void reloadCancelsAnOutstandingReturnButKeepsOriginForARetry() {
        var world = new Fixture();
        var route = new SkillTreeRoute<>(world, Runnable::run);
        var entry = route.enter(PLAYER);
        world.complete();
        assertEquals(ENTERED, entry.join());
        var back = route.back(PLAYER);
        world.generation++;
        world.complete();
        assertEquals(STALE, back.join());
        assertEquals("skill_tree", world.current);
        var retry = route.back(PLAYER);
        assertEquals(ORIGIN, world.destination);
        world.complete();
        assertEquals(RETURNED, retry.join());
    }

    private static final class Fixture implements SkillTreeRoute.Gateway<Object> {
        String current = "base", owner = "first", target;
        Pos destination;
        boolean treeAvailable = true;
        int requests;
        long generation;
        java.util.function.BooleanSupplier permitted;
        CompletableFuture<Void> move;
        @Override public String currentWorld(Object player) { return current; }
        @Override public Pos position(Object player) { return ORIGIN; }
        @Override public boolean isBase(String world) { return "base".equals(world); }
        @Override public boolean available(String world) { return !"skill_tree".equals(world) || treeAvailable; }
        @Override public String firstBase() { return "base"; }
        @Override public boolean active(Object player) { return true; }
        @Override public Object owner(Object player) { return owner; }
        @Override public long generation(Object player) { return generation; }
        @Override public CompletableFuture<Void> travel(Object player, String world, Pos position,
                                                        java.util.function.BooleanSupplier permitted) {
            requests++;
            target = world;
            destination = position;
            this.permitted = permitted;
            return move = new CompletableFuture<>();
        }
        void complete() {
            if (permitted.getAsBoolean()) {
                current = target;
                move.complete(null);
            } else move.completeExceptionally(new java.util.concurrent.CancellationException());
        }
    }
}
