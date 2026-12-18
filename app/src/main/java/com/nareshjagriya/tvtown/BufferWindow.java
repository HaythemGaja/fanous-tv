package com.nareshjagriya.tvtown;

/**
 * Immutable arithmetic for one continuously recorded live stream, in media-time milliseconds.
 *
 * Start and end are the earliest and latest seekable positions, inclusive. Position is the
 * last position confirmed by the player, not merely a requested seek. All values use the
 * same monotonic stream timeline, not wall-clock time. The relay/engine must translate its
 * timeline to this one; this class does not infer time from byte offsets or bit rate.
 *
 * If the rolling window evicts the player's position, it is retained and {@link #expired()}
 * becomes true. A caller must report the loss and request an explicit recovery; it must not
 * pretend that a clamp to the new start or live edge was played successfully.
 */
final class BufferWindow {
    static final long ONE_MINUTE_MS = 60_000L;
    private final long startMs, endMs, positionMs;

    BufferWindow(long startMs, long endMs, long positionMs) {
        if (startMs < 0 || endMs < startMs || positionMs < startMs || positionMs > endMs)
            throw new IllegalArgumentException("Invalid buffer window or position");
        this.startMs = startMs;
        this.endMs = endMs;
        this.positionMs = positionMs;
    }

    private BufferWindow(long startMs, long endMs, long positionMs, boolean retained) {
        this.startMs = startMs;
        this.endMs = endMs;
        this.positionMs = positionMs;
    }

    long startMs() { return startMs; }
    long endMs() { return endMs; }
    long positionMs() { return positionMs; }
    boolean expired() { return positionMs < startMs; }

    /** Advance after recording/eviction; shrinking or resetting a timeline requires a new window. */
    BufferWindow advance(long newStartMs, long newEndMs) {
        if (newStartMs < startMs || newEndMs < endMs || newStartMs > newEndMs)
            throw new IllegalArgumentException("The rolling window must move forward");
        return new BufferWindow(newStartMs, newEndMs, positionMs, true);
    }

    /** Update only after a player has actually confirmed a seek or position change. */
    BufferWindow confirmedPosition(long newPositionMs) {
        if (newPositionMs < startMs || newPositionMs > endMs)
            throw new IllegalArgumentException("Position outside the seekable window");
        return new BufferWindow(startMs, endMs, newPositionMs);
    }

    /** No honest behind-live offset can be displayed once the recorded position has expired. */
    long behindLiveMs() {
        if (expired()) throw new IllegalStateException("Playback position has expired");
        return endMs - positionMs;
    }

    /** A seek target, not a state change; the player must confirm it separately. */
    long backOneMinuteTargetMs() {
        if (expired()) throw new IllegalStateException("Playback position has expired");
        return positionMs - Math.min(ONE_MINUTE_MS, positionMs - startMs);
    }

    /** Explicit jump target. The engine may need its own live-edge safety margin. */
    long liveTargetMs() { return endMs; }
}
