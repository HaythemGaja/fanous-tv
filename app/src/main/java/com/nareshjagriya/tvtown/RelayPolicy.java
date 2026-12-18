package com.nareshjagriya.tvtown;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which channels play direct this session because the timeshift relay already
 * failed for them (#61). Pure memory, no Android: one bounded entry per channel
 * key (scope/kind/id/upstream hash), held only for the rest of the app process —
 * restarting the app tries the relay once more, so a transient outage at launch
 * cannot strand a channel forever.
 *
 * <p>The rule that keeps good channels buffering: a channel the relay has
 * already served successfully in this session ("proven") is never blacklisted
 * by a later failure — it gets its relay again on the next zap and only the
 * current play falls back direct. A channel that has never proven itself plays
 * direct from the first failure on, with its reason kept for the player's
 * status line, and no second relay attempt is made for it this session.
 */
final class RelayPolicy {
    static final int MAX_DIRECT = 64;
    static final int MAX_PROVEN = 128;

    // Access-ordered: the least recently used entry is evicted first.
    private final LinkedHashMap<String, String> direct = new LinkedHashMap<>(16, 0.75f, true);
    private final LinkedHashMap<String, Boolean> proven = new LinkedHashMap<>(16, 0.75f, true);

    /** True when this channel failed through the relay before proving itself: play it direct. */
    synchronized boolean useDirect(String key) {
        return key != null && direct.containsKey(key);
    }

    /** The relay served this channel well: remember it, and undo any earlier direct verdict. */
    synchronized void markProven(String key) {
        if (key == null) return;
        direct.remove(key);
        proven.put(key, Boolean.TRUE);
        evict(proven, MAX_PROVEN);
    }

    /**
     * The relay failed for this channel. Remembers it for direct play unless it
     * already proved itself this session. Returns true when remembered direct.
     */
    synchronized boolean markFailure(String key, String reason) {
        if (key == null) return false;
        if (proven.containsKey(key)) return false;
        direct.put(key, reason == null || reason.isEmpty()
                ? "Live buffering is not available for this channel." : reason);
        evict(direct, MAX_DIRECT);
        return true;
    }

    /** Why this channel plays direct, or null when it relays (or is unknown). */
    synchronized String reasonFor(String key) {
        return key == null ? null : direct.get(key);
    }

    synchronized boolean proven(String key) {
        return key != null && proven.containsKey(key);
    }

    synchronized int directCount() { return direct.size(); }

    synchronized void clear() {
        direct.clear();
        proven.clear();
    }

    private static <V> void evict(LinkedHashMap<String, V> map, int max) {
        while (map.size() > max) {
            Map.Entry<String, V> eldest = map.entrySet().iterator().next();
            map.remove(eldest.getKey());
        }
    }
}
