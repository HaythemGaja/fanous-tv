package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;

/**
 * Byte-offset ↔ wall-clock index for the live relay (#40). The relay records
 * where the byte window stood at sampled moments; that gives honest,
 * approximate answers to "where is one minute ago?" and "how far behind live
 * is this playback offset?" without pretending byte offsets are media time.
 * Seek confirmation always comes from the relay's own served-offset tracking
 * and the player's demux resync, never from bit-rate arithmetic.
 */
final class LiveIndex {
    private static final int MAX_SAMPLES = 1024;
    private final List<long[]> samples = new ArrayList<>();   // {byteOffset, wallMs}

    synchronized void add(long offset, long wallMs) {
        int n = samples.size();
        if (n > 0) {
            long[] last = samples.get(n - 1);
            if (offset < last[0]) return;   // a foreign timeline: caller restarts the index
            if (wallMs < last[1]) {
                // #153: the TV clock stepped back (NTP/manual) while recording
                // advanced. Rebase every sample onto the new clock by the step
                // instead of rejecting samples until the clock catches up past
                // them — relative distances (behind-live, spans) are preserved.
                long shift = last[1] - wallMs;
                for (long[] s : samples) s[1] -= shift;
                last = samples.get(samples.size() - 1);
            }
            if (offset - last[0] < 1_000_000 && wallMs - last[1] < 2000) return;   // sample sparsely
        }
        samples.add(new long[]{offset, wallMs});
        while (samples.size() > MAX_SAMPLES) samples.remove(0);
    }

    synchronized void clear() { samples.clear(); }

    /** Greatest recorded offset at or before {@code wallMs}; -1 when the window starts later. */
    synchronized long offsetAtOrBefore(long wallMs) {
        long best = -1;
        for (long[] s : samples) {
            if (s[1] <= wallMs) best = s[0]; else break;
        }
        return best;
    }

    /** Wall time recorded for an offset by interpolation over the nearest samples; -1 when unknown. */
    synchronized long wallAtOffset(long offset) {
        if (samples.isEmpty()) return -1;
        long[] first = samples.get(0), last = samples.get(samples.size() - 1);
        if (offset <= first[0]) return first[1];
        if (offset >= last[0]) return last[1];
        for (int i = 1; i < samples.size(); i++) {
            long[] b = samples.get(i);
            if (offset <= b[0]) {
                long[] a = samples.get(i - 1);
                long span = b[0] - a[0];
                if (span <= 0) return b[1];
                return a[1] + (b[1] - a[1]) * (offset - a[0]) / span;
            }
        }
        return last[1];
    }

    /** How far behind the live edge an offset sits, in wall-clock ms; 0 when at/after the edge. */
    synchronized long behindMs(long edgeOffset, long playbackOffset) {
        if (playbackOffset >= edgeOffset) return 0;
        long edgeWall = wallAtOffset(edgeOffset), playWall = wallAtOffset(playbackOffset);
        if (edgeWall < 0 || playWall < 0) return 0;
        return Math.max(0, edgeWall - playWall);
    }

    synchronized int size() { return samples.size(); }
}
