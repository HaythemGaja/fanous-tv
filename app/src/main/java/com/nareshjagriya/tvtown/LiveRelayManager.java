package com.nareshjagriya.tvtown;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.Objects;

/**
 * Owns the one live relay (#40) across preview, full-screen and mini-player.
 * Acquisition is keyed by (scope, kind, id, upstream URL): preview → full-screen
 * handoff reuses the same relay and timeline, a zap or failover to another
 * source stops the old relay before the new stream starts (one provider
 * connection at a time, via the StreamOwnership-displaced release hook).
 * Any failure to start a relay falls back to the direct provider URL.
 *
 * <p>Fail-open policy (#61): live playback never depends on the relay. A channel
 * whose relay failed before it ever served a good stream plays direct for the
 * rest of this app session — remembered in {@link RelayPolicy}, never retried
 * on every zap — while a channel the relay already served well keeps its relay
 * attempts (its current play still falls back direct, once). Restarting the
 * app clears the memory, so one bad launch cannot strand a channel forever.
 */
final class LiveRelayManager {
    private LiveRelayManager() { }

    private static LiveRelay relay;
    private static Object owner;
    private static Runnable bufferOffHook;   // #94: the relay owner's reload-to-direct hook
    private static String key;
    private static final RelayPolicy policy = new RelayPolicy();

    /** The acquisition key for one live source: scope, kind, id and the upstream URL itself. */
    static String keyOf(String scope, String kind, int id, String upstreamUrl) {
        // #149: the address's SHA-1, not its 32-bit hashCode — two different
        // sources of one channel whose addresses collided ("Aa"/"BB") shared
        // one key, so the running relay and the direct/proven verdict of the
        // first were handed to the second. RAM-only (RelayPolicy, the static
        // key below), so the key shape may change freely.
        return scope + "/" + kind + "/" + id + "/" + (upstreamUrl == null ? "" : Net.sha1(upstreamUrl));
    }

    private static synchronized boolean enabled(Context c) {
        return c.getSharedPreferences("live_buffer", 0).getBoolean("enabled", true);
    }

    static int capacityBytes(Context c) {
        int mb = c.getSharedPreferences("live_buffer", 0).getInt("mb", 256);
        mb = Math.max(32, Math.min(1024, mb));
        return mb * 1024 * 1024;
    }

    /** Free space always kept for the catalog DB, preferences and backups when sizing the relay (#119). */
    static final long RESERVE_BYTES = 64L * 1024 * 1024;
    /** The smallest window worth relaying: the preference floor in {@link #capacityBytes}. */
    static final int MIN_CAPACITY_BYTES = 32 * 1024 * 1024;

    /**
     * The relay window this TV can actually hold (#119): the requested size
     * clamped so the reserve stays free, or 0 when even the smallest window
     * does not fit with the reserve kept — the caller then refuses the relay
     * cleanly and the channel plays direct, as every relay failure does
     * (#61). Pure, so the sizing rule is unit-testable off the TV.
     */
    static int fitCapacity(int requestedBytes, long usableBytes) {
        if (requestedBytes <= 0) return 0;
        long room = usableBytes - RESERVE_BYTES;
        if (room < MIN_CAPACITY_BYTES) return 0;
        return (int) Math.min((long) requestedBytes, room);
    }

    /**
     * Disabled buffering plays direct; everything else goes through the relay.
     * HLS included (#52): most Xtream live URLs are .m3u8 (the account setup
     * prefers that extension whenever the provider allows it), so excluding
     * HLS excluded the whole catalog and pause-live could never engage.
     */
    static boolean relayable(Context c, String upstreamUrl) {
        return enabled(c) && upstreamUrl != null && !upstreamUrl.isEmpty();
    }

    /**
     * The playable URL for this live source: the relay URL when relaying, else
     * the upstream URL unchanged. Reuses the running relay for the same source.
     */
    static synchronized String playable(Context c, Object player, String scope, String kind, int id, String upstreamUrl) {
        if (upstreamUrl != null && upstreamUrl.startsWith("http://127.0.0.1:")) return upstreamUrl;   // already a relay URL (handoff)
        if (!relayable(c, upstreamUrl)) return upstreamUrl;
        String want = keyOf(scope, kind, id, upstreamUrl);
        if (policy.useDirect(want)) return upstreamUrl;   // failed through the relay this session (#61): direct, no retry storm
        if (relay != null && want.equals(key)) {
            if (!relay.failed()) {
                owner = player;
                return relay.url();
            }
            // The running relay for this very channel already failed: do not start a
            // second attempt for it this session, play the provider URL instead.
            policy.markFailure(want, relay.failureText());
            stopLocked();
            return upstreamUrl;
        }
        stopLocked();
        try {
            File dir = new File(c.getApplicationContext().getCacheDir(), "livebuf");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            sweepStale(dir);
            // Never promise a window the disk cannot hold (#119): clamp to the
            // free space past the reserve, and refuse cleanly (direct play)
            // when even the smallest window does not fit. Measured after the
            // stale sweep above, so freed orphans count as room.
            int capacity = fitCapacity(capacityBytes(c), dir.getUsableSpace());
            if (capacity == 0) {
                policy.markFailure(want, LiveRelay.NO_SPACE);
                return upstreamUrl;
            }
            LiveRelay fresh = LiveRelay.isHls(upstreamUrl)
                    ? new LiveRelay(dir, capacity, upstreamUrl, LiveRelay.httpFetcher())
                    : new LiveRelay(dir, capacity, LiveRelay.httpOpener(upstreamUrl), upstreamUrl);
            fresh.start();
            relay = fresh;
            owner = player;
            key = want;
            return fresh.url();
        } catch (IOException | RuntimeException e) {
            policy.markFailure(want, LiveRelay.UNAVAILABLE);
            stopLocked();
            return upstreamUrl;
        }
    }

    /**
     * The relay served this player's stream well (first frame / playing): the
     * channel is proven, so a later failure will not blacklist it (#61).
     */
    static synchronized void noteProven(Object player) {
        if (relay != null && owner == player && !relay.failed() && key != null) policy.markProven(key);
    }

    /**
     * This player's relayed play failed (the player could not open or hold the
     * loopback stream). Stops that player's relay and remembers the channel
     * direct for this session unless it already proved itself; the caller then
     * replays the same source from its direct URL — never a failover advance.
     */
    static synchronized void noteFailure(Object player, String scope, String kind, int id, String upstreamUrl) {
        String reason = relay != null && owner == player && relay.failureText() != null
                && !relay.failureText().isEmpty() ? relay.failureText() : LiveRelay.UNAVAILABLE;
        policy.markFailure(keyOf(scope, kind, id, upstreamUrl), reason);
        if (relay != null && owner == player) stopLocked();
    }

    /** Why this channel plays direct, for the player's status line (#61), or null while it relays. */
    static synchronized String unavailableReason(String scope, String kind, int id, String upstreamUrl) {
        return policy.reasonFor(keyOf(scope, kind, id, upstreamUrl));
    }

    /** The running relay, or null when this source is playing direct. */
    static synchronized LiveRelay current() { return relay; }

    static synchronized boolean activeFor(Object player) {
        return relay != null && owner == player && !relay.failed();
    }

    /** A player was released (LiveSession.closed): its relay stops with it, freeing the slot. */
    static synchronized void released(Object player) {
        if (relay != null && owner == player) stopLocked();
    }

    static synchronized void stop() { stopLocked(); }

    /**
     * #94: the player currently relaying a channel registers its reload-to-direct
     * hook, so turning buffering off in settings can move it to direct play at once.
     * Only the relay's current owner may register; every other stop clears the hook.
     */
    static synchronized void watchBufferOff(Object player, Runnable hook) {
        if (relay != null && owner == player && hook != null) bufferOffHook = hook;
    }

    /**
     * #94: buffering was just turned off in settings. Stops the running relay at once
     * and only then runs the owner's reload-to-direct hook, so the provider connection
     * the relay held is closed before the player's direct play begins (one stream at a
     * time). Unlike {@link #noteFailure} this records no session blacklist: the channel
     * relays again as soon as buffering is turned back on.
     */
    static synchronized void bufferingTurnedOff() {
        Runnable hook = bufferOffHook;
        stopLocked();
        if (hook != null) hook.run();
    }

    private static void stopLocked() {
        if (relay != null) {
            try { relay.close(); } catch (RuntimeException ignored) { }
            relay = null;
        }
        owner = null;
        bufferOffHook = null;
        key = null;
    }

    /**
     * Deletes buffer files a previous process left behind (crash residue).
     * #114: every such file goes, not just ones older than an hour — this runs only
     * when a fresh relay is being created after the old one stopped (its own file
     * already deleted on close), so any fanous-live- file present is orphaned by
     * construction, and a young one otherwise sat on disk (up to the 1 GB capacity)
     * until some later hour-old sweep happened to take it.
     */
    static void sweepStale(File dir) {
        if (dir == null) return;
        File[] files = dir.listFiles((d, name) -> name.startsWith("fanous-live-"));
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    static boolean sameSource(String wantedKey, String a, String b) {
        return Objects.equals(wantedKey, a) && Objects.equals(wantedKey, b);
    }
}
