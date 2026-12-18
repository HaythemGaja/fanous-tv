package com.nareshjagriya.tvtown;

/**
 * Mid-play stall detection for both player engines (#114): while playback is
 * meant to be advancing (play-when-ready on ExoPlayer, not user-paused on
 * VLC), the engine's position must keep moving. If it stands still for
 * {@link #STALL_MS} the stream is stalled — a frozen frame with, on VLC, no
 * spinner and no error event to explain it — and the caller runs the same
 * bounded recovery as a hard failure (relay-direct replay, then failover).
 *
 * <p>Pure clock-injected arithmetic, like {@link SleepTimer}: the players poll
 * it every {@link #POLL_MS} with the engine's real position and playing
 * intent. A paused player (user pause, sleep pause, the pause screensaver)
 * resets rather than fires, a scrub or zap moves the position and resets,
 * and an unknown position (-1, libVLC before its clock starts) resets too,
 * so the watch can never fail a stream it cannot see. The first-frame fuse
 * ({@link Failover#FIRST_FRAME_TIMEOUT_MS}) owns everything before the first
 * frame; this watch is armed only once a source is playing.
 */
final class StallWatch {

    static final long STALL_MS = 30_000L;
    static final long POLL_MS = 5_000L;

    private long lastPosition = -1;
    private long sinceMs = -1;

    /**
     * One poll. True exactly while the position has stood still for at least
     * {@link #STALL_MS} under playing intent; the caller stops polling (or
     * resets) once it acts, so a repeated true is harmless.
     */
    boolean poll(long nowMs, long positionMs, boolean playingIntent) {
        if (!playingIntent || positionMs < 0) {
            reset();
            return false;
        }
        if (positionMs != lastPosition) {
            lastPosition = positionMs;
            sinceMs = nowMs;
            return false;
        }
        return sinceMs >= 0 && nowMs - sinceMs >= STALL_MS;
    }

    void reset() {
        lastPosition = -1;
        sinceMs = -1;
    }
}
