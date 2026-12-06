package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import org.junit.Test;

public final class WaystoneViewCacheTest {
    @Test public void deduplicatesAndBacksOffWithoutAcceptingThePreviousCharacterResult() {
        var time = new AtomicLong();
        var cache = new WaystoneViewCache<String, Long>(time::get);
        var reads = new ArrayList<WaystoneViewCache.Read<Long>>();
        BiPredicate<String, WaystoneViewCache.Read<Long>> start = (player, read) -> reads.add(read);
        assertNull(cache.resolve("player", 1L, start));
        assertNull(cache.resolve("player", 1L, start));
        assertEquals(1, reads.size());

        assertNull(cache.resolve("player", 2L, start));
        cache.complete("player", reads.getFirst(), Set.of("old"));
        assertNull(cache.resolve("player", 2L, start));
        assertEquals(2, reads.size());
        cache.complete("player", reads.getLast(), Set.of("new"));
        assertEquals(Set.of("new"), cache.resolve("player", 2L, start));
        time.addAndGet(Duration.ofSeconds(29).toNanos());
        assertEquals(Set.of("new"), cache.resolve("player", 2L, start));
        assertEquals(2, reads.size());
        time.addAndGet(Duration.ofSeconds(1).toNanos());
        cache.resolve("player", 2L, start);
        assertEquals(3, reads.size());
        cache.complete("player", reads.getLast(), null);
        assertNull(cache.resolve("player", 2L, start));
        assertEquals(3, reads.size());
        time.addAndGet(Duration.ofSeconds(5).toNanos());
        assertNull(cache.resolve("player", 2L, start));
        assertEquals(4, reads.size());

        var departed = reads.getLast();
        cache.prune((player, key) -> false);
        cache.complete("player", departed, Set.of("departed"));
        assertNull(cache.resolve("player", 2L, start));
        cache.invalidate("player");
        cache.complete("player", reads.getLast(), Set.of("previous-generation"));
        assertNull(cache.resolve("player", 2L, start));
        assertEquals(6, reads.size());
    }
}
