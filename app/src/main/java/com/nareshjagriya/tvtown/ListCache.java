package com.nareshjagriya.tvtown;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Generation-stamped in-memory cache for catalog lists (#53): category maps,
 * shelf pages and channel lists, computed once per catalog generation (and
 * restrictions revision) and then served from memory — re-entering a section,
 * or the whole Discover screen being recreated under a player on a small TV,
 * no longer re-runs the queries behind blank placeholder rows.
 *
 * <p>Bounds are hard: at most {@code maxEntries} entries and {@code maxWeight}
 * total weight (titles held), least-recently-used evicted first. A manual
 * Refresh changes the catalog generation stamp, so every entry invalidates
 * cleanly; nothing here fetches or remembers across a data change. Loaders
 * run <em>outside</em> the lock (they do database work), so a slow first load
 * never blocks a hit on another key. Callers must not mutate returned values
 * (the catalog hands out copies).
 */
final class ListCache {
    interface Loader<T> { T load() throws IOException; }

    private static final class Entry {
        final Object value;
        final int weight;
        final String stamp;

        Entry(Object value, int weight, String stamp) {
            this.value = value;
            this.weight = weight;
            this.stamp = stamp;
        }
    }

    private final int maxEntries;
    private final int maxWeight;
    // Access-ordered: iteration starts at the least recently used entry.
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private int totalWeight;

    ListCache(int maxEntries, int maxWeight) {
        this.maxEntries = Math.max(1, maxEntries);
        this.maxWeight = Math.max(0, maxWeight);
    }

    /** The cached value for this stamp, or null (miss, stale, or never loaded). Never loads. */
    synchronized <T> T peek(String key, String stamp) {
        Entry e = entries.get(key);
        if (e == null) return null;
        if (!e.stamp.equals(stamp)) {
            remove(key, e);
            return null;
        }
        @SuppressWarnings("unchecked") T value = (T) e.value;
        return value;
    }

    /** The cached value, loading and remembering it on miss or stale stamp. */
    <T> T get(String key, String stamp, ToIntFunction<T> weight, Loader<T> loader) throws IOException {
        T hit = peek(key, stamp);
        if (hit != null) return hit;
        T value = loader.load();
        if (value == null) return null;
        int w = Math.max(0, weight.applyAsInt(value));
        put(key, stamp, w, value);
        return value;
    }

    /** Remembers an already-computed value under the same bounds (for writers that refresh an entry). */
    synchronized void put(String key, String stamp, int weight, Object value) {
        if (value == null) return;
        Entry old = entries.get(key);
        if (old != null) remove(key, old);
        int w = Math.max(0, weight);
        if (w <= maxWeight) {
            entries.put(key, new Entry(value, w, stamp));
            totalWeight += w;
            evict();
        }
    }

    synchronized void clear() {
        entries.clear();
        totalWeight = 0;
    }

    synchronized int size() { return entries.size(); }
    synchronized int weight() { return totalWeight; }

    private void remove(String key, Entry e) {
        entries.remove(key);
        totalWeight -= e.weight;
    }

    private void evict() {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext() && (entries.size() > maxEntries || totalWeight > maxWeight)) {
            Map.Entry<String, Entry> eldest = it.next();
            totalWeight -= eldest.getValue().weight;
            it.remove();
        }
    }
}
