package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * The generation list cache (#53): hits serve without reloading, a new
 * generation (a manual Refresh) invalidates cleanly, and the bounds hold.
 */
public class ListCacheTest {

    private static List<String> numbered(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add("t" + i);
        return out;
    }

    @Test public void hitServesWithoutReloading() throws Exception {
        ListCache cache = new ListCache(8, 1_000);
        AtomicInteger loads = new AtomicInteger();
        List<String> first = cache.get("k", "g1", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(48); });
        List<String> again = cache.get("k", "g1", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(48); });
        assertSame(first, again);
        assertEquals(1, loads.get());
        assertSame(first, cache.peek("k", "g1"));
    }

    @Test public void peekNeverLoads() {
        ListCache cache = new ListCache(8, 1_000);
        assertNull(cache.peek("absent", "g1"));
        assertEquals(0, cache.size());
    }

    @Test public void newGenerationInvalidatesCleanly() throws Exception {
        ListCache cache = new ListCache(8, 1_000);
        AtomicInteger loads = new AtomicInteger();
        cache.get("k", "g1", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(3); });
        assertNull("yesterday's generation is stale", cache.peek("k", "g2"));
        List<String> refreshed = cache.get("k", "g2", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(4); });
        assertEquals(4, refreshed.size());
        assertEquals(2, loads.get());
        assertSame(refreshed, cache.peek("k", "g2"));
    }

    @Test public void boundsEvictLeastRecentlyUsed() throws Exception {
        ListCache cache = new ListCache(2, 1_000);
        cache.get("a", "g", l -> l.size(), () -> numbered(1));
        cache.get("b", "g", l -> l.size(), () -> numbered(1));
        assertNotNull(cache.peek("a", "g"));   // touch a: b is now least recently used
        cache.get("c", "g", l -> l.size(), () -> numbered(1));
        assertNull("b evicted", cache.peek("b", "g"));
        assertNotNull(cache.peek("a", "g"));
        assertNotNull(cache.peek("c", "g"));
        assertEquals(2, cache.size());
    }

    @Test public void weightBoundEvictsAndOversizeIsNotStored() throws Exception {
        ListCache cache = new ListCache(16, 100);
        cache.get("a", "g", l -> l.size(), () -> numbered(60));
        cache.get("b", "g", l -> l.size(), () -> numbered(60));   // 120 > 100: a goes
        assertNull(cache.peek("a", "g"));
        assertNotNull(cache.peek("b", "g"));
        assertTrue(cache.weight() <= 100);
        AtomicInteger loads = new AtomicInteger();
        List<String> big = cache.get("big", "g", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(500); });
        assertEquals(500, big.size());               // served…
        assertNull("…but never retained", cache.peek("big", "g"));
        cache.get("big", "g", l -> l.size(), () -> { loads.incrementAndGet(); return numbered(500); });
        assertEquals(2, loads.get());
    }

    @Test public void loaderFailurePropagatesAndStoresNothing() {
        ListCache cache = new ListCache(8, 1_000);
        try {
            List<String> failed = cache.get("k", "g", l -> l.size(), () -> { throw new java.io.IOException("db gone"); });
            fail("expected IOException, got " + failed);
        } catch (java.io.IOException expected) {
            assertEquals("db gone", expected.getMessage());
        }
        assertEquals(0, cache.size());
        assertNull(cache.peek("k", "g"));
    }

    @Test public void putRefreshesUnderTheSameBounds() {
        // Writers that already computed a fresh list (the Live TV hand-move, #62) store it
        // directly: same stamp rules, same entry/weight bounds, oversize never retained.
        ListCache cache = new ListCache(2, 100);
        cache.put("a", "g1", 3, numbered(3));
        List<String> firstPut = cache.peek("a", "g1");
        assertEquals(3, firstPut.size());
        cache.put("a", "g2", 4, numbered(4));
        List<String> refreshed = cache.peek("a", "g2");
        assertEquals(4, refreshed.size());
        assertNull("the old stamp no longer reads back (and drops the entry)",
                cache.peek("a", "g1"));
        cache.put("big", "g2", 500, numbered(500));
        assertNull("oversize put is not retained", cache.peek("big", "g2"));
        cache.put("b", "g2", 1, numbered(1));
        cache.put("c", "g2", 1, numbered(1));
        assertEquals(2, cache.size());
    }

    @Test public void cacheHitCostIsTrivial() throws Exception {
        // The after-number for #53 at unit level: 1000 served hits of a 48-title
        // page. Printed into the test report; asserted generously so slow CI
        // machines do not flake — the point is "microseconds, not queries".
        ListCache cache = new ListCache(160, 12_000);
        List<String> page = cache.get("page", "g", l -> l.size(), () -> numbered(48));
        long started = System.nanoTime();
        int seen = 0;
        for (int i = 0; i < 1_000; i++) if (cache.get("page", "g", l -> l.size(), () -> numbered(48)) == page) seen++;
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        System.out.println("ListCache: 1000 hits in " + elapsedMs + "ms");
        assertEquals(1_000, seen);
        assertTrue("1000 hits took " + elapsedMs + "ms", elapsedMs < 250);
    }
}
