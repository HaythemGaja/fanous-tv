package com.nareshjagriya.tvtown;

import java.util.Locale;

/**
 * Window math for the live playing line (#89): the pure arithmetic behind the
 * full-screen live player's seek bar, in the movie player's design language.
 *
 * <p>Two timelines feed the same snapshot. Through the relay (#40) the window
 * is wall-clock: {@link LiveIndex} records when each byte offset was recorded,
 * so the buffered span is the wall distance from the oldest retained byte to
 * the live edge, the playhead is the wall time of the offset the player was
 * last served, and a scrub target in milliseconds resolves back to a byte
 * offset through the index — never through bit-rate arithmetic. On the
 * seekable-HLS fallback the same snapshot is built from the player's own
 * media timeline (0 to duration). Either way a scrub target is clamped to
 * the window: it can never leave the buffered span, so it can never cross
 * into another channel's content, and the relay keeps its single upstream
 * connection throughout.
 *
 * <p>Pausing holds the playhead while the window keeps filling. If the pause
 * outlasts the window, the oldest bytes are evicted and the snapshot reads
 * {@link Snapshot#expired}: the playhead clamps to the oldest edge, the
 * behind-live label reads the full span, and resuming continues from that
 * oldest edge (the relay resyncs a lagging reader there). Nothing here
 * pretends evicted content was played.
 *
 * <p>A null snapshot means there is no window to scrub — direct play (#61
 * fallback) or a relay that has recorded nothing yet. The transport then
 * shows no bar and keeps its honest status wording; a bar that does nothing
 * would be a lie.
 */
final class LiveScrub {
    /** At or under this far behind the edge the line reads LIVE (the transport's existing wording cutoff). */
    static final long LIVE_THRESHOLD_MS = 5_000L;

    private LiveScrub() {}

    /** One reading of the buffered window, in milliseconds on one timeline. */
    static final class Snapshot {
        final long startMs;      // oldest retained moment
        final long endMs;        // the live edge
        final long positionMs;   // where the viewer is (clamped into the window when expired)
        final boolean expired;   // the playhead's bytes were evicted while paused

        Snapshot(long startMs, long endMs, long positionMs, boolean expired) {
            this.startMs = startMs;
            this.endMs = Math.max(startMs, endMs);
            this.expired = expired;
            this.positionMs = expired ? this.startMs
                    : Math.max(this.startMs, Math.min(positionMs, this.endMs));
        }

        /** The buffered span available to scrub, oldest edge to live edge. */
        long spanMs() { return endMs - startMs; }

        /** How far behind the live edge the playhead sits; the full span once expired. */
        long behindMs() { return endMs - positionMs; }

        boolean atLive() { return behindMs() <= LIVE_THRESHOLD_MS; }

        /** Playhead position across the bar, 0 at the oldest edge and 1 at the live edge. */
        float fraction() {
            long span = spanMs();
            return span <= 0 ? 1f : (float) (positionMs - startMs) / (float) span;
        }

        /** The moment a scrub of {@code deltaMs} from here lands on, clamped to the window. */
        long scrubTargetMs(long deltaMs) {
            return clamp(positionMs + deltaMs, startMs, endMs);
        }

        /** The moment at {@code fraction} across the bar, clamped to the window. */
        long targetAtFraction(float fraction) {
            float f = Math.max(0f, Math.min(1f, fraction));
            return clamp(startMs + Math.round(f * (double) spanMs()), startMs, endMs);
        }
    }

    static long clamp(long value, long low, long high) {
        return Math.max(low, Math.min(value, high));
    }

    /** The movie player's scrub step (#36): 10 seconds, 30 while held — the live line matches it. */
    static long step(int repeats) {
        return VodRemote.step(repeats);
    }

    /**
     * The relay snapshot for a byte window: wall times come from the index,
     * the playhead from the served offset. Null when the index knows nothing
     * yet (no byte recorded), which is the no-bar case.
     */
    static Snapshot relaySnapshot(LiveIndex index, LiveByteWindow window, long servedOffset) {
        long edgeWall = index.wallAtOffset(window.end());
        if (edgeWall < 0) return null;
        long startWall = index.wallAtOffset(window.start());
        if (startWall < 0) startWall = edgeWall;
        boolean expired = servedOffset >= 0 && servedOffset < window.start();
        long effective = Math.max(window.start(), servedOffset);
        long positionWall = index.wallAtOffset(effective);
        if (positionWall < 0) positionWall = edgeWall;
        return new Snapshot(startWall, edgeWall, positionWall, expired);
    }

    /**
     * The byte offset a wall-clock scrub target lands on, clamped to the
     * retained window. A target before the first indexed sample lands on the
     * oldest retained byte: the oldest edge is the honest floor.
     */
    static long offsetAtWall(LiveIndex index, long targetWallMs, long windowStart, long edge) {
        long offset = index.offsetAtOrBefore(targetWallMs);
        if (offset < 0) offset = windowStart;
        return clamp(offset, windowStart, edge);
    }

    /** "-04:32 behind live" behind, or "LIVE" at the edge — the words a viewer reads off the line. */
    static String behindLabel(long behindMs) {
        if (behindMs <= LIVE_THRESHOLD_MS) return "LIVE";
        return "-" + clock(behindMs) + " behind live";
    }

    /** The buffered span the line offers, e.g. "12:05 buffered". */
    static String spanLabel(long spanMs) {
        return clock(spanMs) + " buffered";
    }

    /** m:ss with two-digit minutes at the example's shape ("04:32"); hours as h:mm:ss from an hour up. */
    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600)
            return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        return String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }
}
