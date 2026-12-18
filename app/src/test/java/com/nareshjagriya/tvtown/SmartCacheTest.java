package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class SmartCacheTest {

    private static EnumMap<SmartShelves.Shelf, List<Catalog.Title>> emptyScan() {
        EnumMap<SmartShelves.Shelf, List<Catalog.Title>> out = new EnumMap<>(SmartShelves.Shelf.class);
        for (SmartShelves.Shelf shelf : SmartShelves.Shelf.values()) out.put(shelf, new java.util.ArrayList<>());
        return out;
    }

    @Test public void oneScanServesEveryAskInTheSameGeneration() {
        // #44 regression: each smart shelf used to re-run the whole-catalog scan.
        SmartShelves.Cached cache = new SmartShelves.Cached();
        AtomicInteger scans = new AtomicInteger();
        java.util.function.Supplier<EnumMap<SmartShelves.Shelf, List<Catalog.Title>>> make = () -> {
            scans.incrementAndGet();
            return emptyScan();
        };
        EnumMap<SmartShelves.Shelf, List<Catalog.Title>> first = cache.get(7, 3, make);
        assertSame(first, cache.get(7, 3, make));   // Arabic Drama ask
        assertSame(first, cache.get(7, 3, make));   // Kids ask
        assertSame(first, cache.get(7, 3, make));   // Sports ask and Home's refresh
        assertEquals(1, scans.get());
    }

    @Test public void aNewGenerationOrRestrictionsRevisionRescans() {
        SmartShelves.Cached cache = new SmartShelves.Cached();
        AtomicInteger scans = new AtomicInteger();
        java.util.function.Supplier<EnumMap<SmartShelves.Shelf, List<Catalog.Title>>> make = () -> {
            scans.incrementAndGet();
            return emptyScan();
        };
        cache.get(7, 3, make);
        cache.get(8, 3, make);   // manual Refresh_data: new catalog generation
        assertEquals(2, scans.get());
        cache.get(8, 4, make);   // a grant/forget changed the restrictions revision
        assertEquals(3, scans.get());
        cache.get(8, 4, make);
        assertEquals(3, scans.get());
    }
}
